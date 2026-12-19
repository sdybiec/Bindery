// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Eviction for partitioned documents in the browser's XMI engine (FS-03; 05-browser.md, XMI engine, Eviction):
// with an `evictionBudget`, Open loads the root partition only, and `partitions` loads and unloads the rest.
// Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import type { EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { list, memoryWith, partitioned, PLAIN_PARTITION, registerLibrary, ROOT_PARTITION } from "./fixtures.ts";

before(registerLibrary);

const PARTITIONS = "Library.library.partitions/partitions";
const COVERED_PARTITION = "p-30d4dd22-d3d6-47c6-9911-398baafd6c8e";

async function open(budget: number, files: Record<string, Uint8Array> = partitioned()): Promise<EDocument> {
  const memory = await memoryWith(files);
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ memory }));
  return engines.open("mem:/Partitioned.library", { evictionBudget: budget });
}

/** The IDs of the loaded partitions, in load order after the root's. */
function loaded(document: EDocument): string[] {
  return document.partitions!.loaded.map((uri) => uri.slice(uri.lastIndexOf("/") + 1).replace(/\.xmi$/, ""));
}

function retitle(document: EDocument, book: EObject, title: string): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, book, book.eClass().getEStructuralFeature("title")!, title));
}

test("FS-03 with a budget, Open loads only the root partition, and the rest are proxies until reached", async () => {
  const document = await open(2);
  assert.equal(document.partitions!.budget, 2);
  assert.deepEqual(loaded(document), [ROOT_PARTITION]);
  assert.equal(document.root.eGet("name"), "Interop");
  assert.deepEqual(list(document.root.eGet("books")).map((book) => book.eIsProxy()), [true, true]);

  const covered = await document.partitions!.getAt(document.root, "books", 0);

  assert.equal(covered.eIsProxy(), false);
  assert.equal(covered.eGet("title"), "Covered");
  assert.deepEqual(loaded(document), [ROOT_PARTITION, COVERED_PARTITION]);
});

test("FS-03 past the budget, the least recently used partition is unloaded and loads again when reached", async () => {
  const document = await open(2);
  const covered = await document.partitions!.getAt(document.root, "books", 0);

  const plain = await document.partitions!.getAt(document.root, "books", 1);

  assert.equal(plain.eGet("title"), "Plain");
  assert.deepEqual(loaded(document), [ROOT_PARTITION, PLAIN_PARTITION]);
  assert.equal(covered.eIsProxy(), true, "the unloaded partition's objects are proxies again");
  const again = await document.partitions!.getAt(document.root, "books", 0);
  assert.equal(again.eGet("title"), "Covered");
  assert.deepEqual(loaded(document), [ROOT_PARTITION, COVERED_PARTITION]);
});

test("FS-03 a partition with edits stays loaded past the budget, so the edit isn't lost", async () => {
  const document = await open(2);
  const covered = await document.partitions!.getAt(document.root, "books", 0);
  retitle(document, covered, "Edited");

  await document.partitions!.getAt(document.root, "books", 1);

  assert.deepEqual(loaded(document).sort(), [ROOT_PARTITION, COVERED_PARTITION, PLAIN_PARTITION].sort());
  assert.equal(covered.eIsProxy(), false);
  assert.equal(covered.eGet("title"), "Edited");
});

test("FS-03 get loads every partition a value reaches, and keeps what it returned", async () => {
  const document = await open(1);

  const books = list(await document.partitions!.get(document.root, "books"));

  assert.deepEqual(books.map((book) => book.eGet("title")), ["Covered", "Plain"]);
  assert.deepEqual(books.map((book) => book.eIsProxy()), [false, false], "nothing just returned is unloaded");
});

test("FS-03 get also unloads what is past the budget once it no longer returns it", async () => {
  const document = await open(2);
  await document.partitions!.get(document.root, "books");
  assert.equal(loaded(document).length, 3, "both books were returned, so both stay");

  const name = await document.partitions!.get(document.root, "name");

  assert.equal(name, "Interop");
  assert.equal(loaded(document).length, 2, "the next get trims back to the budget");
  assert.equal(loaded(document)[0], ROOT_PARTITION);
});

test("EDOC-304 with a budget, a partition that isn't stored is named when it is reached", async () => {
  const files = partitioned();
  delete files[`${PARTITIONS}/${PLAIN_PARTITION}.xmi`];
  const document = await open(2, files);

  try {
    await document.partitions!.getAt(document.root, "books", 1);
    assert.fail("expected EDOC-304");
  } catch (e) {
    assert.ok(e instanceof EDocumentException, String(e));
    assert.equal(e.code, "EDOC-304");
    assert.equal(e.values.partition, PLAIN_PARTITION);
  }
  assert.equal(document.isOpen, true);
});

test("FS-03 without a budget, or with 0, the document is loaded whole and has no partitions", async () => {
  for (const budget of [0, undefined]) {
    const memory = await memoryWith(partitioned());
    const engines = new EDocumentEngines();
    engines.register(new XmiDocumentEngine({ memory }));
    const document = await engines.open("mem:/Partitioned.library", budget === undefined ? {} : { evictionBudget: budget });
    assert.equal(document.partitions, undefined);
    assert.deepEqual(list(document.root.eGet("books")).map((book) => book.eIsProxy()), [false, false]);
  }
});

test("FS-03 a budget that isn't a whole number of at least 0 is refused", async () => {
  for (const budget of [-1, 1.5]) {
    await assert.rejects(open(budget), RangeError);
  }
});
