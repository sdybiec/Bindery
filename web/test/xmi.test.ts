// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The browser's XMI engine (05-browser.md). Run with: npm --prefix web test.
import assert from "node:assert/strict";
import { before, test } from "node:test";
import {
  create, EcorePackage, type EClass, type EList, type EObject, type EPackage, type EStructuralFeature, type FeatureMap, URI,
} from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentEngines, EDocumentException, XmiDocumentEngine } from "../src/index.ts";
import { COVER_DIGEST, fixture, library, list, memoryWith, registerLibrary, stored, text } from "./fixtures.ts";

before(registerLibrary);

async function setUp(files: Record<string, Uint8Array> = library()) {
  const memory = await memoryWith(files);
  const engine = new XmiDocumentEngine({ memory });
  const engines = new EDocumentEngines();
  engines.register(engine);
  return { memory, engine, engines };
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

test("WEB-03 a document the desktop wrote opens and is written back byte for byte", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  assert.equal(document.displayName, "Library");
  assert.equal(document.root.eGet("name"), "Interop");
  assert.deepEqual(list(document.root.eGet("books")).map((b) => b.eGet("title")), ["Covered", "Plain"]);
  await engines.saveOn(document, "mem:/Copy.library");
  assert.equal(await stored(memory, "Copy.library"), text(fixture("Library.library")));
});

test("WEB-05 edits go through the command stack: unsaved changes appear, and Undo takes them back", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const heard: boolean[] = [];
  document.addListener({ dirtyChanged: (d) => heard.push(d.isSaveNeeded) });
  assert.equal(document.isSaveNeeded, false);
  rename(document, "Renamed");
  assert.equal(document.isSaveNeeded, true);
  document.commandStack.undo();
  assert.equal(document.isSaveNeeded, false);
  assert.equal(document.root.eGet("name"), "Interop");
  assert.deepEqual(heard, [true, false]);
});

test("WEB-05 Undo and Redo work for a list that a feature map keeps", async () => {
  const make = (type: string, features: Record<string, unknown>): EObject => {
    const made = create(EcorePackage.getEClassifier(type) as EClass);
    Object.entries(features).forEach(([name, value]) => made.eSet(name, value));
    return made;
  };
  const add = (owner: EObject, name: string, ...elements: EObject[]) => (owner.eGet(name) as EList<EObject>).addAll(elements);
  const extended = (feature: EObject, details: Record<string, string>) => {
    const annotation = make("EAnnotation", { source: "http:///org/eclipse/emf/ecore/util/ExtendedMetaData" });
    add(annotation, "details", ...Object.entries(details).map(([key, value]) => make("EStringToStringMapEntry", { key, value })));
    add(feature, "eAnnotations", annotation);
  };
  const stock = make("EClass", { name: "Stock" }) as EClass;
  const item = make("EClass", { name: "Item" }) as EClass;
  const all = make("EAttribute", { name: "all", eType: EcorePackage.getEClassifier("EFeatureMapEntry"), upperBound: -1 });
  extended(all, { kind: "group", name: "all" });
  const books = make("EReference", { name: "books", eType: item, containment: true, upperBound: -1, derived: true, transient: true, volatile: true });
  extended(books, { kind: "element", group: "#all" });
  add(stock, "eStructuralFeatures", all, books);
  const pack = make("EPackage", { name: "stock", nsPrefix: "stock", nsURI: "http://bindery.test/stock" }) as EPackage;
  add(pack, "eClassifiers", stock, item);

  const { engines } = await setUp({});
  const document = await engines.create("mem:/Stock.xmi", create(stock));
  const counts = () => [[...document.root.eGet("books") as EList<EObject>].length, [...document.root.eGet("all") as FeatureMap].length];
  document.commandStack.execute(new AddCommand(document.editingDomain, document.root, books as EStructuralFeature, [create(item)]));
  assert.deepEqual(counts(), [1, 1]);
  document.commandStack.undo();
  assert.deepEqual(counts(), [0, 0]);
  document.commandStack.redo();
  assert.deepEqual(counts(), [1, 1]);
});

test("WEB-01 Save writes the change, and a new set of engines reads it", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  let saved = 0;
  document.addListener({ saved: () => saved++ });
  rename(document, "Renamed");
  await document.save();
  assert.equal(saved, 1);
  assert.equal(document.isSaveNeeded, false);
  const again = new EDocumentEngines();
  again.register(new XmiDocumentEngine({ memory }));
  const reopened = await again.open("mem:/Library.library");
  assert.equal(reopened.root.eGet("name"), "Renamed");
  assert.match(await stored(memory, "Library.library"), /name="Renamed"/);
});

test("WEB-06 Save fails with EDOC-403 when the stored document changed after it was read", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  await memory.write(URI.createURI("mem:/Library.library"), new TextEncoder().encode(
    text(fixture("Library.library")).replace('name="Interop"', 'name="Theirs"')));
  rename(document, "Mine");
  await rejects(document.save(), "EDOC-403");
  assert.match(await stored(memory, "Library.library"), /name="Theirs"/, "what is stored is left alone");
  assert.equal(document.isSaveNeeded, true);
});

