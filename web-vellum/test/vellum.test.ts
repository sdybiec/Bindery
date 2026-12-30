// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The browser Vellum engine (05-browser.md, Vellum engine) against Vellum's real engine and an in-memory server.
import { beforeAll, describe, expect, it } from "vitest";
import { type EObject, URI as SapwoodURI } from "@emf-sapwood/core";

const createURI = (uri: string) => SapwoodURI.createURI(uri);
import { SetCommand } from "@emf-sapwood/edit";
import { UnavailableError } from "@emf-vellum/client";
import { type EDocument, EDocumentException } from "@humanfactor/bindery-web";
import type { VellumDocument } from "../src/index.ts";
import { Browser, fixture, LIBRARY, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

function setUp() {
  const servers = new Map([[SERVER, newServer()]]);
  return { servers, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

/** Shares the library fixture as the `library` project, from Ana's browser, through Save On... (New). */
async function shared(ana: Browser) {
  const app = await ana.engines();
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  return { ...app, source, document };
}

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const nameOf = (document: EDocument) => document.root.eGet(feature(document.root, "name"));
const books = (document: EDocument) => (document.root.eGet(feature(document.root, "books")) as { toArray(): EObject[] }).toArray();
const titleOf = (book: EObject) => book.eGet(feature(book, "title"));

function rename(document: EDocument, name: string): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, document.root, feature(document.root, "name"), name));
}

function retitle(document: EDocument, at: number, title: string): void {
  const book = books(document)[at];
  document.commandStack.execute(new SetCommand(document.editingDomain, book, feature(book, "title"), title));
}

async function rejects(promise: Promise<unknown>, code: string): Promise<EDocumentException> {
  try {
    await promise;
  } catch (e) {
    expect(e).toBeInstanceOf(EDocumentException);
    expect((e as EDocumentException).code).toBe(code);
    return e as EDocumentException;
  }
  throw new Error(`expected ${code}`);
}

