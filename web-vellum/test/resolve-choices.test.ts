// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Choosing conflict resolutions element by element (05-browser.md, Conflict resolution; SH-09).
import { beforeAll, describe, expect, it } from "vitest";
import type { EObject } from "@emf-sapwood/core";
import { RemoveCommand, SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentException } from "@humanfactor/bindery-web";
import type { Resolution, VellumDocument } from "../src/index.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

function setUp() {
  const server = newServer();
  const servers = new Map([[SERVER, server]]);
  return { server, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

async function shared(ana: Browser, bob: Browser) {
  const app = await ana.engines();
  const source = await app.engines.open("mem:/Library.library");
  const mine = (await app.engines.saveOn(source, URI)) as VellumDocument;
  const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
  return { mine, theirs };
}

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const books = (document: EDocument) => (document.root.eGet(feature(document.root, "books")) as { toArray(): EObject[] }).toArray();
const titleOf = (book: EObject) => book.eGet(feature(book, "title"));

function retitle(document: EDocument, at: number, title: string): void {
  const book = books(document)[at];
  document.commandStack.execute(new SetCommand(document.editingDomain, book, feature(book, "title"), title));
}

async function rejects(promise: Promise<unknown>, code: string): Promise<void> {
  try {
    await promise;
  } catch (e) {
    expect(e).toBeInstanceOf(EDocumentException);
    expect((e as EDocumentException).code).toBe(code);
    return;
  }
  throw new Error(`expected ${code}`);
}

describe("deleting", () => {
  it("a delete reaches the server and the other user", async () => {
    const { server, ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    const count = books(mine).length;
    mine.commandStack.execute(new RemoveCommand(mine.editingDomain, mine.root, feature(mine.root, "books"), [books(mine)[0]]));
    await mine.commit("Ana deletes the first book");
    expect((server.state("library") as { elements: unknown[] }).elements).toHaveLength(count); // the library and the rest
    await theirs.update();
    expect(books(theirs)).toHaveLength(count - 1);
  });
});

describe("SH-09 choosing element by element", () => {
  it("lists each conflicting element, and keeps theirs for the ones chosen and mine for the rest", async () => {
    const { server, ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    expect(await mine.conflicts()).toEqual([]);
    retitle(theirs, 0, "Bob's first");
    retitle(theirs, 1, "Bob's second");
    await theirs.commit("Bob");
    retitle(mine, 0, "Ana's first");
    retitle(mine, 1, "Ana's second");
    await rejects(mine.update(), "EDOC-702");

    const conflicts = await mine.conflicts();
    expect(conflicts.map((c) => c.element)).toEqual([books(mine)[0], books(mine)[1]]);
    expect(conflicts.every((c) => !c.deleted && c.linked.length === 0)).toBe(true);

    await mine.resolve(new Map<EObject, Resolution>([[books(mine)[0], "KEEP_THEIRS"]]));
    expect(mine.conflictCount).toBe(0);
    expect(await mine.conflicts()).toEqual([]);
    expect(titleOf(books(mine)[0])).toBe("Bob's first");
    expect(titleOf(books(mine)[1])).toBe("Ana's second");
    expect(mine.commandStack.canUndo()).toBe(false);

    await mine.commit("Ana keeps her second");
    const head = JSON.stringify(server.state("library"));
    expect(head).toContain("Bob's first");
    expect(head).toContain("Ana's second");
    expect(head).not.toContain("Ana's first");
    expect(head).not.toContain("Bob's second");
  });

  it("keeps an edit made while the user decided", async () => {
    const { ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    retitle(theirs, 0, "Bob's first");
    await theirs.commit("Bob");
    retitle(mine, 0, "Ana's first");
    await rejects(mine.update(), "EDOC-702");
    retitle(mine, 1, "While deciding");
    await mine.resolve("KEEP_MINE");
    expect(books(mine).slice(0, 2).map(titleOf)).toEqual(["Ana's first", "While deciding"]);
    await mine.commit("Ana");
    await theirs.update();
    expect(books(theirs).slice(0, 2).map(titleOf)).toEqual(["Ana's first", "While deciding"]);
  });

  it("an element another user deleted can only keep theirs, and stays deleted", async () => {
    const { ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    const gone = books(theirs)[0];
    theirs.commandStack.execute(new RemoveCommand(theirs.editingDomain, theirs.root, feature(theirs.root, "books"), [gone]));
    await theirs.commit("Bob deletes the first book");
    const count = books(mine).length;
    retitle(mine, 0, "Ana's first");
    await rejects(mine.update(), "EDOC-702");

    const [conflict] = await mine.conflicts();
    expect(conflict.element).toBe(books(mine)[0]);
    expect(conflict.deleted).toBe(true);
    await expect(mine.resolve(new Map<EObject, Resolution>([[conflict.element, "KEEP_MINE"]]))).rejects.toThrow("only theirs");
    expect(mine.conflictCount).toBe(1);

    await mine.resolve(new Map());
    expect(books(mine).length).toBe(count - 1);
    expect(mine.conflictCount).toBe(0);
  });
});

describe("SH-09 the values a conflict is over", () => {
  it("gives each feature both sides changed, with mine and the server's", async () => {
    const { ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    retitle(theirs, 0, "Bob's first");
    await theirs.commit("Bob");
    retitle(mine, 0, "Ana's draft");
    retitle(mine, 0, "Ana's first");
    await rejects(mine.update(), "EDOC-702");

    const [conflict] = await mine.conflicts();
    expect(conflict.element).toBe(books(mine)[0]);
    expect(conflict.features).toHaveLength(1);
    expect(conflict.features[0].feature).toBe(feature(books(mine)[0], "title"));
    expect(conflict.features[0].mine).toBe("Ana's first");
    expect(conflict.features[0].theirs).toBe("Bob's first");
  });

  it("gives a reference's objects, and the server's choice of one the local copy has", async () => {
    const { ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    const favorite = feature(mine.root, "favorite");
    theirs.commandStack.execute(new SetCommand(theirs.editingDomain, theirs.root, favorite, books(theirs)[0]));
    await theirs.commit("Bob");
    mine.commandStack.execute(new SetCommand(mine.editingDomain, mine.root, favorite, null));
    await rejects(mine.update(), "EDOC-702");

    const [conflict] = await mine.conflicts();
    expect(conflict.element).toBe(mine.root);
    expect(conflict.features.map((each) => each.feature)).toEqual([favorite]);
    expect(conflict.features[0].mine).toBeNull();
    expect(conflict.features[0].theirs).toBe(books(mine)[0]);
  });

  it("an element another user deleted has no values to show", async () => {
    const { ana, bob } = setUp();
    const { mine, theirs } = await shared(ana, bob);
    theirs.commandStack.execute(new RemoveCommand(theirs.editingDomain, theirs.root, feature(theirs.root, "books"), [books(theirs)[0]]));
    await theirs.commit("Bob deletes the first book");
    retitle(mine, 0, "Ana's first");
    await rejects(mine.update(), "EDOC-702");
    const [conflict] = await mine.conflicts();
    expect(conflict.deleted).toBe(true);
    expect(conflict.features).toEqual([]);
  });
});
