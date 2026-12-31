// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// A Vellum document's version history (05-browser.md, Vellum engine, History; ON-06), as the desktop's: every version is
// a commit, listed newest first from the one the local copy is based on back to the first, and a version's elements are
// those its operations created or changed, which Vellum's history rows don't say, so they are read from the server's
// operations, one request per version, and kept, since a version never changes.

import { type EObject, type EPackage, type Resource, ResourceSet } from "@emf-sapwood/core";
import { type CommandStack, EditingDomain } from "@emf-sapwood/edit";
import {
  type EDocument,
  type EDocumentCommit,
  type EDocumentEngine,
  EDocumentError,
  EDocumentException,
  type EDocumentFeature,
  type EDocumentHistory,
  type EDocumentListener,
  type EDocumentObjectState,
  type EDocumentOptions,
  type UnsavedChanges,
} from "@humanfactor/bindery-web";
import { idOf, isFileNode, writeBack } from "@emf-vellum/sapwood";

/**
 * A version as Vellum's history lists it: `@emf-vellum/client`'s `VersionSummary`, and the `time` a server since Vellum
 * 1.2.0 sends with it.
 */
export interface VellumVersionRow {
  readonly id: string;
  /** The version before it on the branch; none for the first. */
  readonly previous?: string | null;
  /** The author the committing client named. */
  readonly author?: string | null;
  /** The commit's log message. */
  readonly message?: string | null;
  /** When the committing client committed, as an ISO 8601 time; none from an older server. */
  readonly time?: string | null;
  /** The namespace URI of the metamodel the version was stored under; none when the server didn't record it. */
  readonly metamodel?: string | null;
  /** How many operations the version has. */
  readonly operations?: number;
  /** Whether the server stored the version's whole state. */
  readonly hasSnapshot?: boolean;
  /** For a merge, the version merged in. */
  readonly mergedFrom?: string | null;
}

/**
 * Where a project's history comes from, as an app builds it with `@emf-vellum/client`: `history` is its
 * `HistoryGateway.history`, and `getChanges` and `checkoutVersion` its repository endpoint's.
 */
export interface VellumHistorySource {
  /** The versions of `branch`, oldest first, as the server orders them. */
  history(projectId: string, branch: string): Promise<readonly VellumVersionRow[]>;
  /** The operations from version `from` to version `to`, in Vellum's wire form. */
  getChanges(projectId: string, from: string, to: string): Promise<unknown>;
  /** The project as it was at `version`. */
  checkoutVersion(projectId: string, version: string): Promise<{ project: unknown; version: string }>;
}

/** @internal What a history reads of the document it belongs to. */
export interface HistoryHost {
  readonly engine: EDocumentEngine;
  readonly uri: string;
  readonly displayName: string;
  readonly server: string;
  readonly project: string;
  readonly branch: string;
  /** The metamodel the document is read with. */
  readonly pkg: EPackage;
  /** The package the app has for a namespace URI (EDOC-201). */
  installed(nsUri: string): EPackage;
  readonly resource: Resource;
  /** The version the document shows: the local copy's base, or a past version's own. */
  base(): Promise<string>;
}

/** The model a document shows, for telling whether two documents are on the same model. */
const MODELS = new WeakMap<EDocument, string>();

/** @internal Marks `document` as showing the model of `server` and `project`. */
export function onModel(document: EDocument, server: string, project: string): void {
  MODELS.set(document, `${server}\u0000${project}`);
}

/** A Vellum document's history (ON-06). */
export class VellumHistory implements EDocumentHistory {
  readonly #host: HistoryHost;
  readonly #source: VellumHistorySource;
  readonly #fail: (e: unknown) => EDocumentException;
  /** The element IDs each version's operations created or changed, by version ID. */
  readonly #changed = new Map<string, Promise<ReadonlySet<string>>>();

