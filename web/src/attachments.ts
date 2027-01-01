// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Attachments in the browser (02-engines.md, Attachments (FS-04); 05-browser.md, Attachments): the value, its two text
// forms, and the API a document gives for its content.
import { globalRegistry, type EObject } from "@emf-sapwood/core";

/** Bindery's types package, whose `Attachment` data type models declare attachments with (FS-04, Modeling). */
export const TYPES = "http://www.humanfactor.com/bindery/types/";

const REFERENCE_PREFIX = "sha256:";
const DATA_PREFIX = "data:";
const DIGEST = /^[0-9a-f]{64}$/;
const MEDIA_TYPE = /^[a-z0-9][a-z0-9!#$&^_.+-]*\/[a-z0-9][a-z0-9!#$&^_.+-]*$/;

/** The content a value read in the `data:` form carries, until an engine stores it. */
const inline = new WeakMap<EDocumentAttachment, Uint8Array>();

/**
 * An attachment value (FS-04, The value): the content's SHA-256 digest, its size in bytes, its media type and an
 * optional suggested file name. Immutable; two values with the same digest and size have the same content.
 */
export class EDocumentAttachment {
  static readonly DEFAULT_MEDIA_TYPE = "application/octet-stream";

  readonly digest: string;
  readonly size: number;
  readonly mediaType: string;
  readonly name: string | null;

  /** @throws Error if a part is not valid */
  constructor(digest: string, size: number, mediaType: string, name?: string | null) {
    const lower = digest.toLowerCase();
    if (!DIGEST.test(lower)) {
      throw new Error(`Not a SHA-256 digest: ${digest}`);
    }
    if (!Number.isSafeInteger(size) || size < 0) {
      throw new Error(`Not a size: ${size}`);
    }
    this.digest = lower;
    this.size = size;
    this.mediaType = checkMediaType(mediaType);
    this.name = name === undefined || name === null || name === "" ? null : name;
    Object.freeze(this);
  }

  /** The value for `content`, which it hashes. */
  static async of(content: Uint8Array, mediaType?: string | null, name?: string | null): Promise<EDocumentAttachment> {
    const type = checkMediaType(mediaTypeFor(mediaType, name));
    return new EDocumentAttachment(await sha256(content), content.byteLength, type, name);
  }

  /** Reads a value in either text form (FS-04, Text form). @throws Error if `text` is in neither */
  static parse(text: string): EDocumentAttachment {
    if (text.startsWith(DATA_PREFIX)) {
      return parseData(text);
    }
    if (!text.startsWith(REFERENCE_PREFIX)) {
      throw new Error(`Not an attachment: ${text}`);
    }
    const parts = text.slice(REFERENCE_PREFIX.length).split(";");
    let size: number | null = null;
    let type: string | null = null;
    let name: string | null = null;
    for (const part of parts.slice(1)) {
      const equals = part.indexOf("=");
      if (equals <= 0) {
        throw new Error(`Not an attachment: ${text}`);
      }
      const value = part.slice(equals + 1);
      switch (part.slice(0, equals)) {
        case "size":
          if (!/^\d+$/.test(value)) {
            throw new Error(`Not an attachment: ${text}`);
          }
          size = Number(value);
          break;
        case "type":
          type = value;
          break;
        case "name":
          name = decodeURIComponent(value);
          break;
        default:
        // Parameters a later version adds are ignored.
      }
    }
    if (size === null || type === null) {
      throw new Error(`Not an attachment: ${text}`);
    }
    return new EDocumentAttachment(parts[0], size, type, name);
  }

  /** The name to show the user: the suggested file name, or the start of the digest. */
  get displayName(): string {
    return this.name ?? REFERENCE_PREFIX + this.digest.slice(0, 12);
  }

  /** Whether all four parts are equal. */
  equals(other: unknown): boolean {
    return (
      other instanceof EDocumentAttachment &&
      other.digest === this.digest &&
      other.size === this.size &&
      other.mediaType === this.mediaType &&
      other.name === this.name
    );
  }

  /** The reference form, `sha256:<digest>;size=<bytes>;type=<media type>;name=<name>`. */
  toString(): string {
    const text = `${REFERENCE_PREFIX}${this.digest};size=${this.size};type=${this.mediaType}`;
    return this.name === null ? text : `${text};name=${percentEncode(this.name)}`;
  }

  /** The `data:` form, `data:<media type>;name=<name>;base64,<content>`, for `content`. */
  toDataUri(content: Uint8Array): string {
    const name = this.name === null ? "" : `;name=${percentEncode(this.name)}`;
    return `${DATA_PREFIX}${this.mediaType}${name};base64,${base64(content)}`;
  }
}

/** The content a value read in the `data:` form carries, or undefined. */
export function inlineContent(value: EDocumentAttachment): Uint8Array | undefined {
  return inline.get(value);
}

/** A document's attachment content (FS-04, API). */
export interface EDocumentAttachments {
  /**
   * Reads `content` to the end, computes its digest, holds the content for the next Save, and returns a new value.
   * With no media type, one is guessed from the name's extension, or `application/octet-stream` is used. Creating a
   * value doesn't change the model. @throws EDocumentException EDOC-402 on a read-only document
   */
  create(content: Blob | Uint8Array | ArrayBuffer, mediaType?: string | null, name?: string | null): Promise<EDocumentAttachment>;
  /** The value's content. @throws EDocumentException EDOC-305 if it is gone, or its size isn't the value's */
  read(value: EDocumentAttachment): Promise<Blob>;
  /** Whether the document has the value's content. */
  contains(value: EDocumentAttachment): Promise<boolean>;
  /** Whether the engine offers `removeUnused()` for this document (02-engines.md, Attachments, Removing unused content). */
  canRemoveUnused(): boolean;
  /**
   * Removes the content no value of the document uses any more, and empties the command stack, so Undo can't bring back
   * a value whose content is gone. Works only on an open, writable document with nothing unsaved.
   *
   * @returns how many contents were removed and their total size in bytes
   * @throws Error if the engine doesn't offer it (`canRemoveUnused()` false), or the document is closed, read-only or
   *     has unsaved changes
   */
  removeUnused(): Promise<EDocumentAttachmentsRemoved>;
}

/** What `EDocumentAttachments.removeUnused()` removed: how many contents, and their total size in bytes. */
export interface EDocumentAttachmentsRemoved {
  readonly count: number;
  readonly bytes: number;
}

/** Bytes of `content`, whatever it was given as. */
export async function bytesOf(content: Blob | Uint8Array | ArrayBuffer): Promise<Uint8Array> {
  if (content instanceof Uint8Array) {
    return content;
  }
  if (content instanceof ArrayBuffer) {
    return new Uint8Array(content);
  }
  return new Uint8Array(await content.arrayBuffer());
}

/** Whether `type` is Bindery's `Attachment` data type, in any version of the types package. */
export function isAttachmentType(type: unknown): boolean {
  const classifier = type as { name?: string; ePackage?: { nsURI?: string } } | null;
  return classifier?.name === "Attachment" && (classifier.ePackage?.nsURI ?? "").startsWith(TYPES);
}

/** Every attachment value in the objects under `roots`, in order, with repeats. */
export function attachmentValues(roots: Iterable<EObject>): EDocumentAttachment[] {
  const values: EDocumentAttachment[] = [];
  const visit = (object: EObject) => {
    for (const attribute of toArray(object.eClass().eAllAttributes)) {
      if (!isAttachmentType(attribute.eAttributeType ?? attribute.eType) || attribute.derived || attribute.transient) {
        continue;
      }
      const value = object.eGet(attribute);
      for (const each of attribute.many ? toArray(value) : [value]) {
        if (each instanceof EDocumentAttachment) {
          values.push(each);
        }
      }
    }
    for (const child of toArray(object.eContents())) {
      visit(child);
    }
  };
  for (const root of roots) {
    visit(root);
  }
  return values;
}

/**
 * Converts Bindery's Attachment values to and from their text forms (FS-04, Text form) in every registered version of
 * the types package: Sapwood has no conversion for a data type it doesn't know (00-overview.md, Sapwood).
 */
export function installAttachmentConversion(): void {
  for (const nsURI of globalRegistry.versions(`${TYPES}1.0.0`)) {
    const types = globalRegistry.getEPackage(nsURI);
    const attachment = types?.getEClassifier("Attachment");
    if (types && attachment) {
      (types.eGet("eFactoryInstance") as AttachmentFactory).setConversion(attachment, {
        createFromString: shared,
        convertToString: (value: unknown) => String(value),
      });
    }
  }
}

/** Values read from their text form, as long as something uses them. */
const known = new Map<string, WeakRef<EDocumentAttachment>>();
const unused = new FinalizationRegistry<string>((literal) => {
  if (known.get(literal)?.deref() === undefined) {
    known.delete(literal);
  }
});

/**
 * The value for a text form, the same object each time. JavaScript compares objects by identity, so code that checks
 * whether a feature has a value already, as EMFStore's client did before 2.16.1, would otherwise never find two attachments equal.
 */
function shared(literal: string): EDocumentAttachment {
  let value = known.get(literal)?.deref();
  if (value === undefined) {
    value = EDocumentAttachment.parse(literal);
    if (!literal.startsWith(DATA_PREFIX)) { // whose content is kept with the value
      known.set(literal, new WeakRef(value));
      unused.register(value, literal);
    }
  }
  return value;
}

interface AttachmentFactory {
  setConversion(
    type: unknown,
    conversion: { createFromString(literal: string): unknown; convertToString(value: unknown): string },
  ): void;
}

/** The SHA-256 digest of `bytes`, as 64 lowercase hex digits. */
export async function sha256(bytes: Uint8Array): Promise<string> {
  const hash = await crypto.subtle.digest("SHA-256", bytes as unknown as ArrayBuffer);
  return Array.from(new Uint8Array(hash), (b) => b.toString(16).padStart(2, "0")).join("");
}

function parseData(text: string): EDocumentAttachment {
  const comma = text.indexOf(",");
  if (comma < 0) {
    throw new Error(`Not a data: URI: ${text}`);
  }
  const header = text.slice(DATA_PREFIX.length, comma).split(";");
  if (header.length < 2 || header[header.length - 1] !== "base64") {
    throw new Error(`Not a base64 data: URI: ${text}`);
  }
  const type = header[0] === "" ? EDocumentAttachment.DEFAULT_MEDIA_TYPE : header[0];
  let name: string | null = null;
  for (const part of header.slice(1, -1)) {
    if (part.startsWith("name=")) {
      name = decodeURIComponent(part.slice("name=".length));
    }
  }
  const content = unbase64(text.slice(comma + 1));
  // The digest is computed synchronously here: a conversion can't wait.
  const value = new EDocumentAttachment(sha256Sync(content), content.byteLength, type, name);
  inline.set(value, content);
  return value;
}

function checkMediaType(mediaType: string): string {
  const lower = mediaType.toLowerCase();
  if (!MEDIA_TYPE.test(lower)) {
    throw new Error(`Not a media type without parameters: ${mediaType}`);
  }
  return lower;
}

/** The common types a name's extension says, as browsers and the desktop know them. */
const BY_EXTENSION: Readonly<Record<string, string>> = {
  png: "image/png",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  gif: "image/gif",
  svg: "image/svg+xml",
  webp: "image/webp",
  bmp: "image/bmp",
  pdf: "application/pdf",
  txt: "text/plain",
  html: "text/html",
  htm: "text/html",
  css: "text/css",
  csv: "text/csv",
  xml: "application/xml",
  json: "application/json",
  zip: "application/zip",
};

function mediaTypeFor(mediaType: string | null | undefined, name: string | null | undefined): string {
  if (mediaType) {
    return mediaType;
  }
  const dot = name?.lastIndexOf(".") ?? -1;
  const extension = dot >= 0 ? name!.slice(dot + 1).toLowerCase() : "";
  return BY_EXTENSION[extension] ?? EDocumentAttachment.DEFAULT_MEDIA_TYPE;
}

/** Percent-encodes every byte of the UTF-8 form outside RFC 3986's unreserved characters, as the desktop does. */
function percentEncode(text: string): string {
  let encoded = "";
  for (const byte of new TextEncoder().encode(text)) {
    const c = String.fromCharCode(byte);
    encoded += /[A-Za-z0-9\-._~]/.test(c) ? c : `%${byte.toString(16).toUpperCase().padStart(2, "0")}`;
  }
  return encoded;
}

function base64(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  }
  return btoa(binary);
}

