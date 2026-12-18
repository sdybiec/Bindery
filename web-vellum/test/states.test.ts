// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Element states in the browser's Vellum engine (SH-08; 05-browser.md, Vellum engine, Element state).
import { beforeAll, describe, expect, it } from "vitest";
import { create, type EClass, type EObject } from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentException } from "@humanfactor/bindery-web";
import type { VellumDocument } from "../src/index.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

function setUp() {
  const servers = new Map([[SERVER, newServer()]]);
  return { ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

async function shared(ana: Browser) {
  const app = await ana.engines();
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  return { ...app, source, document };
}

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const books = (document: EDocument) => (document.root.eGet(feature(document.root, "books")) as { toArray(): EObject[] }).toArray();

function retitle(document: EDocument, at: number, title: string): void {
  const book = books(document)[at];
  document.commandStack.execute(new SetCommand(document.editingDomain, book, feature(book, "title"), title));
}

function addBook(document: EDocument, title: string): EObject {
  const book = create(books(document)[0].eClass() as EClass);
  book.eSet(feature(book, "title"), title);
  document.commandStack.execute(new AddCommand(document.editingDomain, document.root, feature(document.root, "books"), [book]));
  return book;
}

const states = (document: EDocument) => books(document).map((book) => document.objectState(book));

describe("element states (SH-08)", () => {
  it("a shared document starts clean; edits show as changed or new, saved or not, until Commit", async () => {
    const { ana } = setUp();
    const { document, source } = await shared(ana);
    expect(source.objectState(source.root)).toBeNull(); // XMI doesn't share
    expect(document.objectState(source.root)).toBeNull(); // not in the document
    expect(document.objectState(document.root)).toBe("CLEAN");
    expect(states(document)).toEqual(["CLEAN", "CLEAN"]);

    let heard = 0;
    document.addListener({ statesChanged: () => heard++ });
    retitle(document, 0, "Changed");
    const added = addBook(document, "Added");
    expect(states(document)).toEqual(["CHANGED", "CLEAN", "NEW"]);
    expect(document.objectState(added)).toBe("NEW");
    expect(document.objectState(document.root)).toBe("CHANGED"); // its books list changed

    await document.save();
    expect(heard).toBe(1);
    expect(states(document)).toEqual(["CHANGED", "CLEAN", "NEW"]);
    retitle(document, 2, "Added, then retitled");
    expect(document.objectState(added)).toBe("NEW");

    await document.commit("Ana");
    expect(heard).toBeGreaterThan(1);
    expect(states(document)).toEqual(["CLEAN", "CLEAN", "CLEAN"]);
  });

  it("saved changes reopen as changed; unsaved ones discarded at Close don't", async () => {
    const { ana } = setUp();
    const { document, engines } = await shared(ana);
    retitle(document, 0, "Saved");
    await document.save();
    retitle(document, 1, "Discarded");
    await document.close("discard");
    const again = (await engines.open(URI)) as VellumDocument;
    expect(states(again)).toEqual(["CHANGED", "CLEAN"]);
  });

  it("an element an Update conflicted over is a conflict until resolved", async () => {
    const { ana, bob } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    retitle(theirs, 0, "Bob's title");
    await theirs.commit("Bob");
    retitle(document, 0, "Ana's title");
    let heard = 0;
    document.addListener({ statesChanged: () => heard++ });
    await expect(document.update()).rejects.toBeInstanceOf(EDocumentException);
    expect(heard).toBeGreaterThan(0);
    expect(states(document)).toEqual(["CONFLICT", "CLEAN"]);

    await document.resolve("KEEP_MINE");
    expect(states(document)).toEqual(["CHANGED", "CLEAN"]);
  });
});
