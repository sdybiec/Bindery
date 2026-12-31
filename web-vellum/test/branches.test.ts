// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Branches of a Vellum document in the browser (05-browser.md, Vellum engine, Branches; ON-06), as the desktop's
// VellumBranchesTest tests them. Every project starts with the library "Interop" and books "Covered" and "Plain". A
// browser's workspaces fail when a second one is made for a branch in use, as a worker's storage does.
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import { create, type EObject } from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import {
  type EDocument, EDocumentAttachment, EDocumentException, type EDocumentObjectState,
} from "@humanfactor/bindery-web";
import { MemoryRealtimeServer, type MemoryVellumServer } from "@emf-vellum/testkit";
import type { VellumDocument, VellumDocumentEngineOptions } from "../src/index.ts";
import { announce, Browser, LIBRARY, LIBRARY_2, newServer, registerLibrary, registerLibrary2, settle } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;
const TRUNK = "trunk";
const DRAFT = "draft";

beforeAll(registerLibrary);

let server: MemoryVellumServer;
let ana: Browser;
let bob: Browser;
let document: VellumDocument;

function appOf(browser: Browser, vellum: Partial<VellumDocumentEngineOptions> = {}, more: Parameters<Browser["engines"]>[0] = {}) {
  return browser.engines({
    ...more,
    vellum: {
      branchCopies: browser.branchCopies,
      workspace: (at, project, branch) => browser.branchWorkspace(at, project, branch),
      metamodel: () => {
        if (browser.offline) throw Object.assign(new Error("offline"), { name: "NetworkError" });
        return LIBRARY;
      },
      history: () => ({
        history: async (project, branch) => server.historyRows(project, branch),
        getChanges: (project, from, to) => server.getChanges(project, from, to),
        checkoutVersion: (project, version) => server.checkoutVersion(project, version),
      }),
      ...vellum,
    },
  });
}

const opened = async (browser: Browser, branch?: string, vellum?: Partial<VellumDocumentEngineOptions>) =>
  await (await appOf(browser, vellum)).engines.open(URI, { branch }) as VellumDocument;

beforeEach(async () => {
  server = newServer();
  const servers = new Map([[SERVER, server]]);
  ana = new Browser(servers, "ana");
  bob = new Browser(servers, "bob");
  const { engines } = await appOf(ana);
  document = await engines.saveOn(await engines.open("mem:/Library.library"), URI) as VellumDocument;
});

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const books = (of: EDocument) => (of.root.eGet(feature(of.root, "books")) as { toArray(): EObject[] }).toArray();
const titles = (of: EDocument) => books(of).map((book) => book.eGet(feature(book, "title")));
const nameOf = (of: EDocument) => of.root.eGet(feature(of.root, "name"));
const set = (of: EDocument, object: EObject, name: string, value: unknown) =>
  of.commandStack.execute(new SetCommand(of.editingDomain, object, feature(object, name), value));

function add(of: EDocument, title: string): EObject {
  const list = feature(of.root, "books");
  const book = create((list as unknown as { eType: Parameters<typeof create>[0] }).eType);
  book.eSet(feature(book, "title"), title);
  of.commandStack.execute(new AddCommand(of.editingDomain, of.root, list, [book]));
  return book;
}

async function commit(title: string, of = document): Promise<void> {
  add(of, title);
  await of.commit(title);
}

/** Commits a book on a new branch, and comes back to trunk. */
async function draftWith(title: string): Promise<void> {
  await document.branches!.switchTo(await document.branches!.createBranch(DRAFT));
  await commit(title);
  await document.branches!.switchTo(TRUNK);
}

/** Both branches give the first book another title. */
async function conflicting(): Promise<void> {
  await document.branches!.switchTo(await document.branches!.createBranch(DRAFT));
  set(document, books(document)[0], "title", "Draft");
  await document.commit("Draft");
  await document.branches!.switchTo(TRUNK);
  set(document, books(document)[0], "title", "Trunk");
  await document.commit("Trunk");
}

