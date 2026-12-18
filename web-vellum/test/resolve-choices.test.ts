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
