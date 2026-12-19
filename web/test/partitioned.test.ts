// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Tessera-partitioned documents in the browser's XMI engine (FS-03; 05-browser.md, XMI engine, Partitioned
// documents): opened read-only, against the files the desktop's XMI engine wrote. Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import { URI } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { COVER, list, memoryWith, partitioned, PLAIN_PARTITION, registerLibrary, ROOT_PARTITION, text } from "./fixtures.ts";

before(registerLibrary);

const PARTITIONS = "Library.library.partitions/partitions";

async function setUp(files: Record<string, Uint8Array> = partitioned()) {
  const memory = await memoryWith(files);
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ memory }));
  return { memory, engines };
}

function without(files: Record<string, Uint8Array>, path: string): Record<string, Uint8Array> {
  const rest = { ...files };
  assert.ok(path in rest, path);
  delete rest[path];
  return rest;
}

function rename(document: EDocument, name: string): void {
  const root = document.root;
  document.commandStack.execute(new SetCommand(document.editingDomain, root, root.eClass().getEStructuralFeature("name")!, name));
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

test("FS-03 a partitioned document opens read-only, with every partition it reaches", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Partitioned.library");
  assert.equal(document.displayName, "Partitioned");
  assert.equal(document.isReadOnly, true);
  assert.equal(document.root.eClass().name, "Library");
  assert.equal(document.root.eGet("name"), "Interop");
  const books = list(document.root.eGet("books"));
  assert.deepEqual(books.map((book) => book.eIsProxy()), [false, false]);
  assert.deepEqual(books.map((book) => book.eGet("title")), ["Covered", "Plain"]);
  assert.equal(document.root.eGet("favorite").eGet("title"), "Plain", "a reference across partitions");
  assert.equal(document.root.eGet("favorite"), books[1], "the same object as the contained book");
});

test("FS-03 FS-04 attachment content of a partitioned document is read from its folder beside the descriptor", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Partitioned.library");
  const cover = list(document.root.eGet("books"))[0].eGet("cover");
  const content = await document.attachments!.read(cover);
  assert.equal(text(new Uint8Array(await content.arrayBuffer())), text(COVER));
});

test("EDOC-402 Save of a partitioned document fails: it is read-only, and stays open with its changes", async () => {
  const { memory, engines } = await setUp();
  const before = text((await memory.read(memoryUri(`${PARTITIONS}/${ROOT_PARTITION}.xmi`))).contents);
  const document = await engines.open("mem:/Partitioned.library");
  rename(document, "Renamed");
  assert.equal(document.isSaveNeeded, true);
  await rejects(document.save(), "EDOC-402");
  assert.equal(document.isOpen, true);
  assert.equal(text((await memory.read(memoryUri(`${PARTITIONS}/${ROOT_PARTITION}.xmi`))).contents), before);
  await document.close("discard");
  assert.equal(document.isOpen, false);
});

test("FS-03 Save As... and Save On... aren't offered for a partitioned document in the browser yet", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Partitioned.library");
  await assert.rejects(document.saveAs("mem:/Copy.library"), /Save As\.\.\. isn't offered for partitioned documents/);
  await assert.rejects(engines.saveOn(document, "mem:/Copy.library"), /Save On\.\.\. isn't offered for partitioned documents/);
  assert.equal(await memory.exists(memoryUri("Copy.library")), false);
  assert.equal(document.uri, "mem:/Partitioned.library");
});

test("EDOC-304 a partition that isn't stored is named, and the document doesn't open", async () => {
  const { engines } = await setUp(without(partitioned(), `${PARTITIONS}/${PLAIN_PARTITION}.xmi`));
  const e = await rejects(engines.open("mem:/Partitioned.library"), "EDOC-304");
  assert.equal(e.values.partition, PLAIN_PARTITION);
  assert.equal(e.values.uri, "Partitioned");
});

test("EDOC-304 a root partition that isn't stored is named", async () => {
  const { engines } = await setUp(without(partitioned(), `${PARTITIONS}/${ROOT_PARTITION}.xmi`));
  const e = await rejects(engines.open("mem:/Partitioned.library"), "EDOC-304");
  assert.equal(e.values.partition, ROOT_PARTITION);
});

test("EDOC-301 a partition that can't be read as XMI", async () => {
  const files = partitioned();
  files[`${PARTITIONS}/${PLAIN_PARTITION}.xmi`] = new TextEncoder().encode("not xml at all");
  const { engines } = await setUp(files);
  const e = await rejects(engines.open("mem:/Partitioned.library"), "EDOC-301");
  assert.match(e.message, new RegExp(PLAIN_PARTITION));
});

test("EDOC-201 a descriptor naming a content type that isn't registered", async () => {
  const files = partitioned();
  files["Partitioned.library"] = new TextEncoder().encode(
    text(files["Partitioned.library"]).replace('contentType="http://bindery.test/interop/library/1.0.0"',
      'contentType="http://example.com/other/1.0.0"'));
  const { engines } = await setUp(files);
  const e = await rejects(engines.open("mem:/Partitioned.library"), "EDOC-201");
  assert.equal(e.values.nsUri, "http://example.com/other/1.0.0");
});

test("EDOC-301 a descriptor that doesn't name its root partition", async () => {
  const files = partitioned();
  files["Partitioned.library"] = new TextEncoder().encode(
    text(files["Partitioned.library"]).replace(/ rootPartition="[^"]*"/, ""));
  const { engines } = await setUp(files);
  const e = await rejects(engines.open("mem:/Partitioned.library"), "EDOC-301");
  assert.match(e.message, /descriptor doesn't name/);
});

function memoryUri(path: string): URI {
  return URI.createURI(`mem:/${path}`);
}
