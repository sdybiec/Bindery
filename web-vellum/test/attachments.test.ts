// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Attachment content of browser Vellum documents (SH-05; 05-browser.md, Vellum engine, Attachments), against
// Vellum's real engine and an in-memory server with its blob store.
import { beforeAll, describe, expect, it } from "vitest";
import type { EObject } from "@emf-sapwood/core";
import { SetCommand } from "@emf-sapwood/edit";
import { type EDocument, EDocumentAttachment, EDocumentException } from "@humanfactor/bindery-web";
import { copyOf, type VellumBlobs, type VellumDocument } from "../src/index.ts";
import { namedDigests } from "../src/attachments.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";
import { COVER, COVER_DIGEST, LOG, LOG_DIGEST, stored, text } from "../../web/test/fixtures.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;
const PHOTO = new TextEncoder().encode("a photo, honestly");

beforeAll(registerLibrary);

function setUp() {
  const servers = new Map([[SERVER, newServer()]]);
  return { servers, blobs: servers.get(SERVER)!.blobs, ana: new Browser(servers, "ana"), bob: new Browser(servers, "bob") };
}

/** Shares the library fixture, with its attachment content, as the `library` project through Save On... (New). */
async function shared(browser: Browser, blobs: boolean | ((server: string) => VellumBlobs) = true) {
  const app = await browser.engines({ blobs });
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  return { ...app, source, document };
}

const book = (document: EDocument, at = 0): EObject => (document.root.eGet("books") as { toArray(): EObject[] }).toArray()[at];

function setCover(document: EDocument, value: EDocumentAttachment | null, at = 0): void {
  const target = book(document, at);
  document.commandStack.execute(
    new SetCommand(document.editingDomain, target, target.eClass().getEStructuralFeature("cover")!, value),
  );
}

async function bytesOf(blob: Blob): Promise<string> {
  return text(new Uint8Array(await blob.arrayBuffer()));
}

