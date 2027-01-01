// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Working offline with EMFStore (WEB-09) in the built showcase, in Chromium: the page and a library open without any
// connection, and changes saved there are committed later. BrowserShowcaseTest runs this while the desktop showcase's
// demo servers run, and gives the project's name and the file that says when somebody else has committed.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { existsSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { after, before, test } from "node:test";
import { fileURLToPath } from "node:url";

const { chromium } = createRequire(import.meta.url)("playwright");
const SITE = "http://localhost:5199/";
const { SHOWCASE_PROJECT: PROJECT, SHOWCASE_ASK: ASK, SHOWCASE_DONE: DONE } = process.env;
let site;
let browser;

async function startSite() {
  assert.ok(await fetch(SITE).then(() => false, () => true), `Something else runs at ${SITE}`);
  site = spawn("npx", ["vite", "preview"], { cwd: fileURLToPath(new URL("../..", import.meta.url)), stdio: "ignore", detached: true });
  for (let i = 0; i < 300; i++) {
    if (await fetch(SITE).then((answer) => answer.ok, () => false)) return;
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  throw new Error("The showcase's site didn't start");
}

async function stopSite() {
  process.kill(-site.pid);
  while (await fetch(SITE).then(() => true, () => false)) await new Promise((resolve) => setTimeout(resolve, 50));
}

before(async () => {
  assert.ok(PROJECT, "Run this through BrowserShowcaseTest");
  await startSite();
  browser = await chromium.launch();
});

after(async () => {
  await browser?.close();
  try {
    process.kill(-site.pid);
  } catch {
    // stopped already
  }
});

async function done(page, text) {
  await page.locator("footer", { hasText: text }).waitFor({ timeout: 20_000 }).catch(async (error) => {
    throw new Error(`Waiting for "${text}": ${(await page.locator("body").innerText()).slice(0, 3000)}\n${error.message}`);
  });
}

async function setTitle(page, from, to) {
  await page.getByText(`Book ${from}`, { exact: true }).click();
  await page.getByLabel("Title").fill(to);
  await page.getByLabel("Title").press("Enter");
  await page.getByRole("button", { name: "Save", exact: true }).click();
  await done(page, "Saved");
}

async function signIn(page) {
  await page.getByRole("dialog", { name: /Sign in to localhost:47803/ }).getByRole("button", { name: "Sign In" }).click();
}

/** Lets the test end the session as the server does when it restarts: the next request has one it doesn't know. */
function letSessionEnd() {
  const send = window.fetch;
  window.fetch = (input, init) => {
    const headers = new Headers(init?.headers);
    if (!window.sessionEnds || !headers.has("Authorization")) return send.call(window, input, init);
    window.sessionEnds = false;
    headers.set("Authorization", "Bearer ended");
    return send.call(window, input, { ...init, headers });
  };
}

async function commit(page) {
  await page.getByRole("button", { name: "Commit…" }).click();
  await page.getByRole("button", { name: "Commit", exact: true }).click();
}

test("web09_aLibraryOnEmfStoreIsEditedWithoutAConnection", async () => {
  // The server's certificate is its own; a person accepts it once in the browser.
  const context = await browser.newContext({ viewport: { width: 1280, height: 900 }, ignoreHTTPSErrors: true });
  context.setDefaultTimeout(15_000);
  await context.addInitScript(letSessionEnd);
  const page = await context.newPage();
  const errors = [];
  page.on("pageerror", (error) => errors.push(error.message));
  const project = page.getByRole("list", { name: "EMFStore projects" }).getByRole("button", { name: PROJECT, exact: true });
  const copy = page.locator("li", { has: page.getByRole("button", { name: PROJECT, exact: true }) }).locator(".copy");

  await page.goto(SITE);
  await page.evaluate(() => navigator.serviceWorker.ready);
  await page.locator("section", { hasText: "EMFStore on" }).getByRole("button", { name: "Connect…" }).click();
  await signIn(page);
  await done(page, "Connected to");

  // Without a connection, Refresh says so and the list stays. After the session ended, it asks to sign in again.
  const section = page.locator("section", { hasText: "EMFStore on" });
  await context.setOffline(true);
  await section.getByRole("button", { name: "Refresh" }).click();
  await page.getByRole("alert").getByText("can't be reached").waitFor();
  assert.equal(await page.getByText("Connected to").count(), 0);
  await project.waitFor();
  await context.setOffline(false);
  await page.evaluate(() => { window.sessionEnds = true; });
  await section.getByRole("button", { name: "Refresh" }).click();
  await signIn(page);
  await done(page, "Connected to");

  await project.click();
  await done(page, `Opened ${PROJECT}`);
  await copy.getByText("On this device").waitFor();
  await page.getByText("Book Moby-Dick").click();
  await page.getByText("Covers on EMFStore show on the desktop only").waitFor();

  for (const name of [`Check out ${PROJECT} again`, `Remove ${PROJECT} from this device`]) {
    assert.ok(await page.getByRole("button", { name }).isDisabled(), `${name} while its library is open`);
  }

  // A library with unsaved changes stays in sight when another one is shown, and the page doesn't close without asking.
  await page.getByLabel("Title").fill("Not saved");
  await page.getByLabel("Title").press("Enter");
  await page.getByRole("button", { name: "Create the Classics…" }).first().click();
  await page.getByRole("dialog").getByRole("button", { name: "Create", exact: true }).click();
  await done(page, "Created Classics");
  const asked = page.waitForEvent("dialog");
  const closing = page.reload().catch(() => undefined);
  const question = await asked;
  assert.equal(question.type(), "beforeunload");
  await question.dismiss();
  await closing;
  await page.getByRole("list", { name: "Also open" }).getByRole("button", { name: `${PROJECT} (unsaved changes)` }).click();
  await page.getByText("Book Not saved").waitFor();
  await page.getByRole("button", { name: "Undo" }).click();
  await page.getByText("Book Moby-Dick").waitFor();

  // No site and no server: a new page comes from the browser, and so does the library.
  await stopSite();
  await context.setOffline(true);
  await page.reload();
  await project.click();
  await done(page, `Opened ${PROJECT}`);
  await setTitle(page, "Moby-Dick", "Written offline");
  await copy.getByText("Changes to commit on this device").waitFor();
  await commit(page);
  await signIn(page);
  await page.getByRole("alert").getByText("can't be reached").waitFor();
  await page.reload();
  await project.click();
  await page.getByText("Book Written offline").waitFor();

  // Somebody on the desktop commits meanwhile. Commit says so, and Update brings both together.
  writeFileSync(ASK, "");
  while (!existsSync(DONE)) await new Promise((resolve) => setTimeout(resolve, 50));
  await context.setOffline(false);
  await commit(page);
  await signIn(page);
  await page.getByRole("alert").getByText("EDOC-703").waitFor();
  await page.getByRole("toolbar").getByRole("button", { name: "Update" }).click();
  await done(page, "Updated");
  await page.getByText("Book Written on the desktop").waitFor();
  await page.getByText("Book Written offline").waitFor();
  await commit(page);
  await done(page, "Committed");
  await copy.getByText("On this device").waitFor();

  // The copy goes, with a question only while it has changes.
  await setTitle(page, "Written offline", "Given up");
  await page.getByRole("button", { name: "Close" }).click();
  await done(page, "Closed");
  const remove = page.getByRole("button", { name: `Remove ${PROJECT} from this device` });
  await remove.click();
  await page.getByRole("dialog").getByRole("button", { name: "Cancel" }).click();
  await page.getByRole("alert").getByText("EDOC-103").waitFor();
  await page.getByRole("button", { name: `Check out ${PROJECT} again` }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Replace it" }).click();
  await done(page, "Checked out");
  await page.getByText("Book Written offline").waitFor();
  await page.getByRole("button", { name: "Save On This Browser…" }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Save", exact: true }).click();
  await page.getByRole("dialog").getByRole("button", { name: "Continue without it" }).click();
  await done(page, "Saved a copy");
  await page.getByRole("button", { name: "Close" }).click();
  await done(page, "Closed");
  await page.getByRole("heading", { name: "Welcome" }).waitFor();
  await remove.click();
  await done(page, "Removed");
  assert.equal(await copy.count(), 0);
  await project.waitFor(); // still on the server
  assert.deepEqual(errors, []);
});
