// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Removing unused attachment content from browser XMI documents (FS-04; 05-browser.md, XMI engine, Attachments;
// 02-engines.md, Attachments, Removing unused content). Sapwood's handlers list a folder from 0.4.0
// (URIHandler.list, Sapwood ADR 0064); ListingMemory lists as they do, and can refuse deletes. Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import { MemoryURIHandler, URI } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { COVER_DIGEST, library, LOG_DIGEST, partitioned, registerLibrary, text } from "./fixtures.ts";

before(registerLibrary);

const UNUSED = "0".repeat(63) + "1";
const FOLDER = "Library.library.attachments";
const bytes = (value: string) => new TextEncoder().encode(value);

/** An in-memory store that lists a folder as Sapwood's handlers do from ADR 0064, and can refuse some deletes. */
class ListingMemory extends MemoryURIHandler {
  readonly refuseDelete = new Set<string>();

  async list(folder: URI | string): Promise<URI[]> {
    const text = folder.toString();
    const prefix = text.endsWith("/") ? text : `${text}/`;
    const found: string[] = [];
    for (const uri of this.#uris) {
      if (uri.length > prefix.length && uri.startsWith(prefix) && !uri.slice(prefix.length).includes("/") && (await this.exists(uri))) {
        found.push(uri);
      }
    }
    return [...new Set(found)].sort().map((each) => URI.createURI(each));
  }

  readonly #uris: string[] = [];

  override async write(uri: URI | string, contents: Uint8Array, contentType: string | null = null): Promise<void> {
    this.#uris.push(uri.toString());
    return super.write(uri, contents, contentType);
  }

  override async delete(uri: URI | string): Promise<void> {
    if (this.refuseDelete.has(uri.toString())) {
      throw new Error(`${uri} is locked`);
    }
    return super.delete(uri);
  }
}

async function setUp(files: Record<string, Uint8Array> = withUnused()) {
  const memory = new ListingMemory("mem");
  for (const [path, contents] of Object.entries(files)) {
    await memory.write(`mem:/${path}`, contents);
  }
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ memory }));
  return { memory, engines };
}

/** Library.library with its content, plus content no value uses and a stray file. */
function withUnused(): Record<string, Uint8Array> {
  return { ...library(), [`${FOLDER}/${UNUSED}`]: bytes("old"), [`${FOLDER}/leftover.tmp`]: bytes("half") };
}

async function has(memory: MemoryURIHandler, path: string): Promise<boolean> {
  return memory.exists(`mem:/${path}`);
}

function rename(document: EDocument, name: string): void {
  const root = document.root;
  document.commandStack.execute(new SetCommand(document.editingDomain, root, root.eClass().getEStructuralFeature("name")!, name));
}

test("FS-04 removeUnused deletes the folder's files no value uses, keeps the used ones, and says how much it removed", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  assert.equal(document.attachments!.canRemoveUnused(), true);
  const removed = await document.attachments!.removeUnused();
  assert.deepEqual(removed, { count: 2, bytes: 7 });
  assert.equal(await has(memory, `${FOLDER}/${UNUSED}`), false);
  assert.equal(await has(memory, `${FOLDER}/leftover.tmp`), false, "a file that isn't a digest goes too");
  assert.equal(await has(memory, `${FOLDER}/${COVER_DIGEST}`), true);
  assert.equal(await has(memory, `${FOLDER}/${LOG_DIGEST}`), true);
  assert.deepEqual(await document.attachments!.removeUnused(), { count: 0, bytes: 0 }, "nothing left to remove");
});

test("FS-04 removeUnused empties the command stack, so Undo can't bring back a value whose content is gone", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Renamed");
  await document.save();
  assert.equal(document.commandStack.canUndo(), true);
  await document.attachments!.removeUnused();
  assert.equal(document.commandStack.canUndo(), false);
  assert.equal(document.isSaveNeeded, false);
});

test("FS-04 a digest that only appears in some other text of the saved document keeps its content", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, `see sha256:${UNUSED}`);
  await document.save();
  await document.attachments!.removeUnused();
  assert.equal(await has(memory, `${FOLDER}/${UNUSED}`), true);
});

test("FS-04 content created but never used is dropped, and never stored", async () => {
  const { memory, engines } = await setUp(library());
  const document = await engines.open("mem:/Library.library");
  const value = await document.attachments!.create(bytes("never used"), "text/plain", "draft.txt");
  assert.equal(await document.attachments!.contains(value), true);
  await document.attachments!.removeUnused();
  assert.equal(await document.attachments!.contains(value), false);
  assert.equal(await has(memory, `${FOLDER}/${value.digest}`), false);
});

test("EDOC-406 files that can't be deleted are left and counted; the rest are deleted", async () => {
  const { memory, engines } = await setUp();
  memory.refuseDelete.add(`mem:/${FOLDER}/${UNUSED}`);
  const document = await engines.open("mem:/Library.library");
  rename(document, "Renamed");
  await document.save();
  await assert.rejects(document.attachments!.removeUnused(), (e: unknown) => {
    assert.ok(e instanceof EDocumentException);
    assert.equal(e.code, "EDOC-406");
    assert.equal(e.values.count, 1);
    assert.equal(e.message, "1 unused attachment of Library could not be removed.");
    return true;
  });
  assert.equal(await has(memory, `${FOLDER}/${UNUSED}`), true);
  assert.equal(await has(memory, `${FOLDER}/leftover.tmp`), false);
  assert.equal(document.commandStack.canUndo(), false, "the command stack is emptied all the same");
});

test("FS-04 removeUnused refuses a document with unsaved changes, a read-only one, and a closed one", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Renamed");
  await assert.rejects(document.attachments!.removeUnused(), /has unsaved changes: save it before/);
  assert.equal(await has(memory, `${FOLDER}/${UNUSED}`), true);

  await document.close("discard");
  assert.equal(document.attachments!.canRemoveUnused(), false);
  await assert.rejects(document.attachments!.removeUnused(), /is closed/);

  const readOnly = await engines.open("mem:/Library.library", { readOnly: true });
  assert.equal(readOnly.attachments!.canRemoveUnused(), false);
  await assert.rejects(readOnly.attachments!.removeUnused(), /is read-only/);
  assert.equal(await has(memory, `${FOLDER}/${UNUSED}`), true);
});

test("FS-03 FS-04 a partitioned document doesn't offer it: it is read-only in the browser", async () => {
  const { engines } = await setUp(partitioned());
  const document = await engines.open("mem:/Partitioned.library");
  assert.equal(document.attachments!.canRemoveUnused(), false);
  await assert.rejects(document.attachments!.removeUnused(), /is read-only/);
});

test("FS-04 a store that can't list a folder doesn't offer it", async () => {
  const memory = new MemoryURIHandler("mem");
  for (const [path, contents] of Object.entries(withUnused())) {
    await memory.write(`mem:/${path}`, contents);
  }
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ memory: Object.assign(memory, { list: undefined }) }));
  const document = await engines.open("mem:/Library.library");
  assert.equal(document.attachments!.canRemoveUnused(), false);
  await assert.rejects(document.attachments!.removeUnused(), /its storage can't list a folder/);
  assert.equal(text((await memory.read(`mem:/${FOLDER}/${UNUSED}`)).contents), "old");
});