async function rejects(promise: Promise<unknown>, code: string): Promise<EDocumentException> {
  try {
    await promise;
  } catch (e) {
    expect(e).toBeInstanceOf(EDocumentException);
    expect(`${(e as EDocumentException).code} ${(e as Error).message}`).toContain(code);
    return e as EDocumentException;
  }
  throw new Error(`expected ${code}`);
}

const commits = async (of = document) => await of.history!.getCommits();

describe("Vellum branches (ON-06)", () => {
  it("a new project is on trunk", async () => {
    expect(document.branches!.branch).toBe(TRUNK);
    expect(await document.branches!.getBranches()).toEqual([TRUNK]);
  });

  it("a new branch starts at the version the copy has, and the document stays", async () => {
    add(document, "Mine");
    expect(await document.branches!.createBranch(DRAFT)).toBe(DRAFT);
    expect(await document.branches!.createBranch("another")).toBe("another");
    expect(document.branches!.branch).toBe(TRUNK);
    expect(await document.branches!.getBranches()).toEqual([TRUNK, "another", DRAFT]);
    expect(titles(await opened(bob, DRAFT))).toEqual(["Covered", "Plain"]);
  });

  it("a branch can start at a past commit", async () => {
    await commit("Third");
    await commit("Fourth");
    const [, third] = await commits();
    await document.branches!.switchTo(await document.branches!.createBranch(DRAFT, third));
    expect(titles(document)).toEqual(["Covered", "Plain", "Third"]);
    await expect(document.branches!.createBranch("other", { ...third, id: "elsewhere" })).rejects.toThrow("Not a commit");
    await expect(document.branches!.createBranch(" ")).rejects.toThrow(RangeError);
  });

  it("EDOC-107 a name the project has is refused", async () => {
    await document.branches!.createBranch(DRAFT);
    const e = await rejects(document.branches!.createBranch(DRAFT), "EDOC-107");
    expect(e.message).toBe("library already has a branch named draft.");
    server.createBranch = async () => {
      throw Object.assign(new Error("branch already exists on library: draft."), { name: "VellumError" }); // as over HTTP
    };
    await rejects(document.branches!.createBranch(DRAFT), "EDOC-107");
    await rejects(document.branches!.createBranch("a/b"), "EDOC-401");
  });

  it("each branch keeps its own uncommitted changes", async () => {
    await document.branches!.createBranch(DRAFT);
    add(document, "Trunk's");
    const heard: string[] = [];
    const { rootResource } = document;
    document.addListener({ saved: () => heard.push(titles(document).join()) });
    await document.branches!.switchTo(DRAFT);
    expect(document.branches!.branch).toBe(DRAFT);
    expect(titles(document)).toEqual(["Covered", "Plain"]);
    expect(heard).toEqual(["Covered,Plain,Trunk's", "Covered,Plain"]); // saved, then shown on the branch
    expect(document.rootResource).not.toBe(rootResource);
    expect(document.isSaveNeeded).toBe(false);
    expect(document.commandStack.canUndo()).toBe(false);
    expect(await document.hasPending()).toBe(false);

    add(document, "Draft's");
    await document.branches!.switchTo(TRUNK);
    expect(titles(document)).toEqual(["Covered", "Plain", "Trunk's"]);
    expect(document.objectState(books(document)[2])).toBe("NEW" satisfies EDocumentObjectState);
    await document.commit("Trunk");
    await document.branches!.switchTo(DRAFT);
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft's"]);
    await document.branches!.switchTo(DRAFT); // its own branch: nothing happens
    expect(titles(await opened(bob))).toEqual(["Covered", "Plain", "Trunk's"]);
  });

  it("Open takes a branch, whose copy survives a Close, and workspaces are let go of", async () => {
    await document.branches!.createBranch(DRAFT);
    await document.branches!.switchTo(DRAFT);
    add(document, "Draft's");
    await document.close("save");
    expect([...ana.inUse]).toEqual([]);

    document = await opened(ana, DRAFT);
    expect(document.branches!.branch).toBe(DRAFT);
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft's"]);
    await document.close();
    document = await opened(ana);
    expect(document.branches!.branch).toBe(TRUNK);
    expect(titles(document)).toEqual(["Covered", "Plain"]);
    expect([...ana.inUse]).toEqual([`${SERVER}/library@${TRUNK}`]);
  });

  it("the engine's branch is the one Open uses, and Checkout replaces the copy of the branch it is given", async () => {
    await document.branches!.createBranch(DRAFT);
    await document.branches!.switchTo(DRAFT);
    add(document, "Draft's");
    await document.close("save");

    document = await opened(ana, undefined, { branch: DRAFT });
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft's"]);
    await document.close();
    const { vellum } = await appOf(ana);
    document = await vellum.checkout(URI, { branch: DRAFT, confirm: async () => true }) as VellumDocument;
    expect(document.branches!.branch).toBe(DRAFT);
    expect(titles(document)).toEqual(["Covered", "Plain"]);
  });

  it("EDOC-106 a branch the project hasn't is refused, and the document stays", async () => {
    add(document, "Mine");
    const e = await rejects(document.branches!.switchTo("nowhere"), "EDOC-106");
    expect(e.message).toBe("Branch nowhere of library was not found.");
    expect(document.branches!.branch).toBe(TRUNK);
    expect(titles(document)).toEqual(["Covered", "Plain", "Mine"]);
    expect(document.isSaveNeeded).toBe(false); // saved
    await rejects(document.branches!.merge("nowhere"), "EDOC-106");
    await commit("Still works");
    await rejects(opened(bob, "nowhere"), "EDOC-106");
    expect([...bob.inUse]).toEqual([]);
    const { engines } = await appOf(bob);
    await rejects(engines.create(`vellum://${SERVER}/new/new`, create(document.root.eClass()), { branch: DRAFT }), "EDOC-106");
  });

  it("a branch the document was on needs no server", async () => {
    await document.branches!.createBranch("third");
    await document.branches!.switchTo(await document.branches!.createBranch(DRAFT));
    await document.branches!.switchTo(TRUNK);
    expect(await document.branches!.getBranches()).toEqual([TRUNK, DRAFT, "third"]);
    ana.offline = true;
    expect(await document.branches!.getBranches()).toEqual([TRUNK, DRAFT]);
    await document.branches!.switchTo(DRAFT);
    add(document, "Offline");
    await document.save();
    await rejects(document.branches!.switchTo("third"), "EDOC-601");
    expect(document.branches!.branch).toBe(DRAFT);
    expect([...ana.inUse]).toEqual([`${SERVER}/library@${DRAFT}`]);
    await rejects(document.branches!.merge(TRUNK), "EDOC-601");
    await rejects(document.branches!.createBranch("fourth"), "EDOC-601");
    ana.offline = false;
    await document.commit("Online");
    expect(titles(await opened(bob, DRAFT))).toEqual(["Covered", "Plain", "Offline"]);
  });

  it("a read-only document switches, and can't merge", async () => {
    await draftWith("Draft");
    const reader = await (await appOf(bob)).engines.open(URI, { readOnly: true }) as VellumDocument;
    await rejects(reader.branches!.merge(DRAFT), "EDOC-402");
    await reader.branches!.switchTo(DRAFT);
    expect(titles(reader)).toEqual(["Covered", "Plain", "Draft"]);
    expect(reader.isReadOnly).toBe(true);
  });

  it("only shared documents as they are now have branches, and only when the app keeps a copy of each", async () => {
    const past = await document.history!.open((await commits())[0]);
    expect(past.branches ?? null).toBeNull();
    const { engines } = await appOf(bob);
    const local = `vellum://${SERVER}/local/local`;
    const options = { shareOnNew: false } as object;
    const alone = await engines.saveOn(await engines.open("mem:/Library.library"), local, options) as VellumDocument;
    expect(alone.branches).toBeNull();
    await alone.close();
    await rejects(engines.open(local, { branch: DRAFT }), "EDOC-106");
    await document.close();
    expect(document.branches).toBeNull();

    const without = await opened(new Browser(ana.servers), undefined, { branchCopies: undefined });
    expect(without.branches).toBeUndefined();
    await expect(opened(new Browser(ana.servers), DRAFT, { branchCopies: undefined })).rejects.toThrow("branchCopies");
  });

  it("Save As... makes a project on trunk", async () => {
    await document.branches!.switchTo(await document.branches!.createBranch(DRAFT));
    add(document, "Draft's");
    await document.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(document.branches!.branch).toBe(TRUNK);
    expect(await document.branches!.getBranches()).toEqual([TRUNK]);
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft's"]);
    expect([...ana.inUse]).toEqual([`${SERVER}/copy@${TRUNK}`]);
  });

  it("Update brings in the branch's own commits, and only those make the document out of date", async () => {
    const realtime = new MemoryRealtimeServer();
    await document.branches!.createBranch(DRAFT);
    const bobs = await (await appOf(bob, {}, { realtime })).engines.open(URI, { branch: DRAFT }) as VellumDocument;
    await settle();
    await commit("Trunk's");
    announce(realtime, server, "library");
    await settle();
    expect(bobs.isOutOfDate).toBe(false);
    await document.branches!.switchTo(DRAFT);
    await commit("Draft's");
    announce(realtime, server, "library", DRAFT);
    await settle();
    expect(bobs.isOutOfDate).toBe(true);
    await bobs.update();
    expect(titles(bobs)).toEqual(["Covered", "Plain", "Draft's"]);
    expect(bobs.isOutOfDate).toBe(false);

    await bobs.branches!.switchTo(TRUNK);
    await settle();
    await document.branches!.switchTo(TRUNK);
    await commit("Later");
    announce(realtime, server, "library");
    await settle();
    expect(bobs.isOutOfDate).toBe(true); // it watches the branch it is on now
  });

  it("history follows the branch back past where it started", async () => {
    await commit("Before");
    await draftWith("Draft");
    await commit("After");
    const comments = async () => (await commits()).map(({ comment }) => comment);
    expect((await comments()).slice(0, 2)).toEqual(["After", "Before"]);
    await document.branches!.switchTo(DRAFT);
    expect((await comments()).slice(0, 2)).toEqual(["Draft", "Before"]);
  });

  it("a merge is uncommitted, and the Commit records it", async () => {
    await draftWith("Draft");
    const draft = server.head("library", DRAFT);
    add(document, "Mine");
    await document.branches!.merge(DRAFT);
    expect((titles(document) as string[]).sort()).toEqual(["Covered", "Draft", "Mine", "Plain"]);
    expect(await document.hasPending()).toBe(true);
    expect(document.isSaveNeeded).toBe(false);
    expect(document.commandStack.canUndo()).toBe(false);
    expect(document.branches!.branch).toBe(TRUNK);
    expect(titles(await opened(bob))).toEqual(["Covered", "Plain"]);

    await document.commit("Merge");
    const [merge, before] = await commits();
    expect(merge.comment).toBe("Merge");
    expect(merge.mergedFrom).toEqual([draft]);
    expect(before.mergedFrom).toBeUndefined();
    expect((await document.history!.getChanged(merge)).length).toBeGreaterThan(0);
  });

  it("merging again brings only what is new, in either direction", async () => {
    await draftWith("Draft");
    await document.branches!.merge(DRAFT);
    await document.commit("Merge");
    set(document, books(document)[2], "title", "Changed");
    await document.commit("Change");
    await document.branches!.merge(DRAFT);
    expect(await document.hasPending()).toBe(false); // nothing new
    await document.branches!.merge(TRUNK); // its own branch
    await document.branches!.switchTo(DRAFT);
    await document.branches!.merge(TRUNK);
    expect(titles(document)).toEqual(["Covered", "Plain", "Changed"]);
    await document.commit("Back");
    expect((await commits())[0].mergedFrom).toEqual([server.head("library")]);
  });

  it("SH-09 a conflict changes nothing until it is decided", async () => {
    await conflicting();
    const e = await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    expect(e.values.count).toBe(1);
    expect(titles(document)).toEqual(["Trunk", "Plain"]);
    expect(await document.hasPending()).toBe(false);
    expect(document.conflictCount).toBe(1);
    const [conflict] = await document.conflicts();
    const [book] = books(document);
    expect(conflict.element).toBe(book);
    expect(conflict.features.map(({ mine, theirs }) => [mine, theirs])).toEqual([["Trunk", "Draft"]]);
    expect(document.objectState(book)).toBe("CONFLICT");

    set(document, books(document)[1], "title", "Edited while deciding");
    await document.resolve(new Map([[book, "KEEP_THEIRS"]]));
    expect(titles(document)).toEqual(["Draft", "Edited while deciding"]);
    expect(document.conflictCount).toBe(0);
    expect(await document.conflicts()).toEqual([]);
    await document.commit("Merge");
    expect((await commits())[0].mergedFrom).toHaveLength(1);
    expect(titles(await opened(bob))).toEqual(["Draft", "Edited while deciding"]);
  });

  it("a merge that keeps mine throughout is still committed", async () => {
    await conflicting();
    await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    await document.resolve("KEEP_MINE");
    expect(titles(document)).toEqual(["Trunk", "Plain"]);
    expect(await document.hasPending()).toBe(true); // or the next merge would ask again

    await document.close();
    document = await opened(ana);
    expect(await document.hasPending()).toBe(true); // the local copy knows
    await document.commit("Merge");
    expect(await document.hasPending()).toBe(false);
    expect((await commits())[0].mergedFrom).toHaveLength(1);
    await document.branches!.merge(DRAFT);
    expect(titles(document)).toEqual(["Trunk", "Plain"]);
  });

  it("KEEP_THEIRS takes the other branch's side of every conflict", async () => {
    await conflicting();
    await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    await document.resolve("KEEP_THEIRS");
    expect(titles(document)).toEqual(["Draft", "Plain"]);
  });

  it("a Commit, or a switch, forgets the conflicts of a merge that wasn't decided", async () => {
    await conflicting();
    await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    await commit("Something else");
    expect(document.conflictCount).toBe(0);
    expect(document.objectState(books(document)[0])).toBe("CLEAN");
    await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    await document.branches!.switchTo(DRAFT);
    expect(document.conflictCount).toBe(0);
    expect(document.objectState(books(document)[0])).toBe("CLEAN");
  });

  it("SH-09 an Update after a merge's conflicts resolves the Update's", async () => {
    await conflicting();
    await rejects(document.branches!.merge(DRAFT), "EDOC-702");
    const theirs = await opened(bob);
    set(theirs, books(theirs)[0], "title", "Theirs");
    await theirs.commit("Theirs");
    set(document, books(document)[0], "title", "Mine");
    await rejects(document.update(), "EDOC-702");
    const [conflict] = await document.conflicts();
    expect(conflict.features[0].theirs).toBe("Theirs");
    await document.resolve(new Map([[conflict.element, "KEEP_THEIRS"]]));
    expect(titles(document)).toEqual(["Theirs", "Plain"]);
  });

  it("a merge survives an Update before its Commit", async () => {
    await draftWith("Draft");
    await document.branches!.merge(DRAFT);
    const theirs = await opened(bob);
    set(theirs, theirs.root, "name", "Sales");
    await theirs.commit("Theirs");
    await rejects(document.commit("Too early"), "EDOC-703");
    await document.sync("Merge");
    expect(nameOf(document)).toBe("Sales");
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft"]);
    expect((await commits())[0].mergedFrom).toHaveLength(1);
  });

  it("EDOC-709 a third branch waits for the Commit", async () => {
    await document.branches!.createBranch("second");
    await draftWith("Draft");
    await document.branches!.switchTo("second");
    await commit("Second");
    await document.branches!.switchTo(TRUNK);
    await document.branches!.merge(DRAFT);
    await rejects(document.branches!.merge("second"), "EDOC-709");
    expect(titles(document)).toEqual(["Covered", "Plain", "Draft"]);
    await document.commit("Merge");
    await document.branches!.merge("second");
    expect((titles(document) as string[]).sort()).toEqual(["Covered", "Draft", "Plain", "Second"]);
  });

  it("SPI-05 a branch upgraded on the server is opened with its own metamodel, and one with changes isn't switched to", async () => {
    registerLibrary2();
    await document.branches!.switchTo(await document.branches!.createBranch(DRAFT));
    await document.branches!.switchTo(TRUNK);
    const rows = server.historyRows.bind(server);
    const { engines } = await appOf(ana, {
      history: () => ({
        history: async (project, branch) => rows(project, branch).map((row) => ({ ...row, metamodel: branch === DRAFT ? LIBRARY_2 : LIBRARY })),
        getChanges: (project, from, to) => server.getChanges(project, from, to),
        checkoutVersion: (project, version) => server.checkoutVersion(project, version),
      }),
    });
    await document.close();
    document = await engines.open(URI) as VellumDocument;
    await document.branches!.switchTo(DRAFT); // no changes there: checked out again
    expect(document.root.eClass().ePackage!.nsURI).toBe(LIBRARY_2);
    await document.branches!.switchTo(TRUNK);
    expect(document.root.eClass().ePackage!.nsURI).toBe(LIBRARY);
    const copies = await ana.branchCopies.get(SERVER, "library");
    expect(copies).toEqual({ [TRUNK]: { metamodel: LIBRARY }, [DRAFT]: { metamodel: LIBRARY_2 } });

    add(document, "Mine");
    await document.branches!.switchTo(DRAFT);
    ana.branchCopies.set(SERVER, "library", { ...copies, [TRUNK]: { metamodel: LIBRARY_2 } }); // as if trunk had moved on
    await rejects(document.branches!.switchTo(TRUNK), "EDOC-206");
    expect(document.branches!.branch).toBe(DRAFT);
  });
});

