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
import { HttpURIHandler, OPFSURIHandler } from "@emf-sapwood/storage";
import { loadXmi, rootNsURI, xmiFormat } from "@emf-sapwood/xmi";
import {
  displayName,
  type EDocument,
  type EDocumentEngine,
  EDocumentException,
  type EDocumentListener,
  type EDocumentObjectState,
  type EDocumentOptions,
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
   * partition it reaches, and opens the document read-only (05-browser.md, XMI engine, Partitioned documents).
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
    const folder = URI.createURI(`${descriptor.partitions}/partitions/`).resolve(URI.createURI(uri)).toString();
    const rootUri = `${folder}${descriptor.rootPartition}.xmi`;
    const missing = (id: string) =>
      new EDocumentException(EDocumentError.MISSING_PARTITION, { partition: id, uri: displayName(uri) });
    const unreadable = (detail: string, cause?: unknown) =>
      new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail }, { cause });
    if (!(await exists(store, rootUri))) {
      throw missing(descriptor.rootPartition);
    }
    const resource = newResource(rootUri, store);
    installAttachmentConversion();
    try {
      loadXmi(resource, (await store.handler.read(URI.createURI(rootUri))).contents);
      await resource.resourceSet!.resolveAll();
    } catch (e) {
      const detail = resource.errors.map((each) => each.message).join("; ") || reason(e);
      throw unreadable(detail, e);
    }
    for (const partition of resource.resourceSet!.resources) {
      if (partition.errors.length === 0) {
        continue;
      }
      const id = partitionId(partition.uri.toString());
      if (!(await exists(store, partition.uri.toString()))) {
        throw missing(id);
      }
      throw unreadable(`partition ${id}: ${partition.errors.map((each) => each.message).join("; ")}`);
    }
    if (resource.contents.size === 0) {
      throw new EDocumentException(EDocumentError.MISSING_ROOT, { uri: displayName(uri) });
    }
    return new XmiDocument(this, uri, store, resource, true, descriptorBytes, undefined, true);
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

  canRemoveUnused(): boolean {
    return false;
  }

  /** Not offered: browser storage can't list a folder through Sapwood's storage handlers (05-browser.md). */
  async removeUnused(): Promise<EDocumentAttachmentsRemoved> {
    throw new Error("Removing unused attachment content isn't offered for XMI documents in the browser yet");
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
  return `${uri}.attachments/${digest}`;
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
function partitionId(uri: string): string {
  return uri.slice(uri.lastIndexOf("/") + 1).replace(/\.xmi$/, "");
}

/** A resource for `uri` in a set of its own, whose storage is `store`. */
function newResource(uri: string, store: Store): Resource {
  const set = new ResourceSet();
  set.uriConverter.handlers.unshift(store.handler);
  set.resourceFormats.register("*", xmiFormat);
  return set.createResource(uri);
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
