// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Attachment content in the browser's XMI engine (02-engines.md, Attachments (FS-04); 05-browser.md, Attachments).
// Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { before, test } from "node:test";
import { type EObject, URI } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import {
  type EDocument,
  EDocumentAttachment,
  EDocumentEngines,
  EDocumentException,
  sha256Sync,
  XmiDocumentEngine,
} from "../src/index.ts";
import { COVER, COVER_DIGEST, fixture, library, list, LOG_DIGEST, memoryWith, registerLibrary, stored, text } from "./fixtures.ts";

before(registerLibrary);

async function setUp(files: Record<string, Uint8Array> = library()) {
  const memory = await memoryWith(files);
  const engine = new XmiDocumentEngine({ memory });
  const engines = new EDocumentEngines();
  engines.register(engine);
  return { memory, engine, engines };
}

function covered(document: EDocument): EObject {
  return list(document.root.eGet("books"))[0];
}

function setCover(document: EDocument, value: EDocumentAttachment | null): void {
  const book = covered(document);
  document.commandStack.execute(
    new SetCommand(document.editingDomain, book, book.eClass().getEStructuralFeature("cover")!, value),
  );
}

async function rejects(action: Promise<unknown>, code: string): Promise<EDocumentException> {
  try {
    await action;
  } catch (e) {
    assert.ok(e instanceof EDocumentException, `expected ${code}, got ${e}`);
    assert.equal(e.code, code, e.message);
    return e;
  }
  assert.fail(`expected ${code}, but it succeeded`);
}

async function has(memory: { exists(uri: URI): Promise<boolean> }, path: string): Promise<boolean> {
  return memory.exists(URI.createURI(`mem:/${path}`));
}

const bytes = (value: string) => new TextEncoder().encode(value);

test("FS-04 values read and write both text forms as the desktop does", async () => {
  const value = EDocumentAttachment.parse(
    `sha256:${COVER_DIGEST.toUpperCase()};size=16;type=IMAGE/PNG;name=cover%20art.png;later=ignored`,
  );
  assert.equal(value.digest, COVER_DIGEST);
  assert.equal(value.size, 16);
  assert.equal(value.mediaType, "image/png");
  assert.equal(value.name, "cover art.png");
  assert.equal(String(value), `sha256:${COVER_DIGEST};size=16;type=image/png;name=cover%20art.png`);
  assert.ok(value.equals(EDocumentAttachment.parse(String(value))));
  assert.equal(new EDocumentAttachment(LOG_DIGEST, 5, "text/plain").displayName, "sha256:5775e775a009");
  const data = EDocumentAttachment.parse(value.toDataUri(COVER));
  assert.ok(data.equals(value), "a data: value equals its reference");
  for (const bad of ["md5:abc;size=1;type=a/b", `sha256:${COVER_DIGEST};type=a/b`, "data:text/plain,plain"]) {
    assert.throws(() => EDocumentAttachment.parse(bad), bad);
  }
  assert.equal((await EDocumentAttachment.of(bytes("x"), null, "Photo.JPG")).mediaType, "image/jpeg");
  assert.equal((await EDocumentAttachment.of(bytes("x"), null, "build.log")).mediaType, "application/octet-stream");
});

test("FS-04 the synchronous digest for data: values is SHA-256", () => {
  for (const length of [0, 1, 55, 56, 63, 64, 65, 119, 1000]) {
    const input = new Uint8Array(length).map((_, i) => (i * 31 + 7) & 0xff);
    assert.equal(sha256Sync(input), createHash("sha256").update(input).digest("hex"), `length ${length}`);
  }
});

test("FS-04 a document opens with its values, and reads their content from the folder beside it", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const cover = covered(document).eGet("cover");
  assert.ok(cover instanceof EDocumentAttachment);
  assert.equal(cover.name, "cover art.png");
  const content = await document.attachments!.read(cover);
  assert.equal(content.type, "image/png");
  assert.equal(text(new Uint8Array(await content.arrayBuffer())), "not really a PNG");
  assert.equal(await document.attachments!.contains(cover), true);
  // Sapwood's memory store lists a folder (from 0.4.0), so removing unused content is offered: remove-unused.test.ts.
  assert.equal(document.attachments!.canRemoveUnused(), true);
});

test("FS-04 equal references are the same object, as EMFStore's client compares values by identity", async () => {
  const first = await (await setUp()).engines.open("mem:/Library.library");
  const second = await (await setUp()).engines.open("mem:/Library.library");
  assert.notEqual(first.root, second.root);
  assert.equal(covered(first).eGet("cover"), covered(second).eGet("cover"));
});