test("WEB-06 Save after Save checks against what this document wrote", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "One");
  await document.save();
  rename(document, "Two");
  await document.save();
  assert.equal(document.root.eGet("name"), "Two");
});

test("WEB-02 a scheme no engine serves fails with EDOC-104", async () => {
  const { engines } = await setUp();
  const e = await rejects(engines.open("ftp://example.com/Library.library"), "EDOC-104");
  assert.equal(e.message, "No persistence engine is configured for ftp addresses.");
});

test("EDOC-101 Open of a URI with nothing stored", async () => {
  const { engines } = await setUp();
  const e = await rejects(engines.open("mem:/Nothing.library"), "EDOC-101");
  assert.equal(e.message, "Nothing was not found.");
});

test("EDOC-201 a document whose metamodel isn't registered", async () => {
  const { engines } = await setUp({
    "Other.library": new TextEncoder().encode(
      '<?xml version="1.0" encoding="ASCII"?>\n<other:Thing xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:other="http://example.com/other/1.0.0"/>\n'),
  });
  const e = await rejects(engines.open("mem:/Other.library"), "EDOC-201");
  assert.equal(e.values.nsUri, "http://example.com/other/1.0.0");
});

test("EDOC-301 a document that isn't XMI", async () => {
  const { engines } = await setUp({ "Garbage.library": new TextEncoder().encode("not xml at all") });
  await rejects(engines.open("mem:/Garbage.library"), "EDOC-301");
});

test("EDOC-302 a document with no root", async () => {
  const { engines } = await setUp({
    "Empty.library": new TextEncoder().encode(
      '<?xml version="1.0" encoding="ASCII"?>\n<xmi:XMI xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI"/>\n'),
  });
  await rejects(engines.open("mem:/Empty.library"), "EDOC-302");
});

test("EDOC-103 New asks before replacing a stored document, and replaces it only if the user agrees", async () => {
  const { memory, engines } = await setUp();
  // The root comes from another store, so it stays loaded while New replaces the stored document.
  const root = (await setUp()).engines.open("mem:/Library.library").then((d) => d.root);
  const asked: string[] = [];
  await rejects(engines.create("mem:/Library.library", await root), "EDOC-103");
  await rejects(
    engines.create("mem:/Library.library", await root, { confirm: async (d) => (asked.push(d.message), false) }),
    "EDOC-103",
  );
  assert.deepEqual(asked, ["A document already exists at Library."]);
  const created = await engines.create("mem:/Library.library", await root, { confirm: async () => true });
  assert.equal(created.isSaveNeeded, false);
  assert.equal(await stored(memory, "Library.library"), text(fixture("Library.library")));
});

test("WEB-04 New stores a new document", async () => {
  const { memory, engines } = await setUp();
  const source = await engines.open("mem:/Library.library");
  const empty = await (await setUp({ "Other.library": fixture("Library.library") })).engines.open("mem:/Other.library");
  await rejects(engines.create("mem:/Lost.library", source.root, { contentSource: empty.attachments }), "EDOC-404");
  assert.equal(await memory.exists(URI.createURI("mem:/Lost.library")), false, "nothing written without the content");
  const created = await engines.create("mem:/New.library", source.root, { contentSource: source.attachments });
  assert.equal(created.displayName, "New");
  assert.match(await stored(memory, "New.library"), /<library:Library /);
  assert.equal(await stored(memory, `New.library.attachments/${COVER_DIGEST}`), "not really a PNG");
  // Without a content source, such as from a browser Vellum document, the values are kept as they are.
  const other = await (await setUp({ "Other.library": fixture("Library.library") })).engines.open("mem:/Other.library");
  await engines.create("mem:/Kept.library", other.root);
  assert.match(await stored(memory, "Kept.library"), /cover="sha256:9d2438/);
  assert.equal(await memory.exists(URI.createURI(`mem:/Kept.library.attachments/${COVER_DIGEST}`)), false);
});

test("WEB-04 http(s) documents open read-only, and Save fails with EDOC-402", async () => {
  const served = fixture("Library.library");
  const fetch = (async (input: string | URL | Request, init?: RequestInit) => {
    const method = init?.method ?? "GET";
    assert.equal(String(input), "https://models.example.com/Library.library");
    return new Response(method === "HEAD" ? null : served, { status: 200 });
  }) as typeof globalThis.fetch;
  const engines = new EDocumentEngines();
  engines.register(new XmiDocumentEngine({ fetch }));
  const document = await engines.open("https://models.example.com/Library.library");
  assert.equal(document.isReadOnly, true);
  rename(document, "Renamed");
  await rejects(document.save(), "EDOC-402");
  await rejects(document.saveAs("https://models.example.com/Other.library"), "EDOC-402");
});

test("WEB-01 the readOnly option opens a writable document read-only", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library", { readOnly: true });
  rename(document, "Renamed");
  await rejects(document.save(), "EDOC-402");
});