describe("Attachments on branches (SH-05)", () => {
  it.each(["the app", "the engine"])("each branch keeps the content it hasn't committed, kept by %s, and a merge brings committed content", async (keeper) => {
    const kept = keeper === "the app" ? {} : { content: undefined };
    const app = async (browser: Browser) => (await appOf(browser, kept, { blobs: true })).engines;
    const text = async (of: VellumDocument, title: string) => {
      const book = books(of).find((each) => each.eGet("title") === title)!;
      return (await of.attachments!.read(book.eGet("cover") as EDocumentAttachment)).text();
    };
    const attach = async (title: string, content: string) => {
      const cover = await document.attachments!.create(new TextEncoder().encode(content), "image/png", "cover.png");
      set(document, add(document, title), "cover", cover);
    };
    const uri = `vellum://${SERVER}/covers/covers`;
    const engines = await app(ana);
    document = await engines.saveOn(await engines.open("mem:/Library.library"), uri) as VellumDocument;
    await document.branches!.createBranch(DRAFT);
    await attach("Trunk's", "trunk pixels");
    await document.branches!.switchTo(DRAFT);
    await attach("Draft's", "draft pixels");
    await document.commit("Draft");
    await document.attachments!.removeUnused(); // of this branch, not of the other
    await document.branches!.switchTo(TRUNK);
    expect(await text(document, "Trunk's")).toBe("trunk pixels"); // not sent, and not lost
    await document.branches!.merge(DRAFT);
    expect(await text(document, "Draft's")).toBe("draft pixels");
    await document.commit("Merge");
    const theirs = await (await app(bob)).open(uri) as VellumDocument;
    expect(await text(theirs, "Trunk's")).toBe("trunk pixels");
    expect(await text(theirs, "Draft's")).toBe("draft pixels");
  });
});
