// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// A document of an EMFStore project (05-browser.md, EMFStore engine).
import { type EList, type EObject, type EStructuralFeature, Resource, type ResourceSet } from "@emf-sapwood/core";
import { type CommandStack, EditingDomain } from "@emf-sapwood/edit";
import {
  confirmFeaturesLeftBehind,
  copyOf,
  displayName,
  type EDocument,
  type EDocumentEngine,
  EDocumentError,
  EDocumentException,
  type EDocumentListener,
  type EDocumentObjectState,
  type EDocumentOptions,
  scheme,
  type UnsavedChanges,
} from "@humanfactor/bindery-web";
import { type EmfStoreAddress, formatAddress } from "./address.ts";
import { confirmWithoutAttachments } from "./errors.ts";
import type { EmfStoreFolders } from "./folders.ts";
import type { EmfStoreDocumentEngine } from "./index.ts";
import type { EmfStoreProject } from "./project.ts";

export type Resolution = "KEEP_MINE" | "KEEP_THEIRS";

/** A feature both sides of a conflict changed: the value the model has (`mine`) and the server's (`theirs`). */
export interface EmfStoreConflictFeature {
  readonly feature: EStructuralFeature;
  /** The model's value: an array for a many-valued feature. */
  readonly mine: unknown;
  /** The server's value: an array for a many-valued feature. An object the local copy doesn't have is `undefined`. */
  readonly theirs: unknown;
}

/** An element the last Update or Sync conflicted over (SH-09), as the desktop's `EDocumentConflict`. */
export interface EmfStoreConflict {
  readonly element: EObject;
  /** Whether another user deleted it, so that only theirs can be kept. */
  readonly deleted: boolean;
  /** The elements decided together with it: keeping theirs for one keeps theirs for all. */
  readonly linked: readonly EObject[];
  /** Empty when another user deleted the element. */
  readonly features: readonly EmfStoreConflictFeature[];
}

export class EmfStoreDocument implements EDocument {
  readonly engine: EmfStoreDocumentEngine;
  readonly #readOnly: boolean;
  readonly #listeners: EDocumentListener[] = [];
  #project: EmfStoreProject;
  #address: EmfStoreAddress;
  #rootId: string;
  #root: EObject;
  #view: Resource;
  #domain: EditingDomain;
  #open = true;
  #dirty = false;
  /** Whether there are unsaved changes that the command stack doesn't know, or that are being saved. */
  #unsaved = false;

  /** @internal Use the engine's `open` or `create`. */
  constructor(engine: EmfStoreDocumentEngine, project: EmfStoreProject, address: EmfStoreAddress, root: EObject, readOnly: boolean) {
    this.engine = engine;
    this.#readOnly = readOnly;
    this.#project = project;
    this.#address = address;
    this.#root = root;
    this.#rootId = project.copy.elementId(root)!;
    this.#view = this.#viewOf();
    this.#domain = this.#newDomain();
    project.add(this);
  }

