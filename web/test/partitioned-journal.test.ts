// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Tessera's save journal in the browser's XMI engine (FS-03; 05-browser.md, XMI engine, Partitioned documents): a save
// Tessera committed but didn't finish applying is read from its journal, as Tessera reads it, where the store can list
// the journal folder. Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import { MemoryURIHandler, URI } from "@emf-sapwood/core";
import { EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { partitioned, registerLibrary, ROOT_PARTITION, text } from "./fixtures.ts";

before(registerLibrary);

const BASE = "Library.library.partitions";
const ROOT_FILE = `partitions/${ROOT_PARTITION}.xmi`;

/** A memory handler that can't list a folder, as handlers from before Sapwood 0.4 (ADR 0064) and http can't. */
class UnlistedMemory extends MemoryURIHandler {
  readonly list = undefined;
}

/** The stored partitioned document, plus a save whose journal rewrites the root partition with the library renamed. */
function withJournal(save: string, committed: boolean): Record<string, Uint8Array> {
  const files = partitioned();
  const root = text(files[`${BASE}/${ROOT_FILE}`]);
  assert.ok(root.includes('name="Interop"'));
  const lines = [`W 0 u - ${ROOT_FILE}`];
  if (committed) {
    lines.push(`END ${lines.length}`);
  }
  files[`${BASE}/journal/${save}.journal`] = new TextEncoder().encode(`${lines.join("\n")}\n`);
  files[`${BASE}/journal/${save}.0.${ROOT_PARTITION}.xmi.staged`] =
    new TextEncoder().encode(root.replace('name="Interop"', 'name="Journaled"'));
  return files;
}

async function open(memory: MemoryURIHandler, files: Record<string, Uint8Array>) {
  for (const [path, bytes] of Object.entries(files)) {
    await memory.write(URI.createURI(`mem:/${path}`), bytes);
  }
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ memory }));
  return engines.open("mem:/Partitioned.library");
}

test("FS-03 a save Tessera committed but didn't finish applying is read from its journal", async () => {
  const document = await open(new MemoryURIHandler("mem"), withJournal("0001", true));
  assert.equal(document.root.eGet("name"), "Journaled");
  assert.equal(document.isReadOnly, true);
});

test("FS-03 a journal Tessera never committed is ignored, as Tessera discards it", async () => {
  const document = await open(new MemoryURIHandler("mem"), withJournal("0001", false));
  assert.equal(document.root.eGet("name"), "Interop");
});

test("FS-03 a store that can't list the journal folder is read as stored, as Tessera reads it", async () => {
  const document = await open(new UnlistedMemory("mem"), withJournal("0001", true));
  assert.equal(document.root.eGet("name"), "Interop");
});

test("FS-03 a committed journal that deletes the root partition makes it missing: EDOC-304", async () => {
  const files = partitioned();
  files[`${BASE}/journal/0001.journal`] = new TextEncoder().encode(`D ${ROOT_FILE}\nEND 1\n`);
  await assert.rejects(open(new MemoryURIHandler("mem"), files), (e: unknown) => {
    assert.ok(e instanceof EDocumentException);
    assert.equal(e.code, "EDOC-304", e.message);
    return true;
  });
});
