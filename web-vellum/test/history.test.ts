// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// A Vellum document's version history in the browser (05-browser.md, Vellum engine, History; ON-06), against Vellum's
// real engine and an in-memory server. Most tests make a project with three versions: the one New shared, with the
// library "Interop" and books "Covered" and "Plain"; "Renamed", which renames the library to "Sales"; and "Added Third",
// which adds a book "Third".
import { beforeAll, describe, expect, it, vi } from "vitest";
import { create, type EObject } from "@emf-sapwood/core";
import { AddCommand, RemoveCommand, SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentException, type EDocumentHistory } from "@humanfactor/bindery-web";
import type { MemoryVellumServer } from "@emf-vellum/testkit";
import type { VellumDocument, VellumHistorySource } from "../src/index.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

/** The history source an app builds from `@emf-vellum/client`, here over the in-memory server. */
function historyOf(server: MemoryVellumServer): VellumHistorySource {
  return {
    history: async (project, branch) => server.historyRows(project, branch),
    getChanges: (project, from, to) => server.getChanges(project, from, to),
    checkoutVersion: (project, version) => server.checkoutVersion(project, version),
  };
}

function setUp() {
  const server = newServer();
  const servers = new Map([[SERVER, server]]);
  const vellum = { history: () => historyOf(server) };
  return { server, servers, vellum, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const nameOf = (document: EDocument) => document.root.eGet(feature(document.root, "name"));
const books = (document: EDocument) => (document.root.eGet(feature(document.root, "books")) as { toArray(): EObject[] }).toArray();
const titles = (document: EDocument) => books(document).map((book) => book.eGet(feature(book, "title")));
const bookTitled = (document: EDocument, title: string) => books(document).find((book) => book.eGet(feature(book, "title")) === title)!;
/** The in-memory server's comment for a project's first version: it records its own, "seed", by "testkit". */
const FIRST = "seed";
const comments = (commits: readonly { comment: string }[]) => commits.map((commit) => commit.comment);

function rename(document: EDocument, name: string): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, document.root, feature(document.root, "name"), name));
}

function newBook(document: EDocument, title: string): EObject {
  const books = feature(document.root, "books");
  const book = create((books as unknown as { eType: Parameters<typeof create>[0] }).eType);
  book.eSet(feature(book, "title"), title);
  return book;
}

function add(document: EDocument, book: EObject): void {
  document.commandStack.execute(new AddCommand(document.editingDomain, document.root, feature(document.root, "books"), [book]));
}