/** The digests the project's File nodes name, on the server's head. */
function namedOnServer(servers: Map<string, ReturnType<typeof newServer>>): string[] {
  const head = servers.get(SERVER)!.state("library") as { elements: { id: string; attributes: Record<string, { v: unknown }> }[] };
  return head.elements.filter((e) => e.id.startsWith("file:")).map((e) => String(e.attributes.blobHash.v)).sort();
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

describe("Vellum attachments in the browser", () => {
  it("SH-05 New uploads the content and names it with File nodes; another user reads it from the server", async () => {
    const { ana, bob, blobs, servers } = setUp();
    const { document } = await shared(ana);
    expect(blobs.has(COVER_DIGEST) && blobs.has(LOG_DIGEST)).toBe(true);
    expect(namedOnServer(servers)).toEqual([COVER_DIGEST, LOG_DIGEST].sort());
    expect(document.attachments).toBeDefined();
    // The File nodes stay beside the model: the model holds the library alone.
    expect(document.rootResource.contents.size).toBe(1);

    const app = await bob.engines({ blobs: true });
    const opened = await app.engines.open(URI);
    const cover = book(opened).eGet("cover") as EDocumentAttachment;
    expect(await bytesOf(await opened.attachments!.read(cover))).toBe(text(COVER));
    expect(await opened.attachments!.contains(cover)).toBe(true);
  });

  it("SH-05 Save names new content offline and keeps it on the device; Commit uploads it, then commits", async () => {
    const { ana, bob, blobs, servers } = setUp();
    const { document } = await shared(ana);
    const photo = await document.attachments!.create(PHOTO, "image/jpeg", "photo.jpg");
    setCover(document, photo, 1);
    await document.save();
    expect(blobs.has(photo.digest)).toBe(false); // nothing went up at Save
    expect(await document.hasPending()).toBe(true);
    expect(await bytesOf(await document.attachments!.read(photo))).toBe(text(PHOTO));

    const uploads = blobs.uploads;
    await document.commit("A cover for Plain");
    expect(blobs.has(photo.digest)).toBe(true);
    expect(blobs.uploads).toBe(uploads + 1); // only the new content
    expect(namedOnServer(servers)).toContain(photo.digest);
    // Sent content no longer waits: another commit using it uploads nothing.
    setCover(document, photo, 0);
    await document.commit("The same photo on Covered");
    expect(blobs.uploads).toBe(uploads + 1);

    const app = await bob.engines({ blobs: true });
    const opened = await app.engines.open(URI);
    expect(await bytesOf(await opened.attachments!.read(book(opened, 1).eGet("cover") as EDocumentAttachment))).toBe(text(PHOTO));
  });

  it("SH-05 content saved but not committed survives a reload, and the next Commit uploads it", async () => {
    const { ana, blobs } = setUp();
    const { document } = await shared(ana);
    const photo = await document.attachments!.create(PHOTO, "image/jpeg", "photo.jpg");
    setCover(document, photo, 1);
    await document.close("save");

    const reloaded = await (await ana.engines({ blobs: true })).engines.open(URI) as VellumDocument;
    expect(blobs.has(photo.digest)).toBe(false);
    await reloaded.commit("A cover for Plain");
    expect(blobs.has(photo.digest)).toBe(true);
  });

  it("EDOC-404 Save of a value whose content the document doesn't have names nothing and leaves the edits unsaved", async () => {
    const { ana } = setUp();
    const { document } = await shared(ana);
    const unknown = new EDocumentAttachment("ab".repeat(32), 3, "text/plain", "ghost.txt");
    setCover(document, unknown, 1);
    const failed = await rejects(document.save(), "EDOC-404");
    expect(failed.message).toContain("ghost.txt");
    expect(document.isSaveNeeded).toBe(true);
    expect(await document.hasPending()).toBe(false);
  });

  it("EDOC-404 Commit, when the server refuses content as larger than it accepts", async () => {
    const { ana, servers } = setUp();
    const real = servers.get(SERVER)!.blobs;
    let refuse = false;
    const blobs = (): VellumBlobs => ({
      putBlob: async (bytes) => {
        if (refuse) {
          throw Object.assign(new Error("payload too large"), { name: "PayloadTooLargeError" });
        }
        return real.putBlob(bytes);
      },
      getBlob: (hash) => real.getBlob(hash),
    });
    const { document } = await shared(ana, blobs);
    const photo = await document.attachments!.create(PHOTO, "image/jpeg", "photo.jpg");
    setCover(document, photo, 1);
    refuse = true;
    const failed = await rejects(document.commit("too big"), "EDOC-404");
    expect(failed.message).toContain("photo.jpg");
    expect(real.has(photo.digest)).toBe(false);
    expect(await document.hasPending()).toBe(true); // still pending: nothing was committed
  });

  it("EDOC-305 reading content neither the device nor the server has; EDOC-402 create on a read-only document", async () => {
    const { ana, bob, blobs } = setUp();
    await shared(ana);
    blobs.forget(COVER_DIGEST);
    const app = await bob.engines({ blobs: true });
    const opened = await app.engines.open(URI);
    const cover = book(opened).eGet("cover") as EDocumentAttachment;
    await rejects(opened.attachments!.read(cover), "EDOC-305");
    expect(await opened.attachments!.contains(cover)).toBe(false);

    await opened.close("discard");
    const readOnly = await app.engines.open(URI, { readOnly: true });
    await rejects(readOnly.attachments!.create(PHOTO), "EDOC-402");
  });

  it("Save As... shares the content with the new project; Save On... to XMI stores it beside the file", async () => {
    const { ana, blobs, servers } = setUp();
    const { document, memory, engines } = await shared(ana);
    const photo = await document.attachments!.create(PHOTO, "image/jpeg", "photo.jpg");
    setCover(document, photo, 1);
    await document.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(blobs.has(photo.digest)).toBe(true);
    const head = servers.get(SERVER)!.state("copy") as { elements: { id: string; attributes: Record<string, { v: unknown }> }[] };
    expect(head.elements.filter((e) => e.id.startsWith("file:")).map((e) => e.attributes.blobHash.v).sort())
      .toEqual([COVER_DIGEST, LOG_DIGEST, photo.digest].sort());
    expect(await bytesOf(await document.attachments!.read(photo))).toBe(text(PHOTO));

    await engines.saveOn(document, "mem:/Copy.library", { confirm: async () => true }); // EDOC-801: history stays
    expect(await stored(memory, `Copy.library.attachments/${photo.digest}`)).toBe(text(PHOTO));
    expect(await stored(memory, `Copy.library.attachments/${LOG_DIGEST}`)).toBe(text(LOG));
  });

  it("without a blob store, values travel without content and `attachments` is undefined", async () => {
    const { ana, blobs, servers } = setUp();
    const { document } = await shared(ana, false);
    expect(document.attachments).toBeUndefined();
    expect(blobs.count).toBe(0);
    expect(namedOnServer(servers)).toEqual([]);
    expect((book(document).eGet("cover") as EDocumentAttachment).digest).toBe(COVER_DIGEST);
  });
});

describe("Vellum attachments in a local-only document", () => {
  it("SH-05 New with sharing off keeps the content on the device; Share uploads it and names it on the server", async () => {
    const { ana, bob, blobs, servers } = setUp();
    const app = await ana.engines({ blobs: true, vellum: { shareOnNew: false } });
    const source = await app.engines.open("mem:/Library.library");
    const document = (await app.vellum.create(URI, copyOf(source.root), {
      contentSource: source.attachments,
    })) as VellumDocument;
    // From New on, the local copy names the model's content with File nodes, and holds it on the device.
    const local = await app.vellum.workspaceFor({ server: SERVER, project: "library", branch: "trunk" });
    await local.open();
    expect([...namedDigests(await local.project())].sort()).toEqual([COVER_DIGEST, LOG_DIGEST].sort());
    expect(blobs.has(COVER_DIGEST)).toBe(false);
    expect(await bytesOf(await document.attachments!.read(book(document).eGet("cover") as EDocumentAttachment))).toBe(
      text(COVER),
    );
    const photo = await document.attachments!.create(new Blob([PHOTO]), "image/png", "photo.png");
    setCover(document, photo, 1);
    await document.save();
    expect(blobs.has(photo.digest)).toBe(false);

    await document.share();
    expect(blobs.has(COVER_DIGEST) && blobs.has(LOG_DIGEST) && blobs.has(photo.digest)).toBe(true);
    expect(namedOnServer(servers)).toEqual([COVER_DIGEST, LOG_DIGEST, photo.digest].sort());
    const theirs = await (await bob.engines({ blobs: true })).engines.open(URI);
    expect(await bytesOf(await theirs.attachments!.read(book(theirs, 1).eGet("cover") as EDocumentAttachment))).toBe(
      text(PHOTO),
    );
  });
});
