// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Attachments of a browser Vellum document (SH-05; 05-browser.md, Vellum engine, Attachments): content is a Vellum
// blob named by its SHA-256 digest, and each digest the model uses is named by a File node beside the model, as the
// desktop engine keeps them (02-engines.md, Vellum engine, Attachments).
import type { EObject } from "@emf-sapwood/core";
import {
  attachmentValues,
  bytesOf,
  EDocumentAttachment,
  type EDocumentAttachments,
  type EDocumentAttachmentsRemoved,
  EDocumentError,
  EDocumentException,
  inlineContent,
} from "@humanfactor/bindery-web";
import { isFileNode } from "@emf-vellum/sapwood";

/** A server's blob store, as `@emf-vellum/client`'s `transportBlobs` gives it (`BlobTransport`). */
export interface VellumBlobs {
  /** Uploads content and returns the server's SHA-256 of it. */
  putBlob(bytes: Uint8Array): Promise<string>;
  /** The content of a blob, or null when the server has none. */
  getBlob(hash: string): Promise<Uint8Array | null>;
}

/** Content kept on the device by digest, as `@emf-vellum/client`'s `IndexedDbBlobCache` keeps it (`BlobCache`). */
export interface VellumContentStore {
  get(hash: string): Promise<Uint8Array | null>;
  put(hash: string, bytes: Uint8Array): Promise<void>;
  has(hash: string): Promise<boolean>;
  delete(hash: string): Promise<void>;
  hashes(): Promise<string[]>;
}

/**
 * Where a project's content waits on the device: `pending` holds content the server hasn't received, `cache` content
 * it has. Durable stores (IndexedDB) keep content saved offline across reloads, as the workspace keeps the edits.
 */
export interface VellumContent {
  readonly pending: VellumContentStore;
  readonly cache: VellumContentStore;
}

/** Content in memory: what the engine uses when the app gives it no stores. It survives nothing. */
export class MemoryContentStore implements VellumContentStore {
  readonly #entries = new Map<string, Uint8Array>();

  async get(hash: string): Promise<Uint8Array | null> {
    return this.#entries.get(hash) ?? null;
  }

  async put(hash: string, bytes: Uint8Array): Promise<void> {
    this.#entries.set(hash, new Uint8Array(bytes));
  }

  async has(hash: string): Promise<boolean> {
    return this.#entries.has(hash);
  }

  async delete(hash: string): Promise<void> {
    this.#entries.delete(hash);
  }

  async hashes(): Promise<string[]> {
    return [...this.#entries.keys()];
  }
}

/** What a VellumAttachments needs of its document. */
export interface AttachmentsHost {
  readonly displayName: string;
  readonly isReadOnly: boolean;
  /** The model's roots, unsaved edits included. */
  roots(): EObject[];
  /** Removing unused content, for an open document; absent where the engine doesn't offer it. */
  removeUnused?(): Promise<EDocumentAttachmentsRemoved>;
}

/**
 * A document's attachments. Content created here, read in the `data:` form or held by a New source is kept in
 * `pending` until Commit uploads it; content fetched from the server is kept in `cache`.
 */
export class VellumAttachments implements EDocumentAttachments {
  readonly #host: AttachmentsHost;
  readonly #blobs: VellumBlobs;
  readonly #content: VellumContent;
  readonly #source: EDocumentAttachments | undefined;

  constructor(host: AttachmentsHost, blobs: VellumBlobs, content: VellumContent, source?: EDocumentAttachments) {
    this.#host = host;
    this.#blobs = blobs;
    this.#content = content;
    this.#source = source;
  }

