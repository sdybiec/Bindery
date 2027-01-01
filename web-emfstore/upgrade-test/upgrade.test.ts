// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Local copies from before a server upgraded its projects (05-browser.md, Working offline, Model upgrades). Run through
// EmfStoreBrowserUpgradingTest, which upgrades the server once `ready` exists and then makes `upgraded`.
import { existsSync, writeFileSync } from "node:fs";
import type { EObject } from "@emf-sapwood/core";
import { XmiDocumentEngine } from "@humanfactor/bindery-web";
import { files, setup as given } from "virtual:server-setup";
import { expect, test, vi } from "vitest";
import { add, answering, issue, issues, newPage, newStorage, open, register, set, titles } from "../server-test/support.ts";
import type { EmfStoreDocument } from "../src/index.ts";

const setup = given as unknown as {
  server: string;
  projects: string[];
  unchanged: string;
  ready: string;
  upgraded: string;
};
const names = (document: EmfStoreDocument) => issues(document).map((each: EObject) => each.eGet("name"));

test("EDOC-206: an upgrade on the server keeps what waits in the browser, read-only", async () => {
  const storage = newStorage();
  let page = await newPage(storage); // knows the older model
  register((files as unknown as { newer: string }).newer);
  const uris: string[] = [];
  for (const id of [...setup.projects, setup.unchanged]) {
    const project = `emfstore://${setup.server}/${id}`;
    const [uri] = await page.documents(project);
    const document = await open(page, uri);
    if (id !== setup.unchanged) {
      set(document, issues(document)[0], "title", "Mine");
      add(document, document.root, "issues", issue("New"));
    }
    await document.close("save");
    uris.push(uri);
  }
  const unchanged = uris.pop()!;

  writeFileSync(setup.ready, "");
  await vi.waitUntil(() => existsSync(setup.upgraded), { timeout: 100_000, interval: 50 });

  page = await newPage(storage);
  for (const [at, uri] of uris.entries()) {
    for (const action of ["commit", "update", "sync"] as const) {
      const document = await open(page, uri);
      expect([titles(document), document.isReadOnly]).toEqual([["Mine", "Two", "New"], false]);
      await expect(document[action]("Mine"), `${action} of project ${at}`).rejects.toMatchObject({
        code: "EDOC-206",
        message: expect.stringContaining("version 2.0.0"),
      });
      expect([document.isUpgradeNeeded, document.isReadOnly, document.hasPending]).toEqual([true, true, true]);
      await document.close();
    }
    const document = await open(page, uri);
    const kept = await document.saveOn(`mem:/${at}.xmi`, {}, new XmiDocumentEngine());
    expect(titles(kept as unknown as EmfStoreDocument)).toEqual(["Mine", "Two", "New"]);
    await document.close();

    const fresh = (await page.checkout(uri, answering(true))) as EmfStoreDocument;
    expect([names(fresh), fresh.isReadOnly, fresh.hasPending]).toEqual([["One", "Two"], false, false]);
    set(fresh, issues(fresh)[0], "name", "With the new model");
    await fresh.commit("After the upgrade");
    await fresh.close();
  }

  const document = await open(page, unchanged);
  await document.update();
  expect([names(document), document.isReadOnly]).toEqual([["One", "Two"], false]);
  await document.close();
});