test("WEB-01 Save As... moves the document to its new URI and leaves the original as last saved", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Moved");
  await document.saveAs("mem:/Moved.library");
  assert.equal(document.uri, "mem:/Moved.library");
  assert.equal(document.isSaveNeeded, false);
  assert.equal(engines.getOpen("mem:/Moved.library"), document);
  assert.equal(engines.getOpen("mem:/Library.library"), undefined);
  assert.match(await stored(memory, "Moved.library"), /name="Moved"/);
  assert.equal(await stored(memory, "Library.library"), text(fixture("Library.library")));
  await rejects(document.saveAs("mem:/Library.library"), "EDOC-103");
});

test("SPI-09 Save On... opens a copy and leaves the original open and unchanged", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Unsaved");
  const copy = await engines.saveOn(document, "mem:/Copy.library");
  assert.equal(copy.root.eGet("name"), "Unsaved");
  assert.notEqual(copy.root, document.root);
  assert.equal(document.isSaveNeeded, true);
  assert.equal(document.uri, "mem:/Library.library");
  assert.equal(engines.getOpen("mem:/Copy.library"), copy);
  assert.equal(await stored(memory, "Library.library"), text(fixture("Library.library")));
});

test("Close with unsaved changes needs Save or Discard, and does what it is told", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Kept");
  await assert.rejects(document.close(), /unsaved changes/);
  assert.equal(document.isOpen, true);
  let closed = 0;
  document.addListener({ closed: () => closed++ });
  await document.close("save");
  assert.equal(closed, 1);
  assert.equal(document.isOpen, false);
  assert.equal(engines.getOpen("mem:/Library.library"), undefined);
  assert.match(await stored(memory, "Library.library"), /name="Kept"/);

  const again = await engines.open("mem:/Library.library");
  rename(again, "Dropped");
  await again.close("discard");
  assert.match(await stored(memory, "Library.library"), /name="Kept"/);
});

test("Close with Save stays open if saving fails", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  await memory.write(URI.createURI("mem:/Library.library"), new TextEncoder().encode("changed elsewhere"));
  rename(document, "Mine");
  await rejects(document.close("save"), "EDOC-403");
  assert.equal(document.isOpen, true);
  assert.equal(document.isSaveNeeded, true);
});

test("FS-04 attachment values are kept as the text the file holds", async () => {
  const { memory, engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  const cover = list(document.root.eGet("books"))[0].eGet("cover");
  assert.match(String(cover), /^sha256:9d2438/);
  rename(document, "Renamed");
  await document.save();
  assert.match(await stored(memory, "Library.library"), /cover="sha256:9d2438[^"]*name=cover%20art\.png"/);
});

/** A stand-in for the FileSystemFileHandle a browser's file picker returns. */
function pickedFile(name: string, contents: Uint8Array) {
  let bytes = contents;
  return {
    kind: "file",
    name,
    get bytes() {
      return bytes;
    },
    async getFile() {
      return new File([bytes as BlobPart], name);
    },
    async createWritable() {
      return {
        async write(data: ArrayBuffer | Uint8Array) {
          bytes = new Uint8Array(data as ArrayBuffer);
        },
        async close() {},
      };
    },
  };
}

test("WEB-04 a file the user picked opens by the URI the engine gives it, and Save writes the file", async () => {
  const engine = new XmiDocumentEngine();
  const engines = new EDocumentEngines();
  engines.register(engine);
  const file = pickedFile("My Library.library", fixture("Library.library"));
  const uri = engine.pick(file as unknown as FileSystemFileHandle);
  assert.equal(uri, "picked:/1/My%20Library.library");
  assert.equal(engine.pick(file as unknown as FileSystemFileHandle), uri, "one URI per handle");
  const document = await engines.open(uri);
  assert.equal(document.displayName, "My Library");
  rename(document, "Picked");
  await document.save();
  assert.match(text(file.bytes), /name="Picked"/);
});

test("EDOC-105: Open of a document already open returns it as it is; New and Save On... refuse its URI", async () => {
  const { engines } = await setUp();
  const document = await engines.open("mem:/Library.library");
  rename(document, "Edited");
  assert.equal(await engines.open("mem:/Library.library"), document);
  assert.equal(document.isSaveNeeded, true, "unsaved changes kept");
  await assert.rejects(engines.create("mem:/Library.library", document.root!), (e: unknown) =>
    e instanceof EDocumentException && e.code === "EDOC-105");
  await assert.rejects(engines.saveOn(document, "mem:/Library.library"), (e: unknown) =>
    e instanceof EDocumentException && e.code === "EDOC-105");
  await document.close("discard");
  assert.notEqual(await engines.open("mem:/Library.library"), document, "once closed, it opens anew");
});
