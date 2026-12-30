// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The EDocument API for browser apps (05-browser.md, WEB-01 and WEB-02): the same actions, names and EDOC codes as the
// Java API, as asynchronous calls.
import type { CommandStack, EditingDomain } from "@emf-sapwood/edit";
import type { EObject, EStructuralFeature, Resource } from "@emf-sapwood/core";
import type { EDocumentAttachments } from "./attachments.ts";
import { EDocumentError, type EDocumentErrorInfo } from "./errors.ts";
import { message } from "./messages.ts";

/** What Close does with unsaved changes (02-engines.md, Closing with unsaved changes). */
export type UnsavedChanges = "save" | "discard";

/** A problem the user is asked about before an action goes ahead (SPI-10), such as EDOC-103. */
export interface EDocumentDiagnostic {
  readonly error: EDocumentErrorInfo;
  readonly values: Readonly<Record<string, unknown>>;
  /** The message from the catalog, filled in. */
  readonly message: string;
}

/** Options every action takes. */
export interface EDocumentOptions {
  /**
   * Asks the user whether to go ahead despite a warning, such as EDOC-103 before replacing a document. Without it the
   * action doesn't go ahead and fails with the warning's code (05-browser.md, Asking the user).
   */
  readonly confirm?: (diagnostic: EDocumentDiagnostic) => Promise<boolean>;
  /** Opens the document read-only: Save fails with EDOC-402. */
  readonly readOnly?: boolean;
  /**
   * For New: the attachments that hold the content of the attachment values in the new model, which New stores with
   * the document (FS-04, API). Save On... sets it to the original document's.
   */
  readonly contentSource?: EDocumentAttachments;
  /**
   * For Open of a partitioned XMI document (FS-03): how many partitions to keep in memory. With it, Open loads only the
   * root partition, and the document's `partitions` loads the rest as they are reached and unloads the least recently
   * used unedited ones past the budget (05-browser.md, Eviction). Without it, or with 0, the document is loaded whole.
   */
  readonly evictionBudget?: number;
  /**
   * For Open, New and Checkout on an engine with branches (ON-06): the branch the document is on, by its name, rather
   * than the one the engine starts with. EDOC-106 if there is no such branch; engines without branches ignore it.
   */
  readonly branch?: string;
}

/**
 * A partitioned document's partitions, when it was opened with an `evictionBudget` (05-browser.md, Eviction). A part
 * of the model in a partition that isn't loaded is a proxy: `get` and `getAt` load what they reach, where `eGet` would
 * return the proxy. Then partitions past the budget are unloaded, least recently used first, never the root's and
 * never one with edits; their objects become proxies again.
 */
export interface EDocumentPartitions {
  /** The most partitions kept in memory, unless more have edits. */
  readonly budget: number;
  /** The URIs of the partitions in memory, the root's first. */
  readonly loaded: readonly string[];
  /**
   * A feature's value, after loading the partitions its proxies name.
   * @throws EDocumentException EDOC-304 for a partition that isn't stored, EDOC-301 for one that can't be read
   */
  get(object: EObject, feature: EStructuralFeature | string): Promise<unknown>;
  /**
   * One element of a many-valued feature, after loading only its partition.
   * @throws EDocumentException as {@link get}
   */
  getAt(object: EObject, feature: EStructuralFeature | string, index: number): Promise<EObject>;
}

/** A failed action (SPI-07): its EDOC code, its values and the catalog's message, filled in. */
export class EDocumentException extends Error {
  readonly error: EDocumentErrorInfo;
  readonly values: Readonly<Record<string, unknown>>;

  constructor(error: EDocumentErrorInfo, values: Readonly<Record<string, unknown>>, options?: { cause?: unknown }) {
    super(message(error, values), options);
    this.name = "EDocumentException";
    this.error = error;
    this.values = values;
  }

  /** The code, such as `EDOC-101`. */
  get code(): string {
    return this.error.code;
  }

  /** The diagnostic the exception carries, as `confirm` is given it. */
  get diagnostic(): EDocumentDiagnostic {
    return { error: this.error, values: this.values, message: this.message };
  }
}

/**
 * An element's sharing state (SH-08), as Java's `EDocumentObjectState`: added since the last commit, unchanged,
 * changed since the last commit, left to resolve by an Update, or not fetched.
 */
export type EDocumentObjectState = "NEW" | "CLEAN" | "CHANGED" | "CONFLICT" | "NOT_LOADED";

/** What a document's listeners hear (SPI-11). */
export interface EDocumentListener {
  saved?(document: EDocument): void;
  /** Unsaved changes appeared, or went away through Save or Undo. */
  dirtyChanged?(document: EDocument): void;
  closed?(document: EDocument): void;
  /** A shared document's server announced a version the document isn't based on, or it caught up again. */
  serverChanged?(document: EDocument): void;
  /**
   * A shared document's element states (SH-08) changed other than by an edit: after Save, Commit, Update, Sync or
   * resolving conflicts. An edit's own change is known from the command stack.
   */
  statesChanged?(document: EDocument): void;
}

