// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Documents across a model upgrade on the server (05-browser.md, Vellum engine, Model upgrades). The library's second
// version calls a book's title its heading, so a copy read with the wrong version shows books without one.
import { beforeAll, beforeEach, describe, expect, it } from "vitest";
import type { EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import type { MemoryVellumServer } from "@emf-vellum/testkit";
import { type EDocument, type EDocumentDiagnostic, EDocumentException } from "@humanfactor/bindery-web";
import type { VellumDocument, VellumLocalMetamodels } from "../src/index.ts";
import { Browser, LIBRARY, LIBRARY_2, newServer, registerLibrary2 } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;
const COPY = "mem:/Copy.library";

beforeAll(registerLibrary2);

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;
const books = (document: EDocument) => (document.root.eGet(feature(document.root, "books")) as { toArray(): EObject[] }).toArray();
const valuesOf = (document: EDocument, name: string) => books(document).map((book) => book.eGet(feature(book, name)));
const versionOf = (document: EDocument) => document.root.eClass().ePackage!.nsURI;

function set(document: EDocument, object: EObject, name: string, value: unknown): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, object, feature(object, name), value));
}

async function rejects(promise: Promise<unknown>, code: string): Promise<EDocumentException> {
  const error = await promise.then(() => null, (e: unknown) => e);
  expect(error).toBeInstanceOf(EDocumentException);
  expect((error as EDocumentException).code).toBe(code);
  return error as EDocumentException;
}

/** What an app keeps in the browser for the engine, across page loads. */
class Kept implements VellumLocalMetamodels {
  readonly map = new Map<string, string>();
  get(server: string, project: string): string | undefined {
    return this.map.get(`${server}/${project}`);
  }
  set(server: string, project: string, nsUri: string | null): void {
    if (nsUri === null) this.map.delete(`${server}/${project}`);
    else this.map.set(`${server}/${project}`, nsUri);
  }
}

