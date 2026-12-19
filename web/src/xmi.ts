// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The browser's XMI engine (05-browser.md, XMI engine): XMI documents in the browser's private file system, in files
// the user picks, in memory, and read-only over http(s), edited through Sapwood's editing domain.
import {
  type EObject,
  type EStructuralFeature,
  globalRegistry,
  MemoryURIHandler,
  type Resource,
  ResourceSet,
  type StoredContents,
  URI,
  type URIHandler,
  versionOf,
  compareVersions,
} from "@emf-sapwood/core";
import { type CommandStack, EditingDomain } from "@emf-sapwood/edit";
import { HttpURIHandler, OPFSURIHandler, partitionURI, TesseraStore } from "@emf-sapwood/storage";
import { loadXmi, rootNsURI, xmiFormat } from "@emf-sapwood/xmi";
import {
  displayName,
  type EDocument,
  type EDocumentEngine,
  EDocumentException,
  type EDocumentListener,
  type EDocumentObjectState,
  type EDocumentOptions,
  type EDocumentPartitions,
  scheme,
  type UnsavedChanges,
} from "./document.ts";
import {
  attachmentValues,
  bytesOf,
  EDocumentAttachment,
  type EDocumentAttachments,
  type EDocumentAttachmentsRemoved,
  inlineContent,
  installAttachmentConversion,
} from "./attachments.ts";
import { EDocumentError, type EDocumentErrorInfo } from "./errors.ts";

/** The namespace URI of a Tessera descriptor (FS-03), which the browser opens read-only (05-browser.md, XMI engine). */
const PARTITIONED = "http://www.humanfactor.com/bindery/partitioned/";

/** Where a document is stored, and whether the engine may write there (WEB-04). */
interface Store {
  readonly handler: URIHandler;
  readonly writable: boolean;
}

/** Options for {@link XmiDocumentEngine}. */
export interface XmiDocumentEngineOptions {
  /** The Origin Private File System root for `opfs:`; the origin's own unless another is given. */
  readonly opfsRoot?: () => Promise<FileSystemDirectoryHandle>;
  /** The fetch function for `http:` and `https:`; the global one unless another is given. */
  readonly fetch?: typeof fetch;
  /** Headers sent with every http(s) request, such as an `Authorization` header. */
  readonly headers?: Record<string, string> | (() => Record<string, string> | Promise<Record<string, string>>);
  /** The store for `mem:`; one of the engine's own unless another is given, so several engines can share one. */
  readonly memory?: URIHandler;
}

/** The XMI engine for browser apps, short ID `xmi`, as the desktop's (FS-01, WEB-03). */
export class XmiDocumentEngine implements EDocumentEngine {
  readonly id = "xmi";
  readonly name = "XMI";
  readonly schemes = ["opfs", "picked", "mem", "http", "https"] as const;
  readonly #stores: Map<string, Store>;
  readonly #picked = new PickedFileURIHandler();

  constructor(options: XmiDocumentEngineOptions = {}) {
    const http: Store = {
      handler: new HttpURIHandler({ fetch: options.fetch, headers: options.headers }),
      writable: false,
    };
    this.#stores = new Map<string, Store>([
      ["opfs", { handler: new OPFSURIHandler({ root: options.opfsRoot }), writable: true }],
      ["picked", { handler: this.#picked, writable: true }],
      ["mem", { handler: options.memory ?? new MemoryURIHandler("mem"), writable: true }],
      ["http", http],
      ["https", http],
    ]);
  }

  canHandle(uri: string): boolean {
    return this.#stores.has(scheme(uri));
  }

  /**
   * Registers a file the user picked with the browser's file picker (`showOpenFilePicker` or `showSaveFilePicker`) and
   * returns the `picked:` URI to open it, or save to it, by.
   */
  pick(handle: FileSystemFileHandle): string {
    return this.#picked.register(handle);
  }

  /**
   * Registers a folder the user picked with `showDirectoryPicker` and returns the `picked:` URI of the folder, ending
   * in `/`, to open documents in it, or save them to it, by. A document in a picked folder keeps its attachment content
   * beside it, as on the desktop; a picked file has no folder to keep it in (05-browser.md, Attachments).
   */
  pickFolder(handle: FileSystemDirectoryHandle): string {
    return this.#picked.registerFolder(handle);
  }

  /** New: stores `root` as a new document, asking (EDOC-103) before replacing what is stored at `uri`. */
  async create(uri: string, root: EObject, options: EDocumentOptions = {}): Promise<EDocument> {
    const store = this.#store(uri, true);
    await this.#mayReplace(store, uri, options);
    const document = new XmiDocument(this, uri, store, newResource(uri, store), false, undefined, options.contentSource);
    // Content first, so a root whose content can't be stored stays where it was.
    // Without a content source, such as from a browser Vellum document, which keeps no content yet, values whose content
    // New isn't given are kept as they are (05-browser.md, Attachments).
    await document.storedAttachments.store(store, uri, ATTACHMENT_NOT_SAVED, [root], options.contentSource === undefined);
    document.rootResource.contents.add(root);
    await document.write(SAVE_FAILED);
    return document;
  }

