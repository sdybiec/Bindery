// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Checkout and Share as separate steps (05-browser.md, Vellum engine; 02-engines.md, Checkout and Share).
import { beforeAll, describe, expect, it } from "vitest";
import { type EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentException } from "@humanfactor/bindery-web";
import { copyOf, type VellumDocument } from "../src/index.ts";
import { Browser, LIBRARY, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;
const yes = async () => true;

beforeAll(registerLibrary);

function setUp() {
  const server = newServer();
  const servers = new Map([[SERVER, server]]);
  return { server, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const nameOf = (document: EDocument) => document.root.eGet(feature(document.root, "name"));

function rename(document: EDocument, name: string): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, document.root, feature(document.root, "name"), name));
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

/** A library made in Ana's browser with sharing on New off, from the XMI fixture. */
async function localOnly(ana: Browser, metamodel?: string | null) {
  const app = await ana.engines({ metamodel, vellum: { shareOnNew: false } });
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.vellum.create(URI, copyOf(source.root))) as VellumDocument;
  return { ...app, source, document };
}

function hasProject(server: ReturnType<typeof newServer>): boolean {
  try {
    server.head("library");
    return true;
  } catch {
    return false;
  }
}

describe("New with sharing off", () => {
  it("makes a project only the local workspace has, which Commit, Update and Sync refuse with EDOC-706", async () => {
    const { server, ana } = setUp();
    const { document } = await localOnly(ana);
    expect(document.isShared).toBe(false);
    expect(hasProject(server)).toBe(false);
    rename(document, "Draft");
    const refused = await rejects(document.commit("first"), "EDOC-706");
    expect(refused.message).toContain(SERVER);
    await rejects(document.update(), "EDOC-706");
    await rejects(document.sync("first"), "EDOC-706");
    expect(hasProject(server)).toBe(false);
  });

  it("keeps the local copy through Save, Close and Open, without the server's metamodel", async () => {
    const { ana } = setUp();
    const { document, engines } = await localOnly(ana, null); // the server records no metamodel for it
    rename(document, "Draft");
    await document.save();
    await document.close();
    const again = (await engines.open(URI)) as VellumDocument;
    expect(nameOf(again)).toBe("Draft");
    expect(again.isShared).toBe(false);
  });

  it("asks before replacing a local copy already there (EDOC-103)", async () => {
    const { ana } = setUp();
    const { document, vellum, engines, source } = await localOnly(ana);
    rename(document, "Kept");
    await document.save();
    await document.close();
    await rejects(vellum.create(URI, copyOf(source.root)), "EDOC-103");
    const kept = await engines.open(URI);
    expect(nameOf(kept)).toBe("Kept");
    await kept.close();
    const replaced = await vellum.create(URI, copyOf(source.root), { confirm: yes });
    expect(nameOf(replaced)).toBe(nameOf(source));
  });

  it("is overridden for one call", async () => {
    const { server, ana } = setUp();
    const app = await ana.engines({ vellum: { shareOnNew: false } });
    const source = await app.engines.open("mem:/Library.library");
    const document = (await app.vellum.create(URI, copyOf(source.root), { shareOnNew: true })) as VellumDocument;
    expect(document.isShared).toBe(true);
    expect(hasProject(server)).toBe(true);
  });
});

describe("Share", () => {
  it("publishes a local-only document, saved first, as the project's first version", async () => {
    const { server, ana, bob } = setUp();
    const { document } = await localOnly(ana);
    rename(document, "Published");
    await document.share();
    expect(document.isShared).toBe(true);
    expect(server.metamodelOf("library")).toBe(LIBRARY);
    expect(document.isSaveNeeded).toBe(false);
    expect(await document.hasPending()).toBe(false);
    expect(hasProject(server)).toBe(true);
    rename(document, "Edited after sharing");
    await document.commit("second");
    const theirs = await (await bob.engines()).engines.open(URI);
    expect(nameOf(theirs)).toBe("Edited after sharing");
  });

  it("asks (EDOC-103) when the server already has the project, then commits the document as its next version", async () => {
    const { server, ana, bob } = setUp();
    const bobs = await bob.engines();
    const source = await bobs.engines.open("mem:/Library.library");
    await bobs.vellum.create(URI, copyOf(source.root));
    const first = server.head("library");
    const { document: draft, engines } = await localOnly(ana);
    rename(draft, "Ana's");
    await rejects(draft.share(), "EDOC-103");
    expect(draft.isShared).toBe(false);
    expect(server.head("library")).toBe(first);
    await draft.close();
    const document = (await engines.open(URI)) as VellumDocument; // the local copy kept the document as saved
    expect(nameOf(document)).toBe("Ana's");
    expect(document.isShared).toBe(false);
    await document.share({ confirm: yes });
    expect(document.isShared).toBe(true);
    expect(server.head("library")).not.toBe(first);
    expect(nameOf(document)).toBe("Ana's");
    const theirs = await (await bob.engines({ vellum: { checkoutOnOpen: true } })).vellum.checkout(URI, { confirm: yes });
    expect(nameOf(theirs)).toBe("Ana's");
  });
});

describe("Checkout", () => {
  it("with checking out on Open off, Open of a model with no local copy fails with EDOC-108, and Checkout checks it out", async () => {
    const { ana, bob } = setUp();
    const bobs = await bob.engines();
    const source = await bobs.engines.open("mem:/Library.library");
    const theirs = await bobs.vellum.create(URI, copyOf(source.root));
    rename(theirs, "Bob's");
    await theirs.commit("named");
    const app = await ana.engines({ vellum: { checkoutOnOpen: false } });
    const refused = await rejects(app.engines.open(URI), "EDOC-108");
    expect(refused.message).toContain("library");
    const document = await app.vellum.checkout(URI);
    expect(nameOf(document)).toBe("Bob's");
    rename(document, "Ana's draft");
    await document.save();
    await document.close();
    const resumed = await app.engines.open(URI);
    expect(nameOf(resumed)).toBe("Ana's draft");
  });

  it("is overridden for one call", async () => {
    const { ana, bob } = setUp();
    const bobs = await bob.engines();
    const source = await bobs.engines.open("mem:/Library.library");
    await bobs.vellum.create(URI, copyOf(source.root));
    const app = await ana.engines({ vellum: { checkoutOnOpen: false } });
    const document = await app.vellum.open(URI, { checkoutOnOpen: true } as never);
    expect(nameOf(document)).toBe(nameOf(source));
  });

  it("asks before replacing a local copy and its saved changes (EDOC-103)", async () => {
    const { ana, bob } = setUp();
    const bobs = await bob.engines();
    const source = await bobs.engines.open("mem:/Library.library");
    await bobs.vellum.create(URI, copyOf(source.root));
    const app = await ana.engines();
    const mine = await app.engines.open(URI);
    rename(mine, "Saved, not committed");
    await mine.save();
    await mine.close();
    await rejects(app.vellum.checkout(URI), "EDOC-103");
    const kept = await app.engines.open(URI);
    expect(nameOf(kept)).toBe("Saved, not committed");
    await kept.close();
    const fresh = (await app.vellum.checkout(URI, { confirm: yes })) as VellumDocument;
    expect(nameOf(fresh)).toBe(nameOf(source));
    expect(await fresh.hasPending()).toBe(false);
  });
});
