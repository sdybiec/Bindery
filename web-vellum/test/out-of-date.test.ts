// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Change notification in the browser (05-browser.md, Vellum engine, Change notification).
import { beforeAll, describe, expect, it } from "vitest";
import type { EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import type { EDocument } from "@humanfactor/bindery-web";
import { MemoryRealtimeServer } from "@emf-vellum/testkit";
import type { VellumDocument } from "../src/index.ts";
import { announce, Browser, newServer, registerLibrary, settle } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

const feature = (object: EObject, name: string) => object.eClass().getEStructuralFeature(name)!;

function rename(document: EDocument, name: string): void {
  document.commandStack.execute(new SetCommand(document.editingDomain, document.root, feature(document.root, "name"), name));
}

async function setUp() {
  const backend = newServer();
  const realtime = new MemoryRealtimeServer();
  const servers = new Map([[SERVER, backend]]);
  const ana = await new Browser(servers, "ana").engines({ realtime });
  const bob = await new Browser(servers, "bob").engines({ realtime });
  const source = await ana.engines.open("mem:/Library.library");
  const mine = (await ana.engines.saveOn(source, URI)) as VellumDocument;
  const theirs = (await bob.engines.open(URI)) as VellumDocument;
  await settle();
  return { backend, realtime, mine, theirs };
}

describe("change notification", () => {
  it("another user's commit makes the document out of date until Update brings it in", async () => {
    const { backend, realtime, mine, theirs } = await setUp();
    let heard = 0;
    theirs.addListener({ serverChanged: () => heard++ });
    expect(theirs.isOutOfDate).toBe(false);

    rename(mine, "Ana's name");
    await mine.commit("Ana");
    announce(realtime, backend, "library");
    await settle();
    expect(theirs.isOutOfDate).toBe(true);
    expect(heard).toBe(1);
    expect(theirs.root.eGet(feature(theirs.root, "name"))).toBe("Interop"); // nothing changes by itself

    await theirs.update();
    expect(theirs.isOutOfDate).toBe(false);
    expect(heard).toBe(2);
    expect(theirs.root.eGet(feature(theirs.root, "name"))).toBe("Ana's name");
  });

  it("the document's own Commit doesn't make it out of date", async () => {
    const { backend, realtime, mine } = await setUp();
    let heard = 0;
    mine.addListener({ serverChanged: () => heard++ });
    rename(mine, "Ana's name");
    await mine.commit("Ana");
    announce(realtime, backend, "library");
    await settle();
    expect(mine.isOutOfDate).toBe(false);
    expect(heard).toBe(0);
  });

  it("Close stops watching", async () => {
    const { realtime, theirs } = await setUp();
    expect(realtime.openStreams("library")).toBe(2);
    await theirs.close();
    expect(realtime.openStreams("library")).toBe(1);
  });
});