/**
 * What a document can hold beyond its model and attachments, which Save On... leaves behind (EDOC-801), as Java's
 * `EDocumentFeature`: so far a shared document's version history.
 */
export type EDocumentFeature = "version history";

/** A commit in a shared document's history (ON-06), as Java's `EDocumentCommit`. */
export interface EDocumentCommit {
  /** The engine's identifier for the commit, such as a Vellum version ID. */
  readonly id: string;
  /** When it was committed; the epoch when the server doesn't say. */
  readonly time: Date;
  /** Who committed it, or "" if unknown. */
  readonly user: string;
  /** Its comment, or "" if it has none. */
  readonly comment: string;
  /** For a commit that merged another branch, the IDs of the commits it merged; undefined for any other. */
  readonly mergedFrom?: readonly string[];
}

/**
 * A shared document's version history (ON-06), as Java's `EDocumentHistory`: each call asks the server, so each returns a
 * promise.
 */
export interface EDocumentHistory {
  /**
   * The commits of the document, newest first; with `element`, those that added or changed it, not its contents. An
   * element no commit holds yet, such as one only an uncommitted change created, has none.
   */
  getCommits(element?: EObject): Promise<EDocumentCommit[]>;
  /**
   * The document's elements that `commit` added or changed, as they are now; elements deleted since are left out.
   * Rejects with an `Error` for a commit that isn't in the history.
   */
  getChanged(commit: EDocumentCommit): Promise<EObject[]>;
  /**
   * Opens a second document, read-only, showing the model as `commit` left it. Its history stops at its commit, and
   * Open of the same URI still gives the document as it is now (EDOC-105). The caller closes it.
   */
  open(commit: EDocumentCommit, options?: EDocumentOptions): Promise<EDocument>;
  /**
   * The element of `other`, a document open on the same model (this one, or one {@link open} gave), with the same
   * identity as `element`, or null if it has none there.
   */
  getCounterpart(element: EObject, other: EDocument): EObject | null;
}

/**
 * The branches of the repository a document is in (ON-06), as Java's `EDocumentBranches`: calls that may ask the server
 * return promises. Each branch the document has been on has a local copy of its own, with its own uncommitted changes.
 */
export interface EDocumentBranches {
  /** The name of the branch the document is on. */
  readonly branch: string;
  /**
   * The name of every branch: the one the repository started with first, then by name. When the server can't be reached,
   * those with a local copy.
   */
  getBranches(): Promise<string[]>;
  /**
   * Creates a branch, and returns its name. The document stays on its branch, and its uncommitted changes aren't in the
   * new one.
   * @param from a commit of the document's history to start from, or none for the version the local copy last had from
   *     the server
   * @throws EDocumentException EDOC-107 if there is a branch of that name
   */
  createBranch(name: string, from?: EDocumentCommit): Promise<string>;
  /**
   * Saves the document, then shows it as it is on `branch`. The uncommitted changes of the branch it leaves stay there,
   * for when it comes back. The document has another root, root resource and editing domain, as after Save As..., and
   * its undo history is gone.
   * @throws EDocumentException EDOC-106 if there is no such branch; the document then stays on its branch, saved
   */
  switchTo(branch: string): Promise<void>;
  /**
   * Saves the document, then merges what `branch` did since the two last met into its uncommitted changes. The next
   * Commit records the merge, so it has to be committed even if it brought no changes.
   * @throws EDocumentException EDOC-702 on conflicts, with nothing merged until they are resolved, or on duplicate keys
   *     to decide; EDOC-709 if a merge of another branch waits to be committed; EDOC-106 if there is no such branch
   */
  merge(branch: string): Promise<void>;
}

/** An open document (SPI-02). */
export interface EDocument {
  readonly uri: string;
  /** The name to show the user: the last segment of the URI without its extension. */
  readonly displayName: string;
  readonly engine: EDocumentEngine;
  readonly rootResource: Resource;
  readonly root: EObject;
  readonly editingDomain: EditingDomain;
  readonly commandStack: CommandStack;
  readonly isOpen: boolean;
  readonly isSaveNeeded: boolean;
  readonly isReadOnly: boolean;
  /** The document's attachment content (FS-04); undefined where the engine doesn't keep content in the browser yet. */
  readonly attachments?: EDocumentAttachments;
  /** A partitioned document's partitions, when it was opened with an `evictionBudget` (05-browser.md, Eviction). */
  readonly partitions?: EDocumentPartitions;
  /** What Save On... would leave behind and asks about first (EDOC-801); none when undefined. */
  readonly features?: readonly EDocumentFeature[];
  /**
   * The document's version history (ON-06), or null or undefined for engines without one, for a closed document and for
   * one never shared.
   */
  readonly history?: EDocumentHistory | null;
  /**
   * The branches of the repository the document is in (ON-06), or null or undefined for engines without any, for a closed
   * document, one never shared and a past version.
   */
  readonly branches?: EDocumentBranches | null;
  /**
   * The element's sharing state (SH-08), or null for engines that don't share, such as XMI, and for an object that isn't
   * in the open document.
   */
  objectState(object: EObject): EDocumentObjectState | null;
  save(options?: EDocumentOptions): Promise<void>;
  saveAs(uri: string, options?: EDocumentOptions): Promise<void>;
  /** Save On... onto `target`, this document's engine unless another is given; {@link EDocumentEngines.saveOn} finds it. */
  saveOn(uri: string, options?: EDocumentOptions, target?: EDocumentEngine): Promise<EDocument>;
  close(unsavedChanges?: UnsavedChanges, options?: EDocumentOptions): Promise<void>;
  addListener(listener: EDocumentListener): void;
  removeListener(listener: EDocumentListener): void;
}