test("FS-04 created content is held until Save, which stores it beside the document and writes a reference", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const value = await document.attachments!.create(bytes("a new cover"), null, "new.png");
  assert.equal(value.mediaType, "image/png");
  assert.equal(document.isSaveNeeded, false, "creating a value doesn't change the model");
  assert.equal(text(new Uint8Array(await (await document.attachments!.read(value)).arrayBuffer())), "a new cover");
  setCover(document, value);
  assert.equal(await has(memory, `Library.library.attachments/${value.digest}`), false);
  await document.save();
  assert.equal(await stored(memory, `Library.library.attachments/${value.digest}`), "a new cover");
  assert.match(await stored(memory, "Library.library"), new RegExp(`cover="sha256:${value.digest};size=11;type=image/png;name=new\\.png"`));

  const fresh = new EDocumentEngines();
  fresh.register(new XmiDocumentEngine({ memory }));
  const reopened = await fresh.open("mem:/Library.library");
  const read = covered(reopened).eGet("cover") as EDocumentAttachment;
  assert.ok(read.equals(value));
  assert.equal(text(new Uint8Array(await (await reopened.attachments!.read(read)).arrayBuffer())), "a new cover");
});

test("EDOC-305 content that is gone, or whose size isn't the value's, can't be read", async () => {
  const files = library();
  delete files[`Library.library.attachments/${COVER_DIGEST}`];
  files[`Library.library.attachments/${LOG_DIGEST}`] = bytes("a longer log");
  const { engines } = await setUp(files);
  const document = await engines.open("mem:/Library.library");
  const cover = covered(document).eGet("cover") as EDocumentAttachment;
  const log = list(covered(document).eGet("files"))[0] as EDocumentAttachment;
  const gone = await rejects(document.attachments!.read(cover), "EDOC-305");
  assert.equal(gone.message, "Attachment cover art.png of Library is missing.");
  await rejects(document.attachments!.read(log), "EDOC-305");
  assert.equal(await document.attachments!.contains(cover), false);
});

test("EDOC-404 Save stores no model that refers to content it doesn't have", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const before = await stored(memory, "Library.library");
  setCover(document, new EDocumentAttachment("ab".repeat(32), 3, "image/png", "elsewhere.png"));
  const failed = await rejects(document.save(), "EDOC-404");
  assert.equal(failed.message, "Attachment elsewhere.png could not be stored with Library.");
  assert.equal(await stored(memory, "Library.library"), before, "the model isn't written");
  assert.equal(document.isSaveNeeded, true);
});

test("EDOC-402 a read-only document refuses to create content", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library", { readOnly: true });
  await rejects(document.attachments!.create(bytes("x")), "EDOC-402");
});

test("FS-04 Save As... copies only the content still in use, and keeps reading the original's folder", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  setCover(document, await document.attachments!.create(bytes("replacement"), "image/png", "new.png"));
  await document.saveAs("mem:/Moved.library");
  assert.equal(await has(memory, `Moved.library.attachments/${LOG_DIGEST}`), true);
  assert.equal(await has(memory, `Moved.library.attachments/${COVER_DIGEST}`), false, "the old cover stays behind");
  assert.equal(await has(memory, `Library.library.attachments/${COVER_DIGEST}`), true, "the original is left as it was");
  // Undo brings the old cover back; its content is still read from the original's folder, and Save stores it.
  document.commandStack.undo();
  await document.save();
  assert.equal(await stored(memory, `Moved.library.attachments/${COVER_DIGEST}`), "not really a PNG");
});

test("SPI-09 Save On... gives the target engine the content of every value", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const elsewhere = await memoryWith({});
  const target = new XmiDocumentEngine({ memory: elsewhere });
  const copy = await document.saveOn("mem:/Copy.library", {}, target);
  assert.equal(await stored(elsewhere, `Copy.library.attachments/${COVER_DIGEST}`), "not really a PNG");
  assert.equal(await stored(elsewhere, `Copy.library.attachments/${LOG_DIGEST}`), "a log");
  const cover = covered(copy).eGet("cover") as EDocumentAttachment;
  assert.equal(text(new Uint8Array(await (await copy.attachments!.read(cover)).arrayBuffer())), "not really a PNG");
});