  /** Open: reads the document at `uri` (EDOC-101, EDOC-301, EDOC-302, EDOC-201, EDOC-202). */
  async open(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const store = this.#store(uri, false);
    const stored = await read(store, uri);
    const resource = newResource(uri, store);
    const nsURI = rootNsURI(stored.contents);
    if (nsURI?.startsWith(PARTITIONED)) {
      return this.#openPartitioned(uri, store, stored.contents, options);
    }
    if (nsURI !== null && globalRegistry.getEPackage(nsURI) === null) {
      throw new EDocumentException(EDocumentError.UNKNOWN_CONTENT_TYPE, { uri: displayName(uri), nsUri: nsURI });
    }
    const older = nsURI === null ? null : olderThanRequired(nsURI);
    if (older !== null && !options.readOnly) {
      throw new EDocumentException(EDocumentError.UPGRADE_NEEDED, {
        uri: displayName(uri),
        from: older.from,
        to: older.to,
      });
    }
    installAttachmentConversion();
    try {
      loadXmi(resource, stored.contents);
    } catch (e) {
      const detail = resource.errors.map((each) => each.message).join("; ") || String((e as Error)?.message ?? e);
      throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail }, { cause: e });
    }
    if (resource.contents.size === 0) {
      throw new EDocumentException(EDocumentError.MISSING_ROOT, { uri: displayName(uri) });
    }
    const readOnly = !store.writable || options.readOnly === true;
    return new XmiDocument(this, uri, store, resource, readOnly, stored.contents);
  }

  /**
   * Open of a Tessera-partitioned document (FS-03): reads the descriptor at `uri`, then the root partition and every
   * partition it reaches, and opens the document read-only (05-browser.md, XMI engine, Partitioned documents). With an
   * `evictionBudget`, it reads the root partition only, and the document's `partitions` reads the rest (Eviction).
   * @throws RangeError for an `evictionBudget` that isn't a whole number of at least 0
   * @throws EDocumentException EDOC-301 for a descriptor without its partitions, EDOC-201, EDOC-202, EDOC-304 for a
   *     partition that isn't stored, EDOC-301 for one that can't be read, EDOC-302 for a root partition with no root
   */
  async #openPartitioned(uri: string, store: Store, descriptorBytes: Uint8Array, options: EDocumentOptions): Promise<EDocument> {
    const descriptor = readDescriptor(descriptorBytes);
    if (descriptor === null) {
      throw new EDocumentException(EDocumentError.UNREADABLE, {
        uri: displayName(uri),
        detail: "its descriptor doesn't name its content type, partitions and root partition",
      });
    }
    if (globalRegistry.getEPackage(descriptor.contentType) === null) {
      throw new EDocumentException(EDocumentError.UNKNOWN_CONTENT_TYPE, {
        uri: displayName(uri),
        nsUri: descriptor.contentType,
      });
    }
    const older = olderThanRequired(descriptor.contentType);
    if (older !== null && !options.readOnly) {
      throw new EDocumentException(EDocumentError.UPGRADE_NEEDED, { uri: displayName(uri), from: older.from, to: older.to });
    }
    const budget = options.evictionBudget ?? 0;
    if (!Number.isInteger(budget) || budget < 0) {
      throw new RangeError(`evictionBudget must be a whole number of at least 0, not ${budget}`);
    }
    // The partition folder: Tessera's base, holding partitions/ and, from Tessera 2.5, journal/.
    const base = URI.createURI(descriptor.partitions).resolve(URI.createURI(uri));
    const rootUri = partitionURI(base, descriptor.rootPartition).toString();
    const missing = (id: string) =>
      new EDocumentException(EDocumentError.MISSING_PARTITION, { partition: id, uri: displayName(uri) });
    const unreadable = (detail: string, cause?: unknown) =>
      new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail }, { cause });
    const set = newResourceSet(store);
    // A save Tessera committed but didn't finish applying is read from its journal, as Tessera reads it. Finding the
    // journal needs a store that lists a folder (Sapwood ADR 0064); one that can't is read as stored, as Tessera does.
    const journal = lister(store.handler, URI.createURI(`${base.toString().replace(/\/+$/, "")}/journal/`));
    installAttachmentConversion();
    let resource: Resource;
    let tessera: TesseraStore;
    try {
      tessera = await TesseraStore.open(set, base, descriptor.rootPartition, journal === null ? {} : {
        journalFiles: async () =>
          (await journal(URI.createURI(`${base.toString().replace(/\/+$/, "")}/journal/`)))
            .map((file) => decodeURIComponent(file.lastSegment ?? "")),
      });
      resource = tessera.root.eResource()!;
      if (budget === 0) {
        await set.resolveAll();
      }
    } catch (e) {
      if (!(await existsIn(set, rootUri))) {
        throw missing(descriptor.rootPartition);
      }
      const root = set.resources.find((each) => each.uri.toString() === rootUri);
      const detail = root?.errors.map((each) => each.message).join("; ") || reason(e);
      throw unreadable(detail, e);
    }
    await checkPartitions(set, uri);
    if (resource.contents.size === 0) {
      throw new EDocumentException(EDocumentError.MISSING_ROOT, { uri: displayName(uri) });
    }
    const document = new XmiDocument(this, uri, store, resource, true, descriptorBytes, undefined, true);
    if (budget > 0) {
      document.partitions = new XmiPartitions(document, tessera, budget);
    }
    return document;
  }

  /** The store for `uri`. @throws EDocumentException EDOC-104 for a scheme it doesn't serve, EDOC-402 to write to http */
  #store(uri: string, write: boolean): Store {
    const store = this.#stores.get(scheme(uri));
    if (store === undefined) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    if (write && !store.writable) {
      throw new EDocumentException(EDocumentError.READ_ONLY, { uri: displayName(uri) });
    }
    return store;
  }

  /** @internal The store for a URI an open document moves to or copies onto. */
  storeFor(uri: string): Store {
    return this.#store(uri, true);
  }

  /** @internal Asks before replacing a stored document (EDOC-103), and fails if the answer is no. */
  async mayReplace(store: Store, uri: string, options: EDocumentOptions): Promise<void> {
    await this.#mayReplace(store, uri, options);
  }

  async #mayReplace(store: Store, uri: string, options: EDocumentOptions): Promise<void> {
    if (!(await store.handler.exists(URI.createURI(uri)))) {
      return;
    }
    const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: displayName(uri) });
    if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
      throw exists;
    }
  }
}

