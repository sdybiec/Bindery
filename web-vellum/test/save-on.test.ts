// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Save On... from the browser's Vellum engine leaves the version history behind, and asks first (SPI-09, EDOC-801).
import { beforeAll, describe, expect, it } from "vitest";
import { type EDocumentDiagnostic, EDocumentError, EDocumentException } from "@humanfactor/bindery-web";
import { copyOf, type VellumDocument } from "../src/index.ts";
import { Browser, newServer, registerLibrary } from "./support.ts";

const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/library/library`;

beforeAll(registerLibrary);

async function shared() {
  const ana = new Browser(new Map([[SERVER, newServer()]]), "ana");
  const app = await ana.engines();
  const source = await app.engines.open("mem:/Library.library");
  const document = (await app.engines.saveOn(source, URI)) as VellumDocument;
  return { ...app, document };
}

describe("Save On... from a Vellum document", () => {
  it("asks before leaving the version history behind, and copies once the user goes on", async () => {
    const { engines, document } = await shared();
    expect(document.features).toEqual(["version history"]);
    const asked: EDocumentDiagnostic[] = [];

    const copy = await engines.saveOn(document, "mem:/Copy.library", {
      confirm: async (warning) => {
        asked.push(warning);
        return true;
      },
    });

    expect(asked.map((warning) => warning.error.code)).toEqual(["EDOC-801"]);
    expect(asked[0].message).toBe("XMI can't keep the version history of library.");
    expect(copy.uri).toBe("mem:/Copy.library");
  });

  it("without a yes, fails with EDOC-801 and copies nothing", async () => {
    const { engines, document } = await shared();

    const failure = await engines.saveOn(document, "mem:/Copy.library").catch((e: unknown) => e);

    expect(failure).toBeInstanceOf(EDocumentException);
    expect((failure as EDocumentException).error).toBe(EDocumentError.FEATURE_NOT_CARRIED);
    expect(document.isOpen).toBe(true);
    await expect(engines.open("mem:/Copy.library")).rejects.toMatchObject({ error: EDocumentError.NOT_FOUND });
  });

  it("a document that was never shared has no history to leave behind", async () => {
    const ana = new Browser(new Map([[SERVER, newServer()]]), "ana");
    const app = await ana.engines({ vellum: { shareOnNew: false } });
    const source = await app.engines.open("mem:/Library.library");
    const document = (await app.vellum.create(URI, copyOf(source.root))) as VellumDocument;
    expect(document.features).toEqual([]);

    const copy = await app.engines.saveOn(document, "mem:/Copy.library");

    expect(copy.uri).toBe("mem:/Copy.library");
  });
});