test("FS-04 a value read in the data: form is held like created content, and Save stores it as a reference", async () => {
  const value = new EDocumentAttachment(COVER_DIGEST, 16, "image/png", "cover art.png");
  const inline = text(fixture("Library.library"))
    .replace(/cover="[^"]*"/, `cover="${value.toDataUri(COVER)}"`)
    .replace(/<files>[^<]*<\/files>\s*/g, "");
  const { memory, engines } = await setUp({ "Inline.library": bytes(inline) });
  const document = await engines.open("mem:/Inline.library");
  const cover = covered(document).eGet("cover") as EDocumentAttachment;
  assert.ok(cover.equals(value));
  assert.equal(text(new Uint8Array(await (await document.attachments!.read(cover)).arrayBuffer())), "not really a PNG");
  const book = covered(document);
  document.commandStack.execute(
    new SetCommand(document.editingDomain, book, book.eClass().getEStructuralFeature("title")!, "Saved"),
  );
  await document.save();
  assert.equal(await stored(memory, `Inline.library.attachments/${COVER_DIGEST}`), "not really a PNG");
  assert.match(await stored(memory, "Inline.library"), new RegExp(`cover="sha256:${COVER_DIGEST};size=16;`));
});

test("WEB-04 a document in a picked folder keeps its content beside it; a file picked on its own can't", async () => {
  const engine = new XmiDocumentEngine();
  const engines = new EDocumentEngines();
  engines.register(engine);
  const folder = pickedFolder("Models");
  const base = engine.pickFolder(folder as unknown as FileSystemDirectoryHandle);
  assert.equal(base, "picked:/1/");
  assert.equal(engine.pickFolder(folder as unknown as FileSystemDirectoryHandle), base, "one URI per handle");
  const { engines: source } = await setUp();
  const original = await source.open("mem:/Library.library");
  const document = await engines.saveOn(original, `${base}Library.library`);
  assert.match(text(folder.file("Library.library")!), /name="Interop"/);
  assert.equal(text(folder.file("Library.library.attachments", COVER_DIGEST)!), "not really a PNG");
  setCover(document, await document.attachments!.create(bytes("picked cover"), "image/png", "p.png"));
  await document.save();
  assert.equal(await document.attachments!.contains(covered(document).eGet("cover")), true);

  const file = pickedFile("Alone.library", fixture("Library.library"));
  const alone = await engines.open(engine.pick(file as unknown as FileSystemFileHandle));
  setCover(alone, await alone.attachments!.create(bytes("no folder"), "image/png", "lost.png"));
  await rejects(alone.save(), "EDOC-404");
  alone.commandStack.undo();
  const book = covered(alone);
  alone.commandStack.execute(new SetCommand(alone.editingDomain, book, book.eClass().getEStructuralFeature("title")!, "Kept"));
  await alone.save();
  assert.match(text(file.bytes), /title="Kept" cover="sha256:9d2438/, "the values it was opened with are kept");
});

/** A stand-in for the FileSystemDirectoryHandle `showDirectoryPicker` returns: a tree of files in memory. */
function pickedFolder(name: string) {
  type Tree = Map<string, Tree | Uint8Array>;
  const notFound = () => Object.assign(new Error("not found"), { name: "NotFoundError" });
  const directory = (tree: Tree, dirName: string): any => ({
    kind: "directory",
    name: dirName,
    async getDirectoryHandle(child: string, options?: { create?: boolean }) {
      let entry = tree.get(child);
      if (entry === undefined && options?.create) {
        entry = new Map();
        tree.set(child, entry);
      }
      if (!(entry instanceof Map)) throw notFound();
      return directory(entry, child);
    },
    async getFileHandle(child: string, options?: { create?: boolean }) {
      let entry = tree.get(child);
      if (entry === undefined && options?.create) {
        entry = new Uint8Array();
        tree.set(child, entry);
      }
      if (!(entry instanceof Uint8Array)) throw notFound();
      return {
        kind: "file",
        name: child,
        async getFile() {
          return new File([tree.get(child) as BlobPart], child);
        },
        async createWritable() {
          return {
            async write(data: Uint8Array) {
              tree.set(child, new Uint8Array(data));
            },
            async close() {},
            async abort() {},
          };
        },
      };
    },
    async removeEntry(child: string) {
      if (!tree.delete(child)) throw notFound();
    },
  });
  const root: Tree = new Map();
  return Object.assign(directory(root, name), {
    file(...path: string[]): Uint8Array | undefined {
      let entry: Tree | Uint8Array | undefined = root;
      for (const each of path) entry = entry instanceof Map ? entry.get(each) : undefined;
      return entry instanceof Uint8Array ? entry : undefined;
    },
  });
}

/** A stand-in for the FileSystemFileHandle a browser's file picker returns. */
function pickedFile(name: string, contents: Uint8Array) {
  let current = contents;
  return {
    kind: "file",
    name,
    get bytes() {
      return current;
    },
    async getFile() {
      return new File([current as BlobPart], name);
    },
    async createWritable() {
      return {
        async write(data: ArrayBuffer | Uint8Array) {
          current = new Uint8Array(data as ArrayBuffer);
        },
        async close() {},
      };
    },
  };
}