describe("a Vellum document across a model upgrade", () => {
  let server: MemoryVellumServer;
  let ana: Browser;
  let copyMetamodels: Kept;
  let recorded: string;
  let offline: boolean;
  /** What the history rows say of a version's metamodel: the server's record, unless a test changes it. */
  let metamodelOf: (record: string | undefined) => string | undefined;
  /** What the history rows say of each version besides, where a test needs a server that stores versions otherwise. */
  let stored: { operations?: number; hasSnapshot?: boolean };

  beforeEach(() => {
    server = newServer();
    ana = new Browser(new Map([[SERVER, server]]), "ana");
    copyMetamodels = new Kept();
    recorded = LIBRARY;
    offline = false;
    metamodelOf = (record) => record;
    stored = {};
  });

  /** The app after a page load: a new engine, over what the browser kept. */
  const app = () =>
    ana.engines({
      vellum: {
        copyMetamodels,
        metamodel: () => {
          if (offline) throw Object.assign(new Error("offline"), { name: "NetworkError" });
          return recorded;
        },
        history: () => ({
          history: async (project, branch) =>
            server.historyRows(project, branch).map((row) => ({
              ...row,
              metamodel: metamodelOf(row.metamodel),
              // A Vellum server stores an upgrade whole, and says so; the in-memory one says it only of a first version.
              hasSnapshot: row.hasSnapshot || row.message?.startsWith("migrate to ") === true,
              ...stored,
            })),
          getChanges: (project, from, to) => server.getChanges(project, from, to),
          checkoutVersion: (project, version) => server.checkoutVersion(project, version),
        }),
      },
    });
  const load = async () => (await app()).engines;

  const share = async () => {
    const engines = await load();
    return (await engines.saveOn(await engines.open("mem:/Library.library"), URI)) as VellumDocument;
  };

  /** Upgrades the project as an operator does. */
  const upgrade = () => {
    server.upgrade("library", LIBRARY_2, JSON.parse(JSON.stringify(server.state("library")).replaceAll('"title"', '"heading"')));
    recorded = LIBRARY_2;
  };

  it("SPI-05 a copy without uncommitted changes is checked out again at the new version", async () => {
    await (await share()).close();
    upgrade();

    const document = (await (await load()).open(URI)) as VellumDocument;
    expect(versionOf(document)).toBe(LIBRARY_2);
    expect(valuesOf(document, "heading")).toEqual(["Covered", "Plain"]);
    expect(document.isReadOnly).toBe(false);
    expect(document.isUpgradeNeeded).toBe(false);
    set(document, books(document)[0], "heading", "Renamed");
    await document.commit("Rename");
    expect(JSON.stringify(server.state("library"))).toContain("Renamed");
  });

  it("EDOC-206 a copy with uncommitted changes opens read-only at its own version, after asking", async () => {
    const before = await share();
    set(before, books(before)[0], "title", "Mine");
    await before.close("save");
    upgrade();

    const { engines, vellum } = await app();
    const refused = await rejects(engines.open(URI), "EDOC-206");
    expect(refused.message).toBe("Your uncommitted changes to library can't move to version 2.0.0 of its metamodel: " +
      "changes can't be moved to a new version in the browser.");
    await rejects(engines.open(URI, { confirm: async () => false }), "EDOC-206");

    const asked: EDocumentDiagnostic[] = [];
    const document = (await engines.open(URI, { confirm: async (d) => asked.push(d) > 0 })) as VellumDocument;
    expect(asked.map((each) => each.error.code)).toEqual(["EDOC-206"]);
    expect(versionOf(document)).toBe(LIBRARY);
    expect(valuesOf(document, "title")).toEqual(["Mine", "Plain"]);
    expect(document.isReadOnly).toBe(true);
    expect(document.isUpgradeNeeded).toBe(true);
    expect(await document.hasPending()).toBe(true);
    await rejects(document.commit("Mine"), "EDOC-402");

    const copy = await engines.saveOn(document, COPY, { confirm: async () => true });
    expect(valuesOf(copy, "title")).toEqual(["Mine", "Plain"]);
    await document.close();
    const again = await engines.open(URI, { readOnly: true }); // asks nothing
    expect(valuesOf(again, "title")).toEqual(["Mine", "Plain"]);
    await again.close();

    const fresh = (await vellum.checkout(URI, { confirm: async () => true })) as VellumDocument;
    expect(valuesOf(fresh, "heading")).toEqual(["Covered", "Plain"]);
    expect(await fresh.hasPending()).toBe(false);
  });

  it("EDOC-206 Save As... keeps the changes in a new project at the old version, which can be edited", async () => {
    const before = await share();
    set(before, books(before)[0], "title", "Mine");
    await before.close("save");
    upgrade();
    const document = (await (await load()).open(URI, { confirm: async () => true })) as VellumDocument;

    await document.saveAs(`vellum://${SERVER}/mine/mine`);
    expect(document.isReadOnly).toBe(false);
    expect(document.isUpgradeNeeded).toBe(false);
    expect(valuesOf(document, "title")).toEqual(["Mine", "Plain"]);
    set(document, books(document)[1], "title", "Also mine");
    await document.commit("Mine");
    expect(JSON.stringify(server.state("mine"))).toContain("Also mine");
    expect(JSON.stringify(server.state("library"))).not.toContain("Mine");
  });

  it("EDOC-201 a copy whose own version isn't installed is kept, and so is one when the new version isn't", async () => {
    const before = await share();
    await before.close();
    upgrade();
    recorded = "http://bindery.test/interop/library/3.0.0";
    const missing = await rejects((await load()).open(URI), "EDOC-201");
    expect(missing.values.nsUri).toBe(recorded);
    recorded = LIBRARY;
    copyMetamodels.set(SERVER, "library", LIBRARY);
    expect(valuesOf(await (await load()).open(URI), "title")).toEqual(["Covered", "Plain"]); // the copy is still there
  });

  it("SPI-05 a copy whose version wasn't recorded is checked against the server", async () => {
    await (await share()).close();
    copyMetamodels.map.clear();
    const same = await (await load()).open(URI);
    expect(valuesOf(same, "title")).toEqual(["Covered", "Plain"]);
    expect(copyMetamodels.get(SERVER, "library")).toBe(LIBRARY);
    await same.close();

    copyMetamodels.map.clear();
    upgrade();
    expect(valuesOf(await (await load()).open(URI), "heading")).toEqual(["Covered", "Plain"]);
    expect(copyMetamodels.get(SERVER, "library")).toBe(LIBRARY_2);
  });

  it("EDOC-301 a copy with changes whose version wasn't recorded isn't read with the new one", async () => {
    const before = await share();
    set(before, books(before)[0], "title", "Mine");
    await before.close("save");
    copyMetamodels.map.clear();
    upgrade();
    const error = await rejects((await load()).open(URI), "EDOC-301");
    expect(error.message).toContain("your changes are kept");
    copyMetamodels.set(SERVER, "library", LIBRARY);
    expect(valuesOf(await (await load()).open(URI, { readOnly: true }), "title")).toEqual(["Mine", "Plain"]);
  });

  it("EDOC-301 Update of a document open across the upgrade says to open it again", async () => {
    const document = await share();
    upgrade();
    const error = await rejects(document.update(), "EDOC-301");
    expect(error.message).toContain("open it again");
    expect(document.isReadOnly).toBe(true);
    await rejects(document.commit("Again"), "EDOC-301");
    await rejects(document.sync("Again"), "EDOC-301");
    await document.close();
    expect(valuesOf(await (await load()).open(URI), "heading")).toEqual(["Covered", "Plain"]);
  });

  it("EDOC-301 Update with uncommitted changes keeps them, and the next Open shows them", async () => {
    const document = await share();
    set(document, books(document)[0], "title", "Mine");
    upgrade();
    await rejects(document.commit("Mine"), "EDOC-703");
    const error = await rejects(document.sync("Mine"), "EDOC-301");
    expect(error.message).toContain("your changes are kept");
    await document.close();
    const again = (await (await load()).open(URI, { confirm: async () => true })) as VellumDocument;
    expect(valuesOf(again, "title")).toEqual(["Mine", "Plain"]);
    expect(again.isUpgradeNeeded).toBe(true);
  });

  it("SPI-05 a copy never shared isn't taken for one from before an upgrade", async () => {
    const { engines } = await app();
    const mine = await engines.saveOn(await engines.open("mem:/Library.library"), URI, { shareOnNew: false } as never);
    set(mine, books(mine)[0], "title", "Mine");
    await mine.close("save");
    const bob = (await new Browser(new Map([[SERVER, server]]), "bob").engines()).engines;
    await bob.saveOn(await bob.open("mem:/Library.library"), URI); // another project of the same name
    // After a page load, without localMetamodels, the engine no longer knows the copy was never shared.
    expect(valuesOf(await (await load()).open(URI), "title")).toEqual(["Mine", "Plain"]);
  });

  it("OFF-01 a copy opens without the server when its version was recorded", async () => {
    const before = await share();
    set(before, books(before)[0], "title", "Mine");
    await before.close("save");
    offline = true;
    const document = (await (await load()).open(URI)) as VellumDocument;
    expect(valuesOf(document, "title")).toEqual(["Mine", "Plain"]);
    expect(document.isReadOnly).toBe(false);
    await document.close();
    copyMetamodels.map.clear();
    await rejects((await load()).open(URI), "EDOC-601");
  });

  /** The library after a commit, an upgrade and another commit, opened by the new app: four versions. */
  const upgraded = async () => {
    const before = await share();
    set(before, books(before)[0], "title", "Before");
    await before.commit("Before");
    await before.close();
    upgrade();
    const document = (await (await load()).open(URI)) as VellumDocument;
    set(document, books(document)[0], "heading", "After");
    await document.commit("After");
    const [after, upgrading, renamed, first] = await document.history!.getCommits();
    return { document, history: document.history!, after, upgrading, renamed, first };
  };

  it("ON-06 a version from before the upgrade opens with its own metamodel", async () => {
    const { document, history, upgrading, renamed, first } = await upgraded();
    const past = await history.open(renamed);
    expect(versionOf(past)).toBe(LIBRARY);
    expect(valuesOf(past, "title")).toEqual(["Before", "Plain"]);
    expect(valuesOf(await history.open(first), "title")).toEqual(["Covered", "Plain"]);
    expect(valuesOf(await history.open(upgrading), "heading")).toEqual(["Before", "Plain"]);

    expect(history.getCounterpart(books(document)[0], past)).toBe(books(past)[0]);
    // Its own history stops there, and reads earlier versions with the same metamodel.
    expect((await past.history!.getCommits()).map((commit) => commit.id)).toEqual([renamed.id, first.id]);
    expect(valuesOf(await past.history!.open(first), "title")).toEqual(["Covered", "Plain"]);
  });

  it("EDOC-201 a version from before the upgrade isn't opened when the app doesn't have its metamodel", async () => {
    const { document, history, first } = await upgraded();
    const older = "http://bindery.test/interop/library/0.9.0";
    metamodelOf = (record) => (record === LIBRARY ? older : record);
    expect((await rejects(history.open(first), "EDOC-201")).message).toContain(older);
    expect(valuesOf(document, "heading")).toEqual(["After", "Plain"]);
  });

  it("EDOC-301 a version with no recorded metamodel isn't opened across an upgrade", async () => {
    const { history, after, upgrading, renamed, first } = await upgraded();
    const past = await history.open(renamed);
    metamodelOf = () => undefined;
    // Between two versions from before the upgrade nothing changed, so the past version's own metamodel is right.
    expect(valuesOf(await past.history!.open(first), "title")).toEqual(["Covered", "Plain"]);
    for (const commit of [renamed, first]) {
      expect((await rejects(history.open(commit), "EDOC-301")).message).toContain("the server didn't record");
    }
    // From the upgrade on, the document's metamodel is the right one.
    expect(valuesOf(await history.open(upgrading), "heading")).toEqual(["Before", "Plain"]);
    expect(valuesOf(await history.open(after), "heading")).toEqual(["After", "Plain"]);
  });

  it("ON-06 a version with no recorded metamodel opens when the project was never upgraded", async () => {
    metamodelOf = () => undefined;
    const document = await share();
    set(document, books(document)[0], "title", "Later");
    await document.commit("Later");
    const [, first] = await document.history!.getCommits();
    // A commit stored whole isn't an upgrade, nor is one without operations.
    for (const each of [{}, { hasSnapshot: true }, { operations: 0, hasSnapshot: false }]) {
      stored = each;
      expect(valuesOf(await document.history!.open(first), "title")).toEqual(["Covered", "Plain"]);
    }
  });
});