/** Ana's document with the three versions. */
async function withThreeVersions(setup: ReturnType<typeof setUp>) {
  const app = await setup.ana.engines({ vellum: setup.vellum });
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  rename(document, "Sales");
  await document.commit("Renamed");
  add(document, newBook(document, "Third"));
  await document.commit("Added Third");
  return { ...app, document, history: document.history! };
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

describe("Vellum history", () => {
  it("ON-06 commits are listed newest first, with their users and comments", async () => {
    const { history } = await withThreeVersions(setUp());
    const commits = await history.getCommits();
    expect(comments(commits)).toEqual(["Added Third", "Renamed", FIRST]);
    expect(commits.map((commit) => commit.user)).toEqual(["ana", "ana", "testkit"]);
    expect(new Set(commits.map((commit) => commit.id)).size).toBe(3);
    expect(commits[0].time.getTime()).toBe(0); // the in-memory server records no time
  });

  it("ON-06 a commit's time is the one the server lists, or the epoch without one", async () => {
    const setup = setUp();
    const real = historyOf(setup.server);
    setup.vellum.history = () => ({
      ...real,
      history: async (project, branch) =>
        (await real.history(project, branch)).map((row, at) => ({ ...row, time: at === 0 ? "2026-03-04T05:06:07Z" : "not a time" })),
    });
    const { history } = await withThreeVersions(setup);
    const times = (await history.getCommits()).map((commit) => commit.time.toISOString());
    expect(times).toEqual(["1970-01-01T00:00:00.000Z", "1970-01-01T00:00:00.000Z", "2026-03-04T05:06:07.000Z"]);
  });

  it("ON-06 another user's commits are listed once Update brings them in", async () => {
    const setup = setUp();
    const { document, history } = await withThreeVersions(setup);
    const theirs = (await (await setup.bob.engines({ vellum: setup.vellum })).engines.open(URI)) as VellumDocument;
    add(theirs, newBook(theirs, "Fourth"));
    await theirs.commit("Added Fourth");
    expect(comments(await history.getCommits())).toEqual(["Added Third", "Renamed", FIRST]);
    await document.update();
    expect(comments(await history.getCommits())).toEqual(["Added Fourth", "Added Third", "Renamed", FIRST]);
    expect((await history.getCommits())[0].user).toBe("bob");
  });

  it("ON-06 commits of an element are those that added or changed it", async () => {
    const { document, history } = await withThreeVersions(setUp());
    expect(comments(await history.getCommits(bookTitled(document, "Covered")))).toEqual([FIRST]);
    expect(comments(await history.getCommits(bookTitled(document, "Third")))).toEqual(["Added Third"]);
    expect(comments(await history.getCommits(document.root))).toEqual(["Added Third", "Renamed", FIRST]);
    const pending = newBook(document, "Pending");
    add(document, pending);
    expect(await history.getCommits(pending)).toEqual([]);
    expect(await history.getCommits(newBook(document, "Elsewhere"))).toEqual([]);
  });

  it("ON-06 changed are the document's elements the commit added or changed, as they are now", async () => {
    const { document, history } = await withThreeVersions(setUp());
    const commits = await history.getCommits();
    const covered = bookTitled(document, "Covered");
    const third = bookTitled(document, "Third");
    const added = await history.getChanged(commits[0]);
    expect(added).toContain(third);
    expect(added).toContain(document.root);
    expect(added).not.toContain(covered);
    expect(await history.getChanged(commits[1])).toEqual([document.root]);
    const shared = await history.getChanged(commits[2]);
    expect(shared).toContain(document.root);
    expect(shared).toContain(covered);
    expect(shared).not.toContain(third);
    document.commandStack.execute(new RemoveCommand(document.editingDomain, document.root, feature(document.root, "books"), [third]));
    await document.commit("Removed Third");
    expect(await history.getChanged(commits[0])).toEqual([document.root]);
    await expect(history.getChanged({ id: "no-such-version", time: new Date(), user: "", comment: "" })).rejects.toThrow(
      "isn't a commit",
    );
  });

  it("ON-06 open shows the model as the commit left it, read-only", async () => {
    const { document, history, engines } = await withThreeVersions(setUp());
    const commits = await history.getCommits();
    const renamed = await history.open(commits[1]);
    expect(renamed).not.toBe(document);
    expect(renamed.uri).toBe(document.uri);
    expect(renamed.isReadOnly).toBe(true);
    expect(nameOf(renamed)).toBe("Sales");
    expect(titles(renamed)).toEqual(["Covered", "Plain"]);
    await rejects(renamed.save(), "EDOC-402");
    expect(await engines.open(URI)).toBe(document);
    expect(comments(await renamed.history!.getCommits())).toEqual(["Renamed", FIRST]);
    await renamed.close();
    expect(renamed.isOpen).toBe(false);
    expect(renamed.history).toBeNull();
    const first = await history.open(commits[2]);
    expect(nameOf(first)).toBe("Interop");
    await first.close();
    expect(nameOf(document)).toBe("Sales");
    expect(titles(document)).toEqual(["Covered", "Plain", "Third"]);
    expect(document.isOpen).toBe(true);
  });

  it("ON-06 counterparts match elements across versions", async () => {
    const setup = setUp();
    const { document, history, engines } = await withThreeVersions(setup);
    const past = await history.open((await history.getCommits())[1]);
    const pastCovered = books(past)[0];
    const covered = bookTitled(document, "Covered");
    expect(history.getCounterpart(pastCovered, document)).toBe(covered);
    expect(history.getCounterpart(covered, past)).toBe(pastCovered);
    expect(history.getCounterpart(document.root, past)).toBe(past.root);
    expect(history.getCounterpart(covered, document)).toBe(covered);
    expect(history.getCounterpart(bookTitled(document, "Third"), past)).toBeNull();
    expect(history.getCounterpart(newBook(document, "Elsewhere"), past)).toBeNull();
    const source = await engines.open("mem:/Library.library");
    const another = await engines.saveOn(source, `vellum://${SERVER}/another/another`);
    expect(history.getCounterpart(covered, another)).toBeNull();
    await past.close();
  });

  it("ON-06 matching every element with a past version reads that version once, elements it lacks included", async () => {
    const { document, history } = await withThreeVersions(setUp());
    const past = await history.open((await history.getCommits())[1]);
    const read = vi.spyOn(past.root, "eContents");
    const all = [document.root, ...document.root.eAllContents()] as EObject[];
    const missing = all.filter((each) => history.getCounterpart(each, past) === null);
    expect(missing).toEqual([bookTitled(document, "Third")]);
    expect(read).toHaveBeenCalledTimes(1);
    await past.close();
  });

  it("ON-06 a document never shared has no history, nor a closed one, nor one whose engine has no history source", async () => {
    const setup = setUp();
    const app = await setup.ana.engines({ vellum: { ...setup.vellum, shareOnNew: false } });
    const source = await app.engines.open("mem:/Library.library");
    const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
    expect(document.history).toBeNull();
    await document.share();
    expect(comments(await (document.history as EDocumentHistory).getCommits())).toEqual([FIRST]);
    await document.close("save");
    expect(document.history).toBeNull();
    const without = await setup.bob.engines();
    expect(((await without.engines.open(URI)) as VellumDocument).history).toBeUndefined();
  });

  it("ON-06 without the server, history fails with EDOC-601 and the document is as it was", async () => {
    const setup = setUp();
    const { history, document } = await withThreeVersions(setup);
    const unreachable = Object.assign(new Error("connection refused"), { name: "NetworkError" });
    setup.vellum.history = () => ({
      history: async () => Promise.reject(unreachable),
      getChanges: async () => Promise.reject(unreachable),
      checkoutVersion: async () => Promise.reject(unreachable),
    });
    const offline = (document.history as EDocumentHistory);
    expect(offline).toBe(history); // made when first asked for
    const fresh = await setup.ana.engines({ vellum: setup.vellum });
    const reopened = (await fresh.engines.open(URI)) as VellumDocument;
    await rejects(reopened.history!.getCommits(), "EDOC-601");
    await rejects(reopened.history!.getCommits(reopened.root), "EDOC-601");
    await rejects(reopened.history!.open({ id: "any", time: new Date(), user: "", comment: "" }), "EDOC-601");
    expect(titles(reopened)).toEqual(["Covered", "Plain", "Third"]);
  });
});