  async create(
    content: Blob | Uint8Array | ArrayBuffer,
    mediaType?: string | null,
    name?: string | null,
  ): Promise<EDocumentAttachment> {
    if (this.#host.isReadOnly) {
      throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.#host.displayName });
    }
    const bytes = await bytesOf(content);
    const value = await EDocumentAttachment.of(bytes, mediaType, name);
    if ((await this.#local(value)) === null) {
      await this.#content.pending.put(value.digest, bytes);
    }
    return value;
  }

  async read(value: EDocumentAttachment): Promise<Blob> {
    let bytes: Uint8Array | null;
    try {
      bytes = await this.#find(value);
    } catch (e) {
      throw this.#missing(value, e);
    }
    if (bytes === null) {
      throw this.#missing(value);
    }
    return new Blob([bytes as unknown as ArrayBuffer], { type: value.mediaType });
  }

  async contains(value: EDocumentAttachment): Promise<boolean> {
    try {
      return (await this.#find(value)) !== null;
    } catch {
      return false;
    }
  }

  canRemoveUnused(): boolean {
    return this.#host.removeUnused !== undefined;
  }

  async removeUnused(): Promise<EDocumentAttachmentsRemoved> {
    if (this.#host.removeUnused === undefined) {
      throw new Error(`Removing unused attachment content isn't offered for ${this.#host.displayName}`);
    }
    return this.#host.removeUnused();
  }

  /**
   * Removing unused content: the operation that deletes the File nodes of `project` naming a digest no value of the
   * model uses, and how many digests that removes and their total size. A digest the model uses keeps its nodes.
   */
  unusedNodes(project: unknown): { ops: unknown[]; removed: EDocumentAttachmentsRemoved; used: Set<string> } {
    const used = new Set(attachmentValues(this.#host.roots()).map((value) => value.digest));
    const nodes: WireElement[] = [];
    const sizes = new Map<string, number>();
    for (const element of (project as { elements?: WireElement[] } | null)?.elements ?? []) {
      const hash = element.attributes?.blobHash?.v;
      if (isFileNode(element.id) && typeof hash === "string" && !used.has(hash)) {
        nodes.push(element);
        if (!sizes.has(hash)) {
          sizes.set(hash, Number(element.attributes?.size?.v ?? 0) || 0);
        }
      }
    }
    let bytes = 0;
    for (const size of sizes.values()) {
      bytes += size;
    }
    const ops = nodes.length === 0 ? [] : [{ op: "createDelete", isDelete: true, elements: nodes }];
    return { ops, removed: { count: sizes.size, bytes }, used };
  }

  /** Removing unused content: drops the content on this device no digest in `used` names, sent or not. */
  async dropUnused(used: ReadonlySet<string>): Promise<void> {
    for (const store of [this.#content.pending, this.#content.cache]) {
      for (const digest of await store.hashes()) {
        if (!used.has(digest)) {
          await store.delete(digest);
        }
      }
    }
  }

  /**
   * Save: the File-node operations that name each digest the model uses that `named` doesn't, after making sure its
   * content waits in `pending`: content created here, the value's own `data:` content, or the New source's. Changes
   * nothing until every value has its content.
   *
   * @throws EDocumentException EDOC-404 for content the document doesn't have; no node is added for any value
   */
  async nameNew(named: ReadonlySet<string>): Promise<unknown[]> {
    const values = this.#unnamed(named);
    const held: [EDocumentAttachment, Uint8Array | null][] = [];
    for (const value of values) {
      if ((await this.#local(value)) !== null) {
        held.push([value, null]); // already waiting on the device
        continue;
      }
      const bytes = await this.#offDevice(value);
      if (bytes === null) {
        throw this.#notSaved(value);
      }
      held.push([value, bytes]);
    }
    const ops: unknown[] = [];
    for (const [value, bytes] of held) {
      if (bytes !== null) {
        await this.#content.pending.put(value.digest, bytes);
      }
      ops.push(createFileOp(value));
    }
    return ops;
  }

  /**
   * New and Save As...: the File nodes for every digest the model under `roots` uses, for the project's first version,
   * after uploading the content the server may not have: from the device, the value itself, or the New source.
   * Content none of those has must already be on the server. With `keepUnknown`, a value whose content is nowhere is
   * left without a node rather than failing (New without a source, as the XMI engine does).
   *
   * @throws EDocumentException EDOC-404 for content the document doesn't have, or the server refuses as too large
   */
  async shareContent(roots: Iterable<EObject>, keepUnknown: boolean, displayName: string): Promise<unknown[]> {
    const elements: unknown[] = [];
    const seen = new Set<string>();
    for (const value of attachmentValues(roots)) {
      if (seen.has(value.digest)) {
        continue;
      }
      seen.add(value.digest);
      const bytes = (await this.#local(value)) ?? (await this.#offDevice(value));
      if (bytes !== null) {
        await this.#upload(value, bytes, displayName);
        await this.#content.cache.put(value.digest, bytes);
      } else if ((await this.#onServer(value)) === null) {
        if (keepUnknown) {
          continue;
        }
        throw this.#notSaved(value, displayName);
      }
      elements.push(fileElement(value));
    }
    return elements;
  }

  /**
   * New of a project only the local workspace has: keeps the content of each value in `roots` waiting on the device
   * and returns the File nodes that name it, without the server. With `keepUnknown`, a value whose content isn't at
   * hand keeps its text and gets no node; otherwise it fails with EDOC-404.
   */
  async keepLocally(roots: Iterable<EObject>, keepUnknown: boolean, displayName: string): Promise<unknown[]> {
    const elements: unknown[] = [];
    const seen = new Set<string>();
    for (const value of attachmentValues(roots)) {
      if (seen.has(value.digest)) {
        continue;
      }
      seen.add(value.digest);
      const bytes = (await this.#local(value)) ?? (await this.#offDevice(value));
      if (bytes === null) {
        if (keepUnknown) {
          continue;
        }
        throw this.#notSaved(value, displayName);
      }
      await this.#content.pending.put(value.digest, bytes);
      elements.push(fileElement(value));
    }
    return elements;
  }

  /**
   * Commit and Sync, before committing: uploads the waiting content that `named` names.
   *
   * @throws EDocumentException EDOC-404 if the server refuses content as larger than it accepts
   */
  async upload(named: ReadonlySet<string>): Promise<void> {
    for (const digest of await this.#content.pending.hashes()) {
      if (!named.has(digest)) {
        continue;
      }
      const bytes = await this.#content.pending.get(digest);
      if (bytes !== null) {
        const value = this.#valueFor(digest);
        await this.#upload(value ?? digest, bytes, this.#host.displayName);
      }
    }
  }

  /** Commit and Sync, once committed: the server has the content `named` names, so it moves to the cache. */
  async sent(named: ReadonlySet<string>): Promise<void> {
    for (const digest of await this.#content.pending.hashes()) {
      if (!named.has(digest)) {
        continue;
      }
      const bytes = await this.#content.pending.get(digest);
      if (bytes !== null) {
        await this.#content.cache.put(digest, bytes);
      }
      await this.#content.pending.delete(digest);
    }
  }

  async #upload(value: EDocumentAttachment | string, bytes: Uint8Array, displayName: string): Promise<void> {
    const digest = typeof value === "string" ? value : value.digest;
    let stored: string;
    try {
      stored = await this.#blobs.putBlob(bytes);
    } catch (e) {
      if ((e as { name?: unknown })?.name === "PayloadTooLargeError") {
        throw this.#notSaved(value, displayName, e);
      }
      throw e;
    }
    if (stored !== digest) {
      throw new Error(`the server stored the content of ${digest} as ${stored}`);
    }
  }

  /** The distinct values the model uses whose digest `named` doesn't name. */
  #unnamed(named: ReadonlySet<string>): EDocumentAttachment[] {
    const seen = new Set(named);
    const values: EDocumentAttachment[] = [];
    for (const value of attachmentValues(this.#host.roots())) {
      if (!seen.has(value.digest)) {
        seen.add(value.digest);
        values.push(value);
      }
    }
    return values;
  }

  #valueFor(digest: string): EDocumentAttachment | undefined {
    return attachmentValues(this.#host.roots()).find((value) => value.digest === digest);
  }

  /** The value's content from this device's stores, if its size is the value's, or null. */
  async #local(value: EDocumentAttachment): Promise<Uint8Array | null> {
    for (const store of [this.#content.pending, this.#content.cache]) {
      const bytes = fits(await store.get(value.digest), value);
      if (bytes !== null) {
        return bytes;
      }
    }
    return null;
  }

  /** The value's content from the value itself (`data:` form) or the New source, or null. */
  async #offDevice(value: EDocumentAttachment): Promise<Uint8Array | null> {
    const inline = fits(inlineContent(value), value);
    if (inline !== null) {
      return inline;
    }
    if (this.#source !== undefined && (await this.#source.contains(value))) {
      return fits(await bytesOf(await this.#source.read(value)), value);
    }
    return null;
  }

  /** The value's content from the server, kept in the cache, or null. */
  async #onServer(value: EDocumentAttachment): Promise<Uint8Array | null> {
    const bytes = fits(await this.#blobs.getBlob(value.digest), value);
    if (bytes !== null) {
      await this.#content.cache.put(value.digest, bytes);
    }
    return bytes;
  }

  /** The value's content from wherever the document has it, the server last, or null. */
  async #find(value: EDocumentAttachment): Promise<Uint8Array | null> {
    return (await this.#local(value)) ?? (await this.#offDevice(value)) ?? (await this.#onServer(value));
  }

  #missing(value: EDocumentAttachment, cause?: unknown): EDocumentException {
    return new EDocumentException(
      EDocumentError.MISSING_ATTACHMENT,
      { name: value.displayName, uri: this.#host.displayName },
      cause === undefined ? undefined : { cause },
    );
  }

  #notSaved(value: EDocumentAttachment | string, displayName = this.#host.displayName, cause?: unknown): EDocumentException {
    const name = typeof value === "string" ? value.slice(0, 12) : value.displayName;
    return new EDocumentException(
      EDocumentError.ATTACHMENT_NOT_SAVED,
      { name, uri: displayName },
      cause === undefined ? undefined : { cause },
    );
  }
}

/** The digests a project's File nodes name, from the project in Vellum's wire form. */
export function namedDigests(project: unknown): Set<string> {
  const named = new Set<string>();
  for (const element of (project as { elements?: WireElement[] } | null)?.elements ?? []) {
    const hash = element.attributes?.blobHash?.v;
    if (isFileNode(element.id) && typeof hash === "string") {
      named.add(hash);
    }
  }
  return named;
}

interface WireElement {
  id: string;
  attributes?: Record<string, { k: string; v: unknown } | undefined>;
}

/**
 * The File node naming a value's content, as the desktop adds it (`files.addFile("", digest, digest, ...)`): named
 * by the digest, in no folder, its ID `file:` and a fresh UUID. A long travels as its decimal string.
 */
function fileElement(value: EDocumentAttachment): unknown {
  return {
    id: `file:${crypto.randomUUID()}`,
    type: "File",
    attributes: {
      name: { k: "s", v: value.digest },
      blobHash: { k: "s", v: value.digest },
      size: { k: "l", v: String(value.size) },
      contentType: { k: "s", v: value.mediaType },
    },
    references: {},
    maps: {},
    featureMaps: {},
    multiAttributes: {},
  };
}

/** The operation that adds a value's File node, as `@emf-vellum/client`'s `createFileOps` makes it with no folder. */
function createFileOp(value: EDocumentAttachment): unknown {
  return { op: "createDelete", isDelete: false, elements: [fileElement(value)] };
}

function fits(bytes: Uint8Array | null | undefined, value: EDocumentAttachment): Uint8Array | null {
  return bytes !== null && bytes !== undefined && bytes.byteLength === value.size ? bytes : null;
}