  get uri(): string {
    return formatAddress(this.#address);
  }

  /** Whether the document can't be changed: it was opened so, or `isUpgradeNeeded`. */
  get isReadOnly(): boolean {
    return this.#readOnly || this.isUpgradeNeeded;
  }

  /**
   * Whether the project's model was upgraded on the server while saved changes waited here (EDOC-206), as Commit, Update
   * or Sync found out. The document is read-only then. Save On... keeps the changes, and the engine's Checkout drops them.
   */
  get isUpgradeNeeded(): boolean {
    return this.#project.isUpgradeNeeded;
  }

  get displayName(): string {
    return this.#address.path.at(-1)!;
  }

  get root(): EObject {
    return this.#root;
  }

  /** A view of the project's resource: its one element is the root element, and it can't be changed. */
  get rootResource(): Resource {
    return this.#view;
  }

  get editingDomain(): EditingDomain {
    return this.#domain;
  }

  get commandStack(): CommandStack {
    return this.#domain.commandStack;
  }

  get isOpen(): boolean {
    return this.#open;
  }

  get isSaveNeeded(): boolean {
    return this.#open && (this.#unsaved || this.commandStack.isSaveNeeded);
  }

  /** Whether the server has a version that Update or Sync hasn't brought in yet. */
  get isOutOfDate(): boolean {
    return this.#open && this.#project.isOutOfDate;
  }

  /**
   * Whether the project has saved changes, of any of its documents, that the server hasn't received. Without a
   * storage they are kept in memory only, so an app should warn before its page closes.
   */
  get hasPending(): boolean {
    return this.#open && this.#project.hasPending;
  }

  /** The number of elements the last Update or Sync conflicted over, until they're resolved. */
  get conflictCount(): number {
    return this.#open ? this.conflicts().length : 0;
  }

  /** The elements of the project the last Update or Sync conflicted over (SH-09), until a Commit, Update or Sync succeeds. */
  conflicts(): EmfStoreConflict[] {
    this.#mustBeOpen();
    return this.#project.conflicts.flatMap(({ elements }) =>
      elements.map(({ element, deleted, features }) => ({
        element,
        deleted,
        linked: elements.map((each) => each.element).filter((each) => each !== element),
        features: deleted ? [] : features.map(({ feature, theirs }) => {
          const mine = element.eGet(feature);
          return { feature, mine: feature.many ? (mine as EList<unknown>).toArray() : mine, theirs };
        }),
      })),
    );
  }

  objectState(object: EObject): EDocumentObjectState | null {
    if (!this.#open || !this.#contains(object)) {
      return null;
    }
    const id = this.#project.copy.elementId(object);
    if (id === null) {
      return null;
    }
    return this.#project.hasConflict(id) ? "CONFLICT" : this.#project.stateOf(id);
  }