const SAVE_FAILED = EDocumentError.SAVE_FAILED;
const ATTACHMENT_NOT_SAVED = EDocumentError.ATTACHMENT_NOT_SAVED;

/** An open XMI document (SPI-02). */
class XmiDocument implements EDocument {
  readonly engine: XmiDocumentEngine;
  readonly editingDomain: EditingDomain;
  readonly isReadOnly: boolean;
  /** Whether the document is Tessera-partitioned (FS-03): then it is read-only, and has no Save As... or Save On... yet. */
  readonly isPartitioned: boolean;
  /** A partitioned document's partitions, when it was opened with an `evictionBudget` (05-browser.md, Eviction). */
  partitions?: EDocumentPartitions;
  /** @internal The document's attachment content (FS-04, XMI storage). */
  readonly storedAttachments: XmiAttachments;
  #uri: string;
  #store: Store;
  #resource: Resource;
  #open = true;
  #dirty = false;
  /** The digest of the bytes last read or written, to find a document changed in storage (WEB-06). */
  #digest: string | null = null;
  #pendingDigest: Promise<string> | null = null;
  readonly #listeners: EDocumentListener[] = [];

  constructor(
    engine: XmiDocumentEngine,
    uri: string,
    store: Store,
    resource: Resource,
    readOnly: boolean,
    stored?: Uint8Array,
    contentSource?: EDocumentAttachments,
    partitioned = false,
  ) {
    this.engine = engine;
    this.isPartitioned = partitioned;
    this.#uri = uri;
    this.#store = store;
    this.#resource = resource;
    this.isReadOnly = readOnly;
    this.storedAttachments = new XmiAttachments(this, contentSource);
    this.editingDomain = new EditingDomain(resource.resourceSet!);
    this.editingDomain.commandStack.addCommandStackListener(() => this.#dirtyMayHaveChanged());
    if (stored !== undefined) {
      this.#pendingDigest = digest(stored);
    }
  }

  get uri(): string {
    return this.#uri;
  }

  /** XMI doesn't share, so it reports no element states (SH-08). */
  objectState(_object: EObject): EDocumentObjectState | null {
    return null;
  }

  get attachments(): EDocumentAttachments {
    return this.storedAttachments;
  }

  /** @internal Where the document is stored now. */
  get store(): Store {
    return this.#store;
  }

  get displayName(): string {
    return displayName(this.#uri);
  }

  get rootResource(): Resource {
    return this.#resource;
  }

  get root(): EObject {
    return this.#resource.contents.get(0);
  }

  get commandStack(): CommandStack {
    return this.editingDomain.commandStack;
  }

  get isOpen(): boolean {
    return this.#open;
  }

  get isSaveNeeded(): boolean {
    return this.#open && this.commandStack.isSaveNeeded;
  }

  /** Save: writes the document if it has unsaved changes (EDOC-402, EDOC-403, EDOC-401). */
  async save(_options: EDocumentOptions = {}): Promise<void> {
    this.#mustBeOpen();
    if (this.isReadOnly) {
      throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.displayName });
    }
    if (!this.isSaveNeeded) {
      return;
    }
    await this.#unchangedInStorage();
    await this.storedAttachments.store(this.#store, this.#uri, ATTACHMENT_NOT_SAVED);
    await this.write(SAVE_FAILED);
    this.#saved();
  }

  /** Save As...: writes the document to `uri` on this engine and makes that its URI. Asks before replacing (EDOC-103). */
  async saveAs(uri: string, options: EDocumentOptions = {}): Promise<void> {
    this.#mustBeOpen();
    this.#mayCopy("Save As...");
    if (!this.engine.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    const store = this.engine.storeFor(uri);
    if (uri !== this.#uri) {
      await this.engine.mayReplace(store, uri, options);
    }
    await this.storedAttachments.store(store, uri, SAVE_FAILED);
    const bytes = this.#bytes();
    await writeTo(store, uri, bytes, SAVE_FAILED);
    if (uri !== this.#uri) {
      this.storedAttachments.movedFrom(this.#store, this.#uri);
    }
    this.#uri = uri;
    this.#store = store;
    this.#resource.uri = uri;
    this.#digest = await digest(bytes);
    this.#pendingDigest = null;
    this.#saved();
  }

  /**
   * Save On...: writes a copy to `uri`, on any engine `engines` can find for it, and opens the copy as its own
   * document. This document stays open, unchanged. On this engine only, unless an engine is passed in.
   */
  async saveOn(uri: string, options: EDocumentOptions = {}, target: EDocumentEngine = this.engine): Promise<EDocument> {
    this.#mustBeOpen();
    this.#mayCopy("Save On...");
    if (!target.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    if (target === this.engine) {
      const store = this.engine.storeFor(uri);
      await this.engine.mayReplace(store, uri, options);
      await this.storedAttachments.store(store, uri, ATTACHMENT_NOT_SAVED);
      await writeTo(store, uri, this.#bytes(), SAVE_FAILED);
      return this.engine.open(uri, {});
    }
    const copy = this.#copyOfRoot(uri);
    return target.create(uri, copy, { ...options, contentSource: this.storedAttachments });
  }

  /** Close (02-engines.md, Closing with unsaved changes). With unsaved changes, `unsavedChanges` is required. */
  async close(unsavedChanges?: UnsavedChanges, options: EDocumentOptions = {}): Promise<void> {
    if (!this.#open) {
      return;
    }
    if (this.isSaveNeeded) {
      if (unsavedChanges === undefined) {
        throw new Error(`${this.displayName} has unsaved changes: close it with "save" or "discard"`);
      }
      if (unsavedChanges === "save") {
        await this.save(options); // fails, leaving the document open, if saving fails
      }
    }
    this.#open = false;
    this.commandStack.flush();
    for (const resource of [...(this.#resource.resourceSet?.resources ?? [this.#resource])]) {
      resource.unload(); // every partition of a partitioned document
    }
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

  /** @internal Writes the document where it is stored, and keeps the digest of what was written. */
  async write(error: EDocumentErrorInfo): Promise<void> {
    const bytes = this.#bytes();
    await writeTo(this.#store, this.#uri, bytes, error);
    this.#digest = await digest(bytes);
    this.#pendingDigest = null;
  }

  #bytes(): Uint8Array {
    return xmiFormat.write(this.#resource);
  }

  /** A copy of the root in a resource of its own at `uri`, for another engine to store. */
  #copyOfRoot(uri: string): EObject {
    const set = new ResourceSet();
    const resource = set.createResource(uri);
    loadXmi(resource, this.#bytes());
    const copy = resource.contents.get(0);
    resource.contents.remove(copy);
    return copy;
  }

  /** Fails with EDOC-403 if what is stored isn't what this document last read or wrote (WEB-06). */
  async #unchangedInStorage(): Promise<void> {
    const known = this.#digest ?? (await this.#pendingDigest);
    if (known === null || known === undefined) {
      return;
    }
    let now: string | null;
    try {
      now = (await this.#store.handler.exists(URI.createURI(this.#uri)))
        ? await digest((await this.#store.handler.read(URI.createURI(this.#uri))).contents)
        : null;
    } catch {
      return; // can't tell; the write reports what goes wrong
    }
    if (now !== known) {
      throw new EDocumentException(EDocumentError.CHANGED_ELSEWHERE, { uri: this.displayName });
    }
  }

  /** Partitioned documents can't be copied in the browser yet: writing one out needs Tessera's layout (FS-03). */
  #mayCopy(action: string): void {
    if (this.isPartitioned) {
      throw new Error(`${action} isn't offered for partitioned documents in the browser yet: ${this.displayName} is partitioned`);
    }
  }

  #saved(): void {
    this.commandStack.saveIsDone();
    this.#resource.isModified = false;
    for (const listener of [...this.#listeners]) {
      listener.saved?.(this);
    }
    this.#dirtyMayHaveChanged();
  }

  #dirtyMayHaveChanged(): void {
    const dirty = this.isSaveNeeded;
    if (dirty !== this.#dirty) {
      this.#dirty = dirty;
      for (const listener of [...this.#listeners]) {
        listener.dirtyChanged?.(this);
      }
    }
  }

  #mustBeOpen(): void {
    if (!this.#open) {
      throw new Error(`${this.displayName} is closed`);
    }
  }
}

/**
 * An XMI document's attachment content (02-engines.md, XMI storage): one file per digest in the folder beside the
 * document, `<document>.attachments/`, and content created since it was last stored, held in memory.
 */
class XmiAttachments implements EDocumentAttachments {
  readonly #document: XmiDocument;
  readonly #source: EDocumentAttachments | undefined;
  /** Content created since it was last stored, by digest. */
  readonly #pending = new Map<string, Uint8Array>();
  /** Where the document was stored before Save As..., read for content the new folder didn't get. */
  readonly #earlier: { store: Store; uri: string }[] = [];

  constructor(document: XmiDocument, source?: EDocumentAttachments) {
    this.#document = document;
    this.#source = source;
  }

  async create(
    content: Blob | Uint8Array | ArrayBuffer,
    mediaType?: string | null,
    name?: string | null,
  ): Promise<EDocumentAttachment> {
    if (this.#document.isReadOnly) {
      throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.#document.displayName });
    }
    const bytes = await bytesOf(content);
    const value = await EDocumentAttachment.of(bytes, mediaType, name);
    this.#pending.set(value.digest, bytes);
    return value;
  }

  async read(value: EDocumentAttachment): Promise<Blob> {
    const bytes = await this.#find(value);
    if (bytes === null) {
      throw new EDocumentException(EDocumentError.MISSING_ATTACHMENT, {
        name: value.displayName,
        uri: this.#document.displayName,
      });
    }
    return new Blob([bytes as unknown as ArrayBuffer], { type: value.mediaType });
  }

  async contains(value: EDocumentAttachment): Promise<boolean> {
    return (await this.#find(value)) !== null;
  }

  /**
   * Whether `removeUnused()` is offered: for a writable, unpartitioned document whose store can list its attachment
   * folder (05-browser.md, XMI engine, Attachments).
   */
  canRemoveUnused(): boolean {
    const document = this.#document;
    return document.isOpen && !document.isReadOnly && !document.isPartitioned &&
      lister(document.store.handler, URI.createURI(folderURI(document.uri))) !== null;
  }

  /**
   * Removing unused content (FS-04; 02-engines.md, Attachments, Removing unused content): deletes the files of the
   * document's attachment folder that no value of the saved document uses, empties the command stack, and resolves to
   * how many files it deleted and their total size. Files it can't delete are left, and it then fails with EDOC-406.
   *
   * @throws Error if the engine doesn't offer it here, or the document is closed, read-only or has unsaved changes
   * @throws EDocumentException EDOC-406 for files it couldn't delete, EDOC-301 if the saved document can't be read
   */
  async removeUnused(): Promise<EDocumentAttachmentsRemoved> {
    const document = this.#document;
    const name = document.displayName;
    if (!document.isOpen) {
      throw new Error(`${name} is closed`);
    }
    if (document.isReadOnly || document.isPartitioned) {
      throw new Error(`${name} is read-only: unused attachment content can't be removed`);
    }
    if (document.isSaveNeeded) {
      throw new Error(`${name} has unsaved changes: save it before removing unused attachment content`);
    }
    const folder = URI.createURI(folderURI(document.uri));
    const list = lister(document.store.handler, folder);
    if (list === null) {
      throw new Error(`Removing unused attachment content isn't offered for ${name}: its storage can't list a folder`);
    }
    const used = await this.#usedDigests();
    let count = 0;
    let bytes = 0;
    let notRemoved = 0;
    for (const file of await list(folder)) {
      const digest = URI.decode(file.lastSegment ?? "");
      if (used.has(digest)) {
        continue;
      }
      try {
        const size = (await document.store.handler.read(file)).contents.byteLength;
        await document.store.handler.delete(file);
        count++;
        bytes += size;
      } catch {
        notRemoved++;
      }
    }
    for (const digest of [...this.#pending.keys()]) {
      if (!used.has(digest)) {
        this.#pending.delete(digest);
      }
    }
    // Undo could otherwise bring back a value whose content is gone.
    document.commandStack.flush();
    if (notRemoved > 0) {
      throw new EDocumentException(EDocumentError.CONTENT_NOT_REMOVED, { count: notRemoved, uri: name });
    }
    return { count, bytes };
  }

  /**
   * The digests the saved document uses: every `sha256:` digest in its stored text, as the desktop finds them, so a
   * string that looks like a reference keeps its content, and every value of the model.
   */
  async #usedDigests(): Promise<Set<string>> {
    const document = this.#document;
    let stored: Uint8Array;
    try {
      stored = (await document.store.handler.read(URI.createURI(document.uri))).contents;
    } catch (e) {
      throw new EDocumentException(EDocumentError.UNREADABLE, { uri: document.displayName, detail: reason(e) }, { cause: e });
    }
    const used = new Set<string>();
    for (const found of new TextDecoder().decode(stored).matchAll(/sha256:([0-9a-f]{64})/g)) {
      used.add(found[1]);
    }
    for (const value of attachmentValues(document.rootResource.contents.toArray())) {
      used.add(value.digest);
    }
    return used;
  }

  /**
   * Writes to the folder beside `uri` the content of every value the document uses that the folder doesn't have yet
   * (Save, Save As..., Save On..., New), or of the values under `roots`. Deletes nothing. With `keepUnknown`, a value
   * whose content the document doesn't have is left as it is rather than failing.
   *
   * @throws EDocumentException EDOC-404 for content the document was never given, and `writeError` if a write fails
   */
  async store(
    store: Store,
    uri: string,
    writeError: EDocumentErrorInfo,
    roots: Iterable<EObject> = this.#document.rootResource.contents.toArray(),
    keepUnknown = false,
  ): Promise<void> {
    // A file picked on its own has no folder: its values are kept, and only content it holds can't be stored.
    const noFolder = store.handler instanceof PickedFileURIHandler && !store.handler.isInFolder(URI.createURI(uri));
    const done = new Set<string>();
    for (const value of attachmentValues(roots)) {
      if (done.has(value.digest)) {
        continue;
      }
      done.add(value.digest);
      const at = contentURI(uri, value.digest);
      if (noFolder) {
        if (this.#holds(value)) {
          throw new EDocumentException(ATTACHMENT_NOT_SAVED, { name: value.displayName, uri: displayName(uri) });
        }
        continue;
      }
      if (await exists(store, at)) {
        continue;
      }
      const bytes = await this.#find(value);
      if (bytes === null && keepUnknown) {
        continue;
      }
      if (bytes === null) {
        throw new EDocumentException(ATTACHMENT_NOT_SAVED, { name: value.displayName, uri: displayName(uri) });
      }
      try {
        await store.handler.write(URI.createURI(at), bytes, value.mediaType);
      } catch (e) {
        const values = writeError === ATTACHMENT_NOT_SAVED
          ? { name: value.displayName, uri: displayName(uri) }
          : { uri: displayName(uri), detail: reason(e) };
        throw new EDocumentException(writeError, values, { cause: e });
      }
      if (store === this.#document.store && uri === this.#document.uri) {
        this.#pending.delete(value.digest);
      }
    }
  }

  /** Save As... moved the document from `uri`: its folder there stays readable. */
  movedFrom(store: Store, uri: string): void {
    this.#earlier.unshift({ store, uri });
  }

  /** Whether the value's content is held in memory: created since it was stored, or read in the `data:` form. */
  #holds(value: EDocumentAttachment): boolean {
    return this.#pending.has(value.digest) || inlineContent(value) !== undefined;
  }

  /** The value's content, from wherever the document has it, or null; content whose size isn't the value's is gone. */
  async #find(value: EDocumentAttachment): Promise<Uint8Array | null> {
    const fits = (bytes: Uint8Array | null | undefined) =>
      bytes !== null && bytes !== undefined && bytes.byteLength === value.size ? bytes : null;
    const held = fits(this.#pending.get(value.digest)) ?? fits(inlineContent(value));
    if (held !== null) {
      return held;
    }
    for (const folder of [{ store: this.#document.store, uri: this.#document.uri }, ...this.#earlier]) {
      try {
        const at = URI.createURI(contentURI(folder.uri, value.digest));
        if (await folder.store.handler.exists(at)) {
          const found = fits((await folder.store.handler.read(at)).contents);
          if (found !== null) {
            return found;
          }
        }
      } catch {
        // not there
      }
    }
    if (this.#source !== undefined && (await this.#source.contains(value))) {
      return fits(new Uint8Array(await (await this.#source.read(value)).arrayBuffer()));
    }
    return null;
  }
}

/** The URI of the file holding `digest` in the attachment folder beside the document at `uri`. */
function contentURI(uri: string, digest: string): string {
  return `${folderURI(uri)}${digest}`;
}

/** The attachment folder beside the document at `uri`, ending in `/`. */
function folderURI(uri: string): string {
  return `${uri}.attachments/`;
}

/** What lists a folder (Sapwood's `URIHandler.list`, ADR 0064), on handlers whose storage offers it. */
type Lister = (folder: URI) => Promise<URI[]>;

/** How `handler` lists `folder`, or null if it can't: a handler from before `list`, http, or a file picked alone. */
function lister(handler: URIHandler, folder: URI): Lister | null {
  if (handler instanceof PickedFileURIHandler) {
    return handler.canList(folder) ? (at) => handler.list(at) : null;
  }
  const list = (handler as { list?: Lister }).list;
  return typeof list === "function" ? (at) => list.call(handler, at) : null;
}

async function exists(store: Store, uri: string): Promise<boolean> {
  try {
    return await store.handler.exists(URI.createURI(uri));
  } catch {
    return false;
  }
}

/** What a Tessera descriptor names (FS-03): the content type, the partition folder and the root partition. */
interface Descriptor {
  readonly contentType: string;
  readonly partitions: string;
  readonly rootPartition: string;
}

/** The descriptor's attributes, from its root element, or null if one is missing. */
function readDescriptor(bytes: Uint8Array): Descriptor | null {
  const start = /<[A-Za-z_][\w.-]*:PartitionedDocument\b([^>]*)>/.exec(new TextDecoder().decode(bytes));
  if (start === null) {
    return null;
  }
  const attribute = (name: string): string | null => {
    const found = new RegExp(`\\s${name}="([^"]*)"`).exec(start[1]);
    return found === null ? null : unescapeXml(found[1]);
  };
  const contentType = attribute("contentType");
  const partitions = attribute("partitions");
  const rootPartition = attribute("rootPartition");
  return contentType && partitions && rootPartition ? { contentType, partitions, rootPartition } : null;
}

function unescapeXml(text: string): string {
  return text.replace(/&(lt|gt|quot|apos|amp|#\d+|#x[0-9a-fA-F]+);/g, (whole, name: string) => {
    switch (name) {
      case "lt": return "<";
      case "gt": return ">";
      case "quot": return '"';
      case "apos": return "'";
      case "amp": return "&";
      default: return String.fromCodePoint(name.startsWith("#x") ? parseInt(name.slice(2), 16) : parseInt(name.slice(1), 10));
    }
  });
}

/** A partition's ID: its file name without `.xmi`. */
/** The partition ID a partition file names, undoing Tessera's file naming (`~x` for `X`, `~~` for `~`). */
function partitionId(uri: string): string {
  const name = decodeURIComponent(uri.slice(uri.lastIndexOf("/") + 1).replace(/\.xmi$/, ""));
  return name.replace(/~(~|[a-z])/g, (_, char: string) => (char === "~" ? "~" : char.toUpperCase()));
}

/** A resource for `uri` in a set of its own, whose storage is `store`. */
function newResource(uri: string, store: Store): Resource {
  return newResourceSet(store).createResource(uri);
}

/** A resource set whose storage is `store`, reading XMI. */
function newResourceSet(store: Store): ResourceSet {
  const set = new ResourceSet();
  set.uriConverter.handlers.unshift(store.handler);
  set.resourceFormats.register("*", xmiFormat);
  return set;
}

/**
 * Fails for the first partition in `set` that couldn't be read.
 * @throws EDocumentException EDOC-304 for one that isn't stored, EDOC-301 for one that can't be read as XMI
 */
async function checkPartitions(set: ResourceSet, uri: string): Promise<void> {
  for (const partition of set.resources) {
    if (partition.errors.length === 0) {
      continue;
    }
    const id = partitionId(partition.uri.toString());
    if (!(await existsIn(set, partition.uri.toString()))) {
      throw new EDocumentException(EDocumentError.MISSING_PARTITION, { partition: id, uri: displayName(uri) });
    }
    throw new EDocumentException(EDocumentError.UNREADABLE, {
      uri: displayName(uri),
      detail: `partition ${id}: ${partition.errors.map((each) => each.message).join("; ")}`,
    });
  }
}

/**
 * Eviction for a partitioned document (05-browser.md, Eviction): loads partitions as `get` and `getAt` reach them, then
 * unloads the least recently used ones past the budget. The root's stays, and so does any partition with edits, which
 * each partition's modification tracking shows: Save isn't offered for partitioned documents, so an edit would be lost.
 */
class XmiPartitions implements EDocumentPartitions {
  readonly budget: number;
  readonly #document: XmiDocument;
  readonly #store: TesseraStore;
  readonly #root: Resource;
  readonly #lastUsed = new Map<Resource, number>();
  #clock = 0;

  constructor(document: XmiDocument, store: TesseraStore, budget: number) {
    this.budget = budget;
    this.#document = document;
    this.#store = store;
    this.#root = store.root.eResource()!;
    this.#use(this.#root);
  }

  get loaded(): readonly string[] {
    return this.#store.loadedPartitions.map((partition) => partition.uri.toString());
  }

  async get(object: EObject, feature: EStructuralFeature | string): Promise<unknown> {
    this.#use(object.eResource());
    const value = await this.#reach(() => this.#store.get(object, feature));
    const reached = value !== null && typeof value === "object" && "toArray" in value
      ? (value as { toArray(): unknown[] }).toArray()
      : [value];
    const keep = new Set<Resource>();
    for (const each of reached) {
      if (isEObject(each)) {
        keep.add(this.#use(each.eResource()) ?? this.#root);
      }
    }
    this.#evict(keep);
    return value;
  }

  async getAt(object: EObject, feature: EStructuralFeature | string, index: number): Promise<EObject> {
    this.#use(object.eResource());
    const element = await this.#reach(() => this.#store.getAt(object, feature, index));
    this.#evict(new Set([this.#use(element.eResource()) ?? this.#root]));
    return element;
  }

  /** Runs a load, then fails as Open would for a partition it couldn't read. */
  async #reach<T>(load: () => Promise<T>): Promise<T> {
    if (!this.#document.isOpen) {
      throw new Error("The document is closed");
    }
    let result: T;
    try {
      result = await load();
    } catch (e) {
      await checkPartitions(this.#store.root.eResource()!.resourceSet!, this.#document.uri);
      throw e;
    }
    await checkPartitions(this.#store.root.eResource()!.resourceSet!, this.#document.uri);
    for (const partition of this.#store.loadedPartitions) {
      partition.isTrackingModification = true;
    }
    return result;
  }

  /** Marks a partition as just used, and tracks its edits. @returns the partition, if it is one */
  #use(partition: Resource | null | undefined): Resource | undefined {
    if (partition === null || partition === undefined || !this.#store.isPartition(partition.uri)) {
      return undefined;
    }
    partition.isTrackingModification = true;
    this.#lastUsed.set(partition, ++this.#clock);
    return partition;
  }

  /**
   * Unloads the least recently used unedited partitions until no more than the budget are loaded, where it can: never
   * the root's, one with edits, or one in `keep`, which holds what the call just returned.
   */
  #evict(keep: ReadonlySet<Resource>): void {
    const loaded = this.#store.loadedPartitions;
    let over = loaded.length - this.budget;
    const candidates = loaded
      .filter((partition) => partition !== this.#root && !partition.isModified && !keep.has(partition))
      .sort((a, b) => (this.#lastUsed.get(a) ?? 0) - (this.#lastUsed.get(b) ?? 0));
    for (const partition of candidates) {
      if (over <= 0) {
        break;
      }
      this.#store.unload(partition);
      this.#lastUsed.delete(partition);
      over--;
    }
  }
}

function isEObject(value: unknown): value is EObject {
  return value !== null && typeof value === "object" && typeof (value as EObject).eResource === "function";
}

/** Whether `uri` exists as `set` reads it: through a Tessera journal's view where one is installed. */
async function existsIn(set: ResourceSet, uri: string): Promise<boolean> {
  try {
    const at = URI.createURI(uri);
    const handler = set.uriConverter.getURIHandler(at);
    return handler !== null && await handler.exists(at);
  } catch {
    return false;
  }
}

/** Reads what is stored at `uri`. @throws EDocumentException EDOC-101 if nothing is, EDOC-301 if it can't be read */
async function read(store: Store, uri: string): Promise<StoredContents> {
  const at = URI.createURI(uri);
  let exists: boolean;
  try {
    exists = await store.handler.exists(at);
  } catch (e) {
    throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail: reason(e) }, { cause: e });
  }
  if (!exists) {
    throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
  }
  try {
    return await store.handler.read(at);
  } catch (e) {
    throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail: reason(e) }, { cause: e });
  }
}

async function writeTo(store: Store, uri: string, bytes: Uint8Array, error: EDocumentErrorInfo): Promise<void> {
  if (!store.writable) {
    throw new EDocumentException(EDocumentError.READ_ONLY, { uri: displayName(uri) });
  }
  try {
    await store.handler.write(URI.createURI(uri), bytes, "application/xmi");
  } catch (e) {
    throw new EDocumentException(error, { uri: displayName(uri), detail: reason(e) }, { cause: e });
  }
}

/** The version the registered package requires, when the document's is older (SPI-05), as EDOC-202's values. */
function olderThanRequired(nsURI: string): { from: string; to: string } | null {
  const required = globalRegistry.requiredVersion(nsURI);
  const found = versionOf(nsURI);
  const wanted = required === null ? null : versionOf(required);
  if (found === null || wanted === null || compareVersions(found.version, wanted.version) >= 0) {
    return null;
  }
  const text = (v: { major: number; minor: number; patch: number }) => `${v.major}.${v.minor}.${v.patch}`;
  return { from: text(found.version), to: text(wanted.version) };
}

async function digest(bytes: Uint8Array): Promise<string> {
  const hash = await crypto.subtle.digest("SHA-256", bytes as unknown as ArrayBuffer);
  return Array.from(new Uint8Array(hash), (b) => b.toString(16).padStart(2, "0")).join("");
}

function reason(e: unknown): string {
  return e instanceof Error ? e.message : String(e);
}

/**
 * Serves `picked:` URIs (WEB-04): files the user picked, by the handle the browser's file picker gave the app. Each
 * handle is registered once and named `picked:/<n>/<file name>`.
 */
class PickedFileURIHandler implements URIHandler {
  readonly #handles = new Map<string, FileSystemFileHandle>();
  /** Picked folders, by their URI, each served as an OPFS-like tree of its own. */
  readonly #folders = new Map<string, { handle: FileSystemDirectoryHandle; handler: OPFSURIHandler }>();
  #next = 1;

  registerFolder(handle: FileSystemDirectoryHandle): string {
    for (const [uri, known] of this.#folders) {
      if (known.handle === handle) {
        return uri;
      }
    }
    const uri = `picked:/${this.#next++}/`;
    this.#folders.set(uri, { handle, handler: new OPFSURIHandler({ scheme: "picked", root: async () => handle }) });
    return uri;
  }

  /** Whether `folder` is in a picked folder whose handler can list it. */
  canList(folder: URI): boolean {
    const inFolder = this.#inFolder(folder);
    return inFolder !== null && typeof (inFolder.handler as { list?: Lister }).list === "function";
  }

  /** The files directly in `folder`, a folder in a picked folder, as `picked:` URIs. */
  async list(folder: URI): Promise<URI[]> {
    const inFolder = this.#inFolder(folder);
    const list = (inFolder?.handler as { list?: Lister } | undefined)?.list;
    if (inFolder === null || list === undefined) {
      throw new Error(`${folder.toString()} can't be listed`);
    }
    const prefix = folder.toString().slice(0, folder.toString().length - inFolder.uri.toString().length + "picked:/".length);
    return (await list.call(inFolder.handler, inFolder.uri)).map((each) =>
      URI.createURI(prefix + each.toString().slice("picked:/".length)));
  }

  /** Whether `uri` is in a picked folder, rather than a file picked on its own. */
  isInFolder(uri: URI): boolean {
    return this.#inFolder(uri) !== null;
  }

  /** The picked folder `uri` is in, and `uri` as a path within it, or null. */
  #inFolder(uri: URI): { handler: OPFSURIHandler; uri: URI } | null {
    const text = uri.toString();
    for (const [prefix, folder] of this.#folders) {
      if (text.startsWith(prefix) && text.length > prefix.length) {
        return { handler: folder.handler, uri: URI.createURI(`picked:/${text.slice(prefix.length)}`) };
      }
    }
    return null;
  }

  register(handle: FileSystemFileHandle): string {
    for (const [uri, known] of this.#handles) {
      if (known === handle) {
        return uri;
      }
    }
    const uri = `picked:/${this.#next++}/${encodeURIComponent(handle.name)}`;
    this.#handles.set(uri, handle);
    return uri;
  }

  canHandle(uri: URI): boolean {
    return uri.scheme === "picked";
  }

  async read(uri: URI): Promise<StoredContents> {
    const folder = this.#inFolder(uri);
    if (folder !== null) {
      return folder.handler.read(folder.uri);
    }
    const file = await this.#handle(uri).getFile();
    return { contents: new Uint8Array(await file.arrayBuffer()), contentType: null };
  }

  async write(uri: URI, contents: Uint8Array): Promise<void> {
    const folder = this.#inFolder(uri);
    if (folder !== null) {
      return folder.handler.write(folder.uri, contents);
    }
    const writable = await this.#handle(uri).createWritable();
    await writable.write(contents as unknown as ArrayBuffer);
    await writable.close();
  }

  async exists(uri: URI): Promise<boolean> {
    const folder = this.#inFolder(uri);
    if (folder !== null) {
      return folder.handler.exists(folder.uri);
    }
    const handle = this.#handles.get(uri.toString());
    if (handle === undefined) {
      return false;
    }
    try {
      return (await handle.getFile()).size > 0;
    } catch {
      return false;
    }
  }

  async delete(uri: URI): Promise<void> {
    const folder = this.#inFolder(uri);
    if (folder !== null) {
      return folder.handler.delete(folder.uri);
    }
    throw new Error("a picked file can't be deleted");
  }

  #handle(uri: URI): FileSystemFileHandle {
    const handle = this.#handles.get(uri.toString());
    if (handle === undefined) {
      throw new Error(`no file or folder was picked for ${uri.toString()}`);
    }
    return handle;
  }
}
