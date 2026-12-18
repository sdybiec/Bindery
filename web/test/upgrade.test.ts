// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// SPI-05 in the browser (05-browser.md, Not in the browser yet): a document older than the version the application
// requires fails with EDOC-202 unless opened read-only. In a file of its own, because requiring a version changes
// Sapwood's global registry for the whole process, and node --test runs each file in a process of its own.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import { globalRegistry, ResourceSet } from "@emf-sapwood/core";
import { loadXmi } from "@emf-sapwood/xmi";
import { EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { fixture, LIBRARY, memoryWith, registerLibrary, text } from "./fixtures.ts";

const NEWER = "http://bindery.test/interop/library/1.1.0";

before(async () => {
  await registerLibrary();
  // Version 1.1.0 of the library metamodel: the same classes under a newer namespace URI.
  const ecore = new TextEncoder().encode(text(fixture("library.ecore")).replace(LIBRARY, NEWER));
  const resource = new ResourceSet().createResource("file:/fixtures/library-1.1.0.ecore");
  loadXmi(resource, ecore);
  const newer = resource.contents.get(0) as any;
  globalRegistry.register(newer);
  globalRegistry.require(NEWER);
});

async function engines() {
  const memory = await memoryWith({ "Library.library": fixture("Library.library") });
  const result = new EDocumentEngines();
  result.register(new XmiDocumentEngine({ memory }));
  return result;
}

test("SPI-05 EDOC-202 an older document doesn't open for editing", async () => {
  await assert.rejects((await engines()).open("mem:/Library.library"), (e: unknown) => {
    assert.ok(e instanceof EDocumentException);
    assert.equal(e.code, "EDOC-202");
    assert.deepEqual({ from: e.values.from, to: e.values.to }, { from: "1.0.0", to: "1.1.0" });
    return true;
  });
});

test("SPI-05 an older document opens read-only when asked", async () => {
  const document = await (await engines()).open("mem:/Library.library", { readOnly: true });
  assert.equal(document.isReadOnly, true);
  assert.equal(document.root.eClass().ePackage.nsURI, LIBRARY);
  await assert.rejects(document.save(), (e: unknown) => e instanceof EDocumentException && e.code === "EDOC-402");
});