  /**
   * Save: keeps the changes for the next Commit, on the device if the client has a storage, and commits nothing. The project's documents are saved together, so it
   * asks first if others have unsaved changes (EDOC-407).
   */
  save(options: EDocumentOptions = {}): Promise<void> {
    return this.#action(async () => {
      if (this.isSaveNeeded) {
        await this.#save(options);
      }
    }, false);
  }

  /** Commit (SH-04): saves, then sends the project's changes as a new version. EDOC-703 if the server has a newer one. */
  commit(message: string, options: EDocumentOptions = {}): Promise<void> {
    return this.#action(async () => {
      await this.#save(options);
      await this.#project.commit(message, this.uri);
    });
  }

  /**
   * Update (SH-04): saves, then brings the server's newer versions into every document of the project. A conflict leaves
   * the model as it was and fails with EDOC-702; `resolve` settles it.
   */
  update(options: EDocumentOptions = {}): Promise<void> {
    return this.#action(async () => {
      await this.#save(options);
      await this.#project.update(this);
    });
  }

  /** Sync (SH-04): Update, then Commit. Starts again when another user commits in between. */
  sync(message: string, options: EDocumentOptions = {}): Promise<void> {
    return this.#action(async () => {
      await this.#save(options);
      await this.#project.sync(this, message);
    });
  }

  /**
   * Resolve (SH-09): brings the server's newer versions in, keeping mine or theirs for every conflict, or as chosen for
   * each element, mine where nothing is chosen. EDOC-702 again if newer versions conflict that weren't there before.
   */
  resolve(choices: Resolution | ReadonlyMap<EObject, Resolution>, options: EDocumentOptions = {}): Promise<void> {
    return this.#action(async () => {
      const theirs: string[] = [];
      const mine: string[] = [];
      for (const { ids, elements } of this.#project.conflicts) {
        const keepTheirs = typeof choices === "string" ? choices === "KEEP_THEIRS" : elements.some(({ element, deleted }) => {
          const choice = choices.get(element);
          if (deleted && choice === "KEEP_MINE") {
            throw new Error("Another user deleted the element; only theirs can be kept");
          }
          return deleted || choice === "KEEP_THEIRS";
        });
        (keepTheirs ? theirs : mine).push(...ids);
      }
      await this.#save(options);
      await this.#project.update(this, { theirs, mine });
    });
  }

  /**
   * Save As...: a copy of the document as it is now, in this project or another on the same server, sent by the next
   * Commit. The document then shows the copy, and the original keeps its last save. Another server fails with EDOC-102.
   */
  async saveAs(uri: string, options: EDocumentOptions = {}): Promise<void> {
    this.#mustBeOpen();
    if (!this.engine.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    const address = this.engine.address(uri);
    if (address.server !== this.#address.server) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: "EMFStore" });
    }
    const target = await this.engine.projectAt(address);
    const left = this.#project;
    try {
      await target.oneAtATime(async () => {
        await this.engine.confirmPlace(target, address, options);
        const copy = copyOf(this.#root);
        if (this.isSaveNeeded) {
          await left.confirmOthers(this, "discarded", options);
        }
        await target.confirmOthers(target === left ? this : null, "saved", options);
        await target.change(uri, () => {
          if (target === left && this.isSaveNeeded) {
            left.takeBack();
          }
          target.folders.store(address.path, copy);
        });
        if (target !== left && this.isSaveNeeded) {
          await left.discard(this.uri);
        }
        this.#project = target;
        this.#address = address;
        this.#rootId = target.copy.elementId(copy)!;
        target.add(this);
        this.#show(copy);
      });
    } finally {
      target.leave();
      if (this.#project !== left) {
        left.remove(this);
        await left.closed;
      }
    }
  }

  /**
   * Save On...: a copy at `uri`, made by `target` (New there), opened as its own document. This one is unchanged. Asks
   * first if the model has attachments, whose content the copy won't have (EDOC-801).
   */
  async saveOn(uri: string, options: EDocumentOptions = {}, target: EDocumentEngine = this.engine): Promise<EDocument> {
    this.#mustBeOpen();
    if (!target.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    await confirmFeaturesLeftBehind(this, target, options);
    if (target.id !== this.engine.id) { // whose New asks
      await confirmWithoutAttachments(this.#root, this.uri, target, options);
    }
    return target.create(uri, copyOf(this.#root), options);
  }

  /** Close: with Discard, takes back the changes since the last Save. Saved changes wait for the next Open and Commit. */
  async close(unsavedChanges?: UnsavedChanges, options: EDocumentOptions = {}): Promise<void> {
    if (!this.#open) {
      return;
    }
    await this.#project.oneAtATime(async () => {
      if (this.isSaveNeeded) {
        if (unsavedChanges === undefined) {
          throw new Error(`${this.displayName} has unsaved changes: close it with "save" or "discard"`);
        }
        if (unsavedChanges === "save") {
          await this.#save(options);
        } else {
          await this.#project.confirmOthers(this, "discarded", options);
          await this.#project.discard(this.uri);
        }
      }
      if (this.#open) {
        this.#end();
      }
    });
    await this.#project.closed; // from then on another tab can have the copy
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

  /** @internal */
  fire(event: Exclude<keyof EDocumentListener, never>): void {
    for (const listener of [...this.#listeners]) {
      listener[event]?.(this);
    }
  }

  /** @internal The changes up to now are being saved. Until `wasSaved`, the document still has unsaved changes. */
  isBeingSaved(): void {
    this.#unsaved = this.isSaveNeeded;
    this.commandStack.saveIsDone();
  }

  /** @internal The changes up to the last `isBeingSaved` are saved. */
  wasSaved(): void {
    const isDirty = this.#dirty;
    this.#unsaved = false;
    if (isDirty) {
      this.fire("saved");
    }
    this.#checkDirty();
  }

  /**
   * @internal After the copy changed: earlier commands may no longer apply. A document that another user deleted closes.
   * @param reloaded whether all elements are new objects
   * @param unsaved whether the copy has changes of this document that aren't saved
   */
  showAgain(reloaded: boolean, unsaved = false): void {
    this.#unsaved = unsaved;
    const root = this.#project.copy.element(this.#rootId);
    if (root === null || root.eResource() !== this.#project.copy.resource) {
      this.#end();
    } else if (reloaded || root !== this.#root) {
      this.#show(root);
    } else {
      this.commandStack.flush();
      this.#checkDirty();
    }
  }

  /** @internal Once `isUpgradeNeeded`. */
  becomesReadOnly(): void {
    this.#domain.setReadOnly(this.#project.copy.resource, true);
  }

  /** @internal Takes the address the project's folders give the document now. */
  relocate(folders: EmfStoreFolders): void {
    const item = this.#open ? folders.documents().find((each) => each.root === this.#root) : undefined;
    if (item !== undefined && item.path.join("/") !== this.#address.path.join("/")) {
      this.#address = { ...this.#address, path: item.path };
      this.#view.uri = this.uri;
      this.fire("saved"); // as after Save As..., so that the app finds it under its new address
    }
  }

  #show(root: EObject): void {
    this.commandStack.flush();
    this.#root = root;
    this.#view = this.#viewOf();
    this.#domain = this.#newDomain();
    this.fire("saved");
    this.#checkDirty();
  }

  #end(): void {
    this.commandStack.flush();
    this.#open = false;
    this.#dirty = false;
    this.#project.remove(this);
    this.fire("closed");
  }

  async #save(options: EDocumentOptions): Promise<void> {
    await this.#project.confirmOthers(this, "saved", options);
    await this.#project.save(this.uri);
  }

  /** @param sends whether the action exchanges changes with the server */
  #action(action: () => Promise<void>, sends = true): Promise<void> {
    return this.#project.oneAtATime(async () => {
      this.#mustBeOpen();
      if (sends && !this.#readOnly) {
        this.#project.checkCurrent(this.uri);
      }
      if (this.isReadOnly) {
        throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.displayName });
      }
      await action();
    });
  }

  #contains(object: EObject | null): boolean {
    for (let each = object; each != null; each = each.eContainer()) {
      if (each === this.#root) {
        return true;
      }
    }
    return false;
  }

  #viewOf(): Resource {
    return new RootView(this.uri, this.#project.copy.resource, this.#root);
  }

  #newDomain(): EditingDomain {
    const { resource } = this.#project.copy;
    const domain = new EditingDomain(resource.resourceSet!);
    domain.setReadOnly(resource, this.isReadOnly);
    domain.commandStack.addCommandStackListener(() => this.#checkDirty());
    return domain;
  }

  #checkDirty(): void {
    const dirty = this.isSaveNeeded;
    if (dirty !== this.#dirty) {
      this.#dirty = dirty;
      this.fire("dirtyChanged");
    }
  }

  #mustBeOpen(): void {
    if (!this.#open) {
      throw new Error(`${displayName(this.uri)} is closed`);
    }
  }
}