  constructor(host: HistoryHost, source: VellumHistorySource, fail: (e: unknown) => EDocumentException) {
    this.#host = host;
    this.#source = source;
    this.#fail = fail;
  }

  async getCommits(element?: EObject): Promise<EDocumentCommit[]> {
    try {
      const chain = await this.#chain();
      if (element === undefined) {
        return chain.map(commitOf);
      }
      if (element?.eResource() !== this.#host.resource) {
        return [];
      }
      const id = idOf(element);
      const commits: EDocumentCommit[] = [];
      for (const row of chain) {
        if ((await this.#changedIn(row)).has(id)) {
          commits.push(commitOf(row));
        }
      }
      return commits;
    } catch (e) {
      throw this.#fail(e);
    }
  }

  async getChanged(commit: EDocumentCommit): Promise<EObject[]> {
    let chain: VellumVersionRow[];
    try {
      chain = await this.#chain();
    } catch (e) {
      throw this.#fail(e);
    }
    const row = chain.find((each) => each.id === commit?.id);
    if (row === undefined) {
      throw new Error(`${commit?.id} isn't a commit of ${this.#host.displayName}`);
    }
    let ids: ReadonlySet<string>;
    try {
      ids = await this.#changedIn(row);
    } catch (e) {
      throw this.#fail(e);
    }
    return elementsOf(this.#host.resource).filter((object) => ids.has(idOf(object)));
  }

  async open(commit: EDocumentCommit, _options: EDocumentOptions = {}): Promise<EDocument> {
    let project: unknown;
    let pkg: EPackage;
    try {
      pkg = await this.#packageOf(commit);
      project = (await this.#source.checkoutVersion(this.#host.project, commit.id)).project;
    } catch (e) {
      throw this.#fail(e);
    }
    const resource = new ResourceSet().createResource(this.#host.uri, { useUUIDs: true });
    try {
      writeBack(resource, pkg, project as never);
    } catch (e) {
      throw new EDocumentException(EDocumentError.UNREADABLE, { uri: this.#host.displayName, detail: detailOf(e) }, { cause: e });
    }
    const host = this.#host;
    markPast(resource, host.server, host.project);
    const history = new VellumHistory({ ...host, pkg, resource, base: async () => commit.id }, this.#source, this.#fail);
    const past = new VellumPastDocument(host.engine, host.uri, host.displayName, resource, history);
    onModel(past, host.server, host.project);
    return past;
  }

  getCounterpart(element: EObject, other: EDocument): EObject | null {
    const resource = element?.eResource();
    if (resource === null || resource === undefined || !other.isOpen) {
      return null;
    }
    const mine = `${this.#host.server}\u0000${this.#host.project}`;
    if (MODELS.get(other) !== mine) {
      return null;
    }
    if (resource !== this.#host.resource && !isPastOf(resource, mine)) {
      return null;
    }
    const id = idOf(element);
    const found = isPastOf(other.rootResource, mine)
      ? pastElementsById(other.rootResource).get(id) ?? null
      : other.rootResource.getEObject(id);
    return found !== null && found.eResource() === other.rootResource ? found : null;
  }

  /**
   * The metamodel to read a version with (SPI-05): the one the server recorded for it, or, when it recorded none, the
   * document's own, unless the project was upgraded between the two. Then nothing says which one is right (EDOC-301).
   */
  async #packageOf(commit: EDocumentCommit): Promise<EPackage> {
    const { pkg, installed, displayName } = this.#host;
    const rows = await this.#source.history(this.#host.project, this.#host.branch); // one line of versions, oldest first
    const at = rows.findIndex((row) => row.id === commit.id);
    if (at < 0) {
      return pkg; // the server says what is wrong when asked for the version
    }
    const recorded = rows[at].metamodel;
    if (recorded) {
      return recorded === pkg.nsURI ? pkg : installed(recorded);
    }
    const base = await this.#host.base();
    const shown = rows.findIndex((row) => row.id === base);
    if (rows.slice(Math.min(at, shown) + 1, Math.max(at, shown) + 1).some(isUpgrade)) {
      const detail = "the model was upgraded since this version, and the server didn't record which version of its" +
        " metamodel this one uses";
      throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName, detail });
    }
    return pkg;
  }

  /** @internal The version `commit` is, to start a branch from. Rejects with an `Error` if it isn't in the history. */
  async versionOf(commit: EDocumentCommit): Promise<string> {
    if (!(await this.#chain()).some((row) => row.id === commit.id)) {
      throw new Error(`Not a commit of ${this.#host.displayName}: ${commit.id}`);
    }
    return commit.id;
  }

  /** The versions from the one the document shows back to the first, newest first (EDOC-705 if it isn't there). */
  async #chain(): Promise<VellumVersionRow[]> {
    const rows = await this.#source.history(this.#host.project, this.#host.branch);
    const byId = new Map(rows.map((row) => [row.id, row]));
    const chain: VellumVersionRow[] = [];
    let at = byId.get(await this.#host.base());
    if (at === undefined) {
      throw new EDocumentException(EDocumentError.DIFFERENT_HISTORY, { uri: this.#host.displayName, server: this.#host.server });
    }
    while (at !== undefined) {
      chain.push(at);
      at = at.previous ? byId.get(at.previous) : undefined;
    }
    return chain;
  }

  /**
   * The element IDs a version's operations created or changed; adding or removing an element changes its container.
   * The first version has no operations: it counts as adding every element it held.
   */
  #changedIn(row: VellumVersionRow): Promise<ReadonlySet<string>> {
    let changed = this.#changed.get(row.id);
    if (changed === undefined) {
      changed = row.previous
        ? this.#source.getChanges(this.#host.project, row.previous, row.id).then((operations) => idsIn(operations))
        : this.#source.checkoutVersion(this.#host.project, row.id).then(({ project }) => idsOf(project));
      changed.catch(() => this.#changed.delete(row.id));
      this.#changed.set(row.id, changed);
    }
    return changed;
  }
}

/** Resources of past versions, by the model they show. */
const PAST = new WeakMap<Resource, string>();

function isPastOf(resource: Resource, model: string): boolean {
  return PAST.get(resource) === model;
}

/**
 * A past version of a Vellum document, read-only (ON-06): the model as a commit left it, in a resource of its own, with
 * a history that stops at its commit. Save fails with EDOC-402; Save On... copies it.
 */
export class VellumPastDocument implements EDocument {
  readonly engine: EDocumentEngine;
  readonly uri: string;
  readonly displayName: string;
  readonly rootResource: Resource;
  readonly editingDomain: EditingDomain;
  readonly isReadOnly = true;
  readonly isSaveNeeded = false;
  readonly features: readonly EDocumentFeature[] = [];
  readonly #history: VellumHistory;
  readonly #listeners: EDocumentListener[] = [];
  #open = true;

  constructor(
    engine: EDocumentEngine,
    uri: string,
    displayName: string,
    resource: Resource,
    history: VellumHistory,
  ) {
    this.engine = engine;
    this.uri = uri;
    this.displayName = displayName;
    this.rootResource = resource;
    this.editingDomain = new EditingDomain(resource.resourceSet!);
    this.#history = history;
  }

  get root(): EObject {
    return this.rootResource.contents.get(0) as EObject;
  }

  get commandStack(): CommandStack {
    return this.editingDomain.commandStack;
  }

  get isOpen(): boolean {
    return this.#open;
  }

  get history(): EDocumentHistory | null {
    return this.#open ? this.#history : null;
  }

  objectState(_object: EObject): EDocumentObjectState | null {
    return null;
  }

  async save(): Promise<void> {
    throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.displayName });
  }

  async saveAs(): Promise<void> {
    throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.displayName });
  }

  async saveOn(uri: string, options: EDocumentOptions = {}, target: EDocumentEngine = this.engine): Promise<EDocument> {
    return target.create(uri, this.root, options);
  }

  async close(_unsavedChanges?: UnsavedChanges): Promise<void> {
    if (!this.#open) {
      return;
    }
    this.#open = false;
    for (const listener of [...this.#listeners]) {
      listener.closed?.(this);
    }
  }

  addListener(listener: EDocumentListener): void {
    this.#listeners.push(listener);
  }

  removeListener(listener: EDocumentListener): void {
    const at = this.#listeners.indexOf(listener);
    if (at >= 0) {
      this.#listeners.splice(at, 1);
    }
  }
}

/** @internal Marks a past version's resource as showing the model of `server` and `project`. */
export function markPast(resource: Resource, server: string, project: string): void {
  PAST.set(resource, `${server}\u0000${project}`);
}

/** Whether a version is a model upgrade: Vellum stores one as a whole state with no operations leading to it. */
function isUpgrade(row: VellumVersionRow): boolean {
  return row.operations === 0 && row.hasSnapshot === true && !!row.previous && !row.mergedFrom;
}

function commitOf(row: VellumVersionRow): EDocumentCommit {
  const time = row.time ? new Date(row.time) : new Date(0);
  return {
    id: row.id,
    time: Number.isNaN(time.getTime()) ? new Date(0) : time,
    user: row.author ?? "",
    comment: row.message ?? "",
    ...(row.mergedFrom ? { mergedFrom: [row.mergedFrom] } : {}),
  };
}

/** The element IDs operations in Vellum's wire form create or change. */
function idsIn(operations: unknown): Set<string> {
  const ids = new Set<string>();
  const visit = (list: readonly unknown[]): void => {
    for (const each of list) {
      const operation = each as {
        op?: string;
        isDelete?: boolean;
        elements?: readonly { id?: unknown }[];
        element?: unknown;
        subOperations?: readonly unknown[];
      };
      if (operation.op === "composite") {
        visit(operation.subOperations ?? []);
      } else if (operation.op === "createDelete") {
        if (!operation.isDelete) {
          for (const element of operation.elements ?? []) {
            if (typeof element.id === "string") {
              ids.add(element.id);
            }
          }
        }
      } else if (typeof operation.element === "string") {
        ids.add(operation.element);
      }
    }
  };
  visit(Array.isArray(operations) ? operations : []);
  return ids;
}

/** The element IDs of a project in Vellum's wire form, leaving out File nodes. */
function idsOf(project: unknown): Set<string> {
  const elements = (project as { elements?: readonly { id?: unknown }[] })?.elements ?? [];
  return new Set(
    elements.map((element) => element.id).filter((id): id is string => typeof id === "string" && !isFileNode(id)),
  );
}

/** The elements of each past version, by ID. */
const PAST_ELEMENTS = new WeakMap<Resource, ReadonlyMap<string, EObject>>();

/**
 * A past version's elements by ID, indexed once, since it is read-only. The resource's own index finds an element that
 * is there just as fast, but searches the whole model for one that isn't, which comparing versions asks for every
 * element added since.
 */
function pastElementsById(resource: Resource): ReadonlyMap<string, EObject> {
  let elements = PAST_ELEMENTS.get(resource);
  if (elements === undefined) {
    elements = new Map(elementsOf(resource).map((object) => [idOf(object), object]));
    PAST_ELEMENTS.set(resource, elements);
  }
  return elements;
}

/** Every object of a resource, in model order. */
function elementsOf(resource: Resource): EObject[] {
  const all: EObject[] = [];
  const visit = (object: EObject): void => {
    all.push(object);
    for (const child of object.eContents()) {
      visit(child);
    }
  };
  for (const root of resource.contents.toArray() as EObject[]) {
    visit(root);
  }
  return all;
}

function detailOf(e: unknown): string {
  return String((e as { message?: unknown })?.message ?? e);
}
