// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Removing unused attachment content of browser Vellum documents (FS-04, SH-05; 02-engines.md, Attachments, Removing
// unused content; 05-browser.md, Vellum engine, Attachments), against EMFStore-NG's real engine and an in-memory server.
import { beforeAll, describe, expect, it } from "vitest";
import type { EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentAttachment } from "@humanfactor/bindery-web";
import type { VellumDocument } from "../src/index.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";
import { COVER, COVER_DIGEST, LOG_DIGEST } from "../../web/test/fixtures.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;
const PHOTO = new TextEncoder().encode("a photo, honestly");

beforeAll(registerLibrary);

function setUp() {
  const servers = new Map([[SERVER, newServer()]]);
  return { servers, blobs: servers.get(SERVER)!.blobs, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

async function shared(browser: Browser) {
  const app = await browser.engines({ blobs: true });
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  return { ...app, document };
}

const book = (document: EDocument, at = 0): EObject => (document.root.eGet("books") as { toArray(): EObject[] }).toArray()[at];

function setCover(document: EDocument, value: EDocumentAttachment | null, at = 0): void {
  const target = book(document, at);
  document.commandStack.execute(
    new SetCommand(document.editingDomain, target, target.eClass().getEStructuralFeature("cover")!, value),
  );
}

function namedOnServer(servers: Map<string, ReturnType<typeof newServer>>): string[] {
  const head = servers.get(SERVER)!.state("library") as { elements: { id: string; attributes: Record<string, { v: unknown }> }[] };
  return head.elements.filter((e) => e.id.startsWith("file:")).map((e) => String(e.attributes.blobHash.v)).sort();
}

describe("Removing unused attachment content of Vellum documents in the browser", () => {
  it("FS-04 removes the File nodes of content no value uses as a change the next Commit sends, and empties undo", async () => {
    const { ana, bob, servers } = setUp();
    const { document } = await shared(ana);
    expect(document.attachments!.canRemoveUnused()).toBe(true);
    setCover(document, null); // COVER's only use
    await document.save();
    expect(await document.hasPending()).toBe(true);
    await document.commit("No cover");
    expect(namedOnServer(servers)).toContain(COVER_DIGEST); // Save and Commit delete nothing
    const content = ana.content(SERVER, "library");
    expect(await content.cache.has(COVER_DIGEST)).toBe(true);

    setCover(document, null, 1);
    await document.save(); // something on the stack, to see it emptied
    expect(document.commandStack.canUndo()).toBe(true);
    const removed = await document.attachments!.removeUnused();
    expect(removed).toEqual({ count: 1, bytes: COVER.byteLength });
    expect(document.commandStack.canUndo()).toBe(false);
    expect(document.isSaveNeeded).toBe(false);
    expect(await content.cache.has(COVER_DIGEST)).toBe(false);
    expect(await content.cache.has(LOG_DIGEST)).toBe(true); // still used: kept
    expect(await document.hasPending()).toBe(true); // the removal waits for Commit
    expect(namedOnServer(servers)).toContain(COVER_DIGEST);

    await document.commit("Remove unused attachments");
    expect(namedOnServer(servers)).toEqual([LOG_DIGEST]);
    // Another user reads what's still used.
    const opened = await (await bob.engines({ blobs: true })).engines.open(URI);
    expect(opened.attachments!.canRemoveUnused()).toBe(true);
  });

  it("FS-04 content saved but never sent and no longer used is dropped from the device, and Commit uploads nothing", async () => {
    const { ana, blobs } = setUp();
    const { document } = await shared(ana);
    const photo = await document.attachments!.create(PHOTO, "image/jpeg", "photo.jpg");
    setCover(document, photo, 1);
    await document.save();
    setCover(document, null, 1);
    await document.save();
    const content = ana.content(SERVER, "library");
    expect(await content.pending.has(photo.digest)).toBe(true);

    const removed = await document.attachments!.removeUnused();
    expect(removed).toEqual({ count: 1, bytes: PHOTO.byteLength });
    expect(await content.pending.has(photo.digest)).toBe(false);
    const uploads = blobs.uploads;
    await document.commit("Nothing new");
    expect(blobs.uploads).toBe(uploads);
    expect(blobs.has(photo.digest)).toBe(false);
  });

  it("FS-04 with every content in use it removes nothing and leaves nothing to commit", async () => {
    const { ana, servers } = setUp();
    const { document } = await shared(ana);
    expect(await document.hasPending()).toBe(false);
    expect(await document.attachments!.removeUnused()).toEqual({ count: 0, bytes: 0 });
    expect(await document.hasPending()).toBe(false);
    expect(namedOnServer(servers)).toEqual([COVER_DIGEST, LOG_DIGEST].sort());
  });

  it("FS-04 refuses a document with unsaved changes, a read-only one, and a closed one, and removes nothing", async () => {
    const { ana, bob, servers } = setUp();
    const { document } = await shared(ana);
    setCover(document, null);
    await expect(document.attachments!.removeUnused()).rejects.toThrow(/unsaved changes/);
    expect(document.commandStack.canUndo()).toBe(true);

    const readOnly = await (await bob.engines({ blobs: true })).engines.open(URI, { readOnly: true });
    await expect(readOnly.attachments!.removeUnused()).rejects.toThrow(/read-only/);

    await document.save();
    const attachments = document.attachments!;
    await document.close();
    await expect(attachments.removeUnused()).rejects.toThrow(/closed/);
    expect(namedOnServer(servers)).toEqual([COVER_DIGEST, LOG_DIGEST].sort());
  });
});