/** Shows one element of a resource as the only content of another, without containing it. */
class RootView extends Resource {
  readonly #resource: Resource;
  readonly #contents: EList<EObject>;

  constructor(uri: string, resource: Resource, root: EObject) {
    super(uri);
    this.#resource = resource;
    this.#contents = new OneElement(root);
  }

  override get contents(): EList<EObject> {
    // the superclass may ask before the constructor is done
    return #contents in this ? this.#contents : super.contents;
  }

  override get resourceSet(): ResourceSet | null {
    return this.#resource.resourceSet;
  }

  override get isLoaded(): boolean {
    return true;
  }

  override getID(object: EObject): string | null {
    return this.#resource.getID(object);
  }

  override getURIFragment(object: EObject): string | null {
    return this.#resource.getURIFragment(object);
  }

  override getEObject(fragment: string): EObject | null {
    return this.#resource.getEObject(fragment);
  }
}

class OneElement implements EList<EObject> {
  readonly size = 1;
  readonly #element: EObject;

  constructor(element: EObject) {
    this.#element = element;
  }

  get(index: number): EObject {
    if (index !== 0) {
      throw new RangeError(`There is no element ${index}`);
    }
    return this.#element;
  }

  contains(value: EObject): boolean {
    return value === this.#element;
  }

  indexOf(value: EObject): number {
    return this.contains(value) ? 0 : -1;
  }

  toArray(): EObject[] {
    return [this.#element];
  }

  [Symbol.iterator](): Iterator<EObject> {
    return this.toArray()[Symbol.iterator]();
  }

  add = refuse;
  addAt = refuse;
  addAll = refuse;
  addAllAt = refuse;
  set = refuse;
  remove = refuse;
  removeAt = refuse;
  removeAll = refuse;
  move = refuse;
  clear = refuse;
}

function refuse(): never {
  throw new Error("A document has one root element, which can't be replaced");
}