/** A storage engine (SPI-01). */
export interface EDocumentEngine {
  /** The short ID, such as `xmi`. */
  readonly id: string;
  /** The name messages use, such as `XMI`. */
  readonly name: string;
  /** The schemes it serves, such as `opfs`. */
  readonly schemes: readonly string[];
  canHandle(uri: string): boolean;
  create(uri: string, root: EObject, options?: EDocumentOptions): Promise<EDocument>;
  open(uri: string, options?: EDocumentOptions): Promise<EDocument>;
}

/** The engines an app uses, found by a URI's scheme (WEB-02), and the documents open through them. */
export class EDocumentEngines {
  readonly #engines: EDocumentEngine[] = [];
  readonly #open = new Map<string, EDocument>();

  register(engine: EDocumentEngine): void {
    this.#engines.push(engine);
  }

  /** The engine that serves `uri`. @throws EDocumentException EDOC-104 when none does */
  engineFor(uri: string): EDocumentEngine {
    const engine = this.#engines.find((each) => each.canHandle(uri));
    if (engine === undefined) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    return engine;
  }

  /** New: stores `root` as a new document at `uri` and opens it. @throws EDocumentException EDOC-105 if `uri` is open */
  async create(uri: string, root: EObject, options?: EDocumentOptions): Promise<EDocument> {
    this.#notOpen(uri);
    return this.#track(await this.engineFor(uri).create(uri, root, options));
  }

  /** Open. If this set already has the document open, returns it as it is (EDOC-105). */
  async open(uri: string, options?: EDocumentOptions): Promise<EDocument> {
    const open = this.#open.get(uri);
    if (open !== undefined) {
      return open;
    }
    return this.#track(await this.engineFor(uri).open(uri, options));
  }

  /**
   * Save On... (SPI-09): writes a copy of `document` to `uri`, on whichever engine serves it, and opens the copy as its
   * own document. `document` stays open, unchanged.
   */
  async saveOn(document: EDocument, uri: string, options?: EDocumentOptions): Promise<EDocument> {
    this.#notOpen(uri);
    return this.#track(await document.saveOn(uri, options, this.engineFor(uri)));
  }

  /** The open document at `uri`, if any. */
  getOpen(uri: string): EDocument | undefined {
    return this.#open.get(uri);
  }

  #notOpen(uri: string): void {
    if (this.#open.has(uri)) {
      throw new EDocumentException(EDocumentError.ALREADY_OPEN, { uri: displayName(uri) });
    }
  }

  #track(document: EDocument): EDocument {
    let at = document.uri;
    this.#open.set(at, document);
    document.addListener({
      saved: (saved) => {
        if (saved.uri !== at) {
          this.#open.delete(at); // Save As... moved it
          at = saved.uri;
          this.#open.set(at, saved);
        }
      },
      closed: () => this.#open.delete(at),
    });
    return document;
  }
}

/** The scheme of `uri`, without its colon, in lower case. */
/**
 * Asks, through `options.confirm`, before Save On... leaves each of `document`'s features behind on `target`
 * (EDOC-801); without a yes, fails with that warning and nothing is copied.
 */
export async function confirmFeaturesLeftBehind(
  document: EDocument,
  target: EDocumentEngine,
  options: EDocumentOptions,
): Promise<void> {
  for (const feature of document.features ?? []) {
    const warning = new EDocumentException(EDocumentError.FEATURE_NOT_CARRIED, {
      target: target.name,
      feature,
      uri: document.displayName,
    });
    if (options.confirm === undefined || !(await options.confirm(warning.diagnostic))) {
      throw warning;
    }
  }
}

export function scheme(uri: string): string {
  const colon = uri.indexOf(":");
  return colon > 0 ? uri.slice(0, colon).toLowerCase() : "";
}

/** The last segment of `uri`, decoded, without its extension, as Java's `EDocumentNames.displayName`. */
export function displayName(uri: string): string {
  const path = uri.split(/[?#]/, 1)[0];
  const segment = path.slice(path.lastIndexOf("/") + 1);
  if (segment === "" || segment.endsWith(":")) {
    return uri;
  }
  let name = segment;
  try {
    name = decodeURIComponent(segment);
  } catch {
    // keep it as written
  }
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(0, dot) : name;
}