function unbase64(text: string): Uint8Array {
  const binary = atob(text);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

function toArray(value: unknown): any[] {
  if (value === null || value === undefined) return [];
  const list = value as { toArray?: () => unknown[] };
  return typeof list.toArray === "function" ? list.toArray() : [...(value as Iterable<unknown>)];
}

// SHA-256 (FIPS 180-4), for `data:` values, which a conversion reads synchronously; the Web Crypto API is asynchronous.
const K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01,
  0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc,
  0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147,
  0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116, 0x1e376c08,
  0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
  0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

export function sha256Sync(bytes: Uint8Array): string {
  const h = new Uint32Array([
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
  ]);
  const length = bytes.length;
  const padded = new Uint8Array(Math.ceil((length + 9) / 64) * 64);
  padded.set(bytes);
  padded[length] = 0x80;
  const view = new DataView(padded.buffer);
  view.setUint32(padded.length - 8, Math.floor(length / 0x20000000));
  view.setUint32(padded.length - 4, (length << 3) >>> 0);
  const w = new Uint32Array(64);
  const rotr = (x: number, n: number) => (x >>> n) | (x << (32 - n));
  for (let offset = 0; offset < padded.length; offset += 64) {
    for (let i = 0; i < 16; i++) w[i] = view.getUint32(offset + i * 4);
    for (let i = 16; i < 64; i++) {
      const s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3);
      const s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
    }
    let [a, b, c, d, e, f, g, hh] = h;
    for (let i = 0; i < 64; i++) {
      const t1 = (hh + (rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i]) >>> 0;
      const t2 = ((rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)) + ((a & b) ^ (a & c) ^ (b & c))) >>> 0;
      hh = g;
      g = f;
      f = e;
      e = (d + t1) >>> 0;
      d = c;
      c = b;
      b = a;
      a = (t1 + t2) >>> 0;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh;
  }
  return Array.from(h, (x) => x.toString(16).padStart(8, "0")).join("");
}