describe("VellumDocumentEngine", () => {
  it("WEB-03 New shares the project, and Save On... back to XMI writes the file as it was", async () => {
    const { ana, bob, servers } = setUp();
    const { document } = await shared(ana);
    expect(servers.get(SERVER)!.projectIds()).toEqual(["library"]);
    expect(document.displayName).toBe("library");
    expect(document.isSaveNeeded).toBe(false);

    const app = await bob.engines();
    const opened = await app.engines.open(URI);
    expect(nameOf(opened)).toBe("Interop");
    expect(books(opened).map(titleOf)).toEqual(["Covered", "Plain"]);
    await app.engines.saveOn(opened, "mem:/Copy.library", { confirm: async () => true }); // EDOC-801: history stays
    const copy = new TextDecoder().decode((await app.memory.read(createURI("mem:/Copy.library"))).contents);
    expect(copy).toBe(new TextDecoder().decode(fixture("Library.library")));
  });

  it("SH-04 Save keeps edits pending in the workspace, and Close with Discard keeps only what was saved", async () => {
    const { ana, servers } = setUp();
    const { document, engines } = await shared(ana);
    rename(document, "Saved");
    expect(document.isSaveNeeded).toBe(true);
    await document.save();
    expect(document.isSaveNeeded).toBe(false);
    expect(await document.hasPending()).toBe(true);
    rename(document, "Not saved");
    await document.close("discard");

    const reopened = (await engines.open(URI)) as VellumDocument;
    expect(nameOf(reopened)).toBe("Saved");
    expect(await reopened.hasPending()).toBe(true);
    const head = JSON.stringify(servers.get(SERVER)!.state("library"));
    expect(head).toContain("Interop");
    expect(head).not.toContain("Saved");
  });

  it("SH-04 Commit sends the saved and unsaved edits, and Update brings them to another user", async () => {
    const { ana, bob } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    rename(document, "Committed");
    await document.commit("Renamed the library");
    expect(document.isSaveNeeded).toBe(false);
    expect(await document.hasPending()).toBe(false);

    await theirs.update();
    expect(nameOf(theirs)).toBe("Committed");
    expect(theirs.conflictCount).toBe(0);
  });

  it("SH-04 Sync merges another user's change to a different element, then commits", async () => {
    const { ana, bob, servers } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    retitle(theirs, 1, "Bob's title");
    await theirs.commit("Bob");
    rename(document, "Ana's name");
    await document.sync("Ana");
    expect(titleOf(books(document)[1])).toBe("Bob's title");
    const head = JSON.stringify(servers.get(SERVER)!.state("library"));
    expect(head).toContain("Ana's name");
    expect(head).toContain("Bob's title");
  });

  it("EDOC-703 Commit on a stale base fails; Update first", async () => {
    const { ana, bob } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    retitle(theirs, 1, "Bob's title");
    await theirs.commit("Bob");
    rename(document, "Ana's name");
    await rejects(document.commit("Ana"), "EDOC-703");
    expect(nameOf(document)).toBe("Ana's name");
  });

  it("SH-09 EDOC-702 a conflicting Update leaves the model as it was; Resolve keeps theirs", async () => {
    const { ana, bob } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    retitle(theirs, 0, "Bob's title");
    await theirs.commit("Bob");
    retitle(document, 0, "Ana's title");
    const error = await rejects(document.update(), "EDOC-702");
    expect(error.message).toBe("Update found 1 conflict in library.");
    expect(document.conflictCount).toBe(1);
    expect(titleOf(books(document)[0])).toBe("Ana's title");

    await document.resolve("KEEP_THEIRS");
    expect(document.conflictCount).toBe(0);
    expect(titleOf(books(document)[0])).toBe("Bob's title");
    expect(document.commandStack.canUndo()).toBe(false);
  });

  it("SH-09 Resolve keeping mine, then Commit, sends mine", async () => {
    const { ana, bob, servers } = setUp();
    const { document } = await shared(ana);
    const theirs = (await (await bob.engines()).engines.open(URI)) as VellumDocument;
    retitle(theirs, 0, "Bob's title");
    await theirs.commit("Bob");
    retitle(document, 0, "Ana's title");
    await rejects(document.sync("Ana"), "EDOC-702");
    await document.resolve("KEEP_MINE");
    expect(titleOf(books(document)[0])).toBe("Ana's title");
    await document.commit("Ana");
    const head = JSON.stringify(servers.get(SERVER)!.state("library"));
    expect(head).toContain("Ana's title");
    expect(head).not.toContain("Bob's title");
  });

  it("EDOC-201 New and Save As... record the project's metamodel, so another browser can open it", async () => {
    const { ana, servers } = setUp();
    const { document } = await shared(ana);
    expect(servers.get(SERVER)!.metamodelOf("library")).toBe(LIBRARY);
    await document.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(servers.get(SERVER)!.metamodelOf("copy")).toBe(LIBRARY);
  });

  it("Save As... shares a copy as a new project on the same server; another server's URI fails with EDOC-102", async () => {
    const { ana, servers } = setUp();
    const { document, engines } = await shared(ana);
    rename(document, "Copied");
    await rejects(document.saveAs(`vellum://other.example.com/copy/copy`), "EDOC-102");
    await document.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(document.uri).toBe(`vellum://${SERVER}/copy/copy`);
    expect(nameOf(document)).toBe("Copied");
    expect(document.isSaveNeeded).toBe(false);
    expect(engines.getOpen(`vellum://${SERVER}/copy/copy`)).toBe(document);
    expect(JSON.stringify(servers.get(SERVER)!.state("copy"))).toContain("Copied");
    expect(JSON.stringify(servers.get(SERVER)!.state("library"))).not.toContain("Copied");
  });

  it("EDOC-103 New onto a project the server already has", async () => {
    const { ana, bob } = setUp();
    const { source } = await shared(ana);
    const app = await bob.engines();
    await rejects(app.engines.saveOn(await app.engines.open("mem:/Library.library"), URI), "EDOC-103");
    void source;
  });

  it("EDOC-101, EDOC-102, EDOC-201 and EDOC-601 on Open", async () => {
    const { ana } = setUp();
    const { engines } = await ana.engines();
    await rejects(engines.open(`vellum://${SERVER}/missing/missing`), "EDOC-101");
    await rejects(engines.open(`vellum://${SERVER}/library/other`), "EDOC-101");
    await rejects(engines.open(`vellum://${SERVER}`), "EDOC-102");
    await rejects(engines.open(`vellum://offline.example.com/library/library`), "EDOC-601");
    const unknown = await ana.engines({ metamodel: "http://bindery.test/unknown/1.0.0" });
    const error = await rejects(unknown.engines.open(URI), "EDOC-201");
    expect(error.values.nsUri).toBe("http://bindery.test/unknown/1.0.0");
  });

  it("EDOC-604 a project closed for maintenance refuses Commit, says why, and keeps the changes", async () => {
    const { ana, servers } = setUp();
    const { document } = await shared(ana);
    rename(document, "Mine");
    const server = servers.get(SERVER)!;
    const commit = server.commit;
    const closed = (inMessage: string, reason?: string) => {
      const message = `project library is closed for maintenance${inMessage}. Nothing was changed; your edits are kept, try again later.`;
      server.commit = async () => {
        throw new UnavailableError(message, 503, undefined, undefined, "maintenance", reason);
      };
    };
    closed(" (Upgrading (about an hour). Back at 5 pm.)");
    const error = await rejects(document.commit("Mine"), "EDOC-604");
    expect(error.message).toBe(
      `${SERVER} isn't accepting changes to library right now: Upgrading (about an hour). Back at 5 pm.`,
    );
    closed(", reworded", "Upgrading (about an hour).\nBack at 5 pm."); // a server from Vellum 1.10.0 on sends it as a field
    const reworded = await rejects(document.commit("Mine"), "EDOC-604");
    expect(reworded.message).toBe(
      `${SERVER} isn't accepting changes to library right now: Upgrading (about an hour).\nBack at 5 pm.`,
    );
    closed("");
    const unexplained = await rejects(document.commit("Mine"), "EDOC-604");
    expect(unexplained.message).toContain("right now: the project is closed for maintenance.");
    server.commit = commit;
    await document.commit("Mine");
    expect(JSON.stringify(server.state("library"))).toContain("Mine");
  });

  it("EDOC-402 a read-only document can't be saved or committed", async () => {
    const { ana, bob } = setUp();
    await shared(ana);
    const opened = (await (await bob.engines()).engines.open(URI, { readOnly: true })) as VellumDocument;
    expect(opened.isReadOnly).toBe(true);
    await rejects(opened.commit("no"), "EDOC-402");
    await rejects(opened.update(), "EDOC-402");
  });

  it("WEB-05 Undo works on Vellum documents, and undoing to the save point leaves nothing to save", async () => {
    const { ana } = setUp();
    const { document } = await shared(ana);
    rename(document, "Changed");
    document.commandStack.undo();
    expect(nameOf(document)).toBe("Interop");
    expect(document.isSaveNeeded).toBe(false);
  });
});
