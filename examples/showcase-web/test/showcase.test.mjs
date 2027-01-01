// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The browser showcase end to end, in Chromium, against the built site (npm run build) and a real Vellum server set up
// as the desktop showcase sets up its own (DemoServers): two browsers share a library through Vellum (SPI-09, ON-09).
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, test } from "node:test";
import { fileURLToPath } from "node:url";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");

const here = fileURLToPath(new URL("..", import.meta.url));
const SITE = "http://localhost:5199/";
const processes = [];
let data;
let browser;

async function waitFor(url, what) {
  for (let i = 0; i < 120; i++) {
    try {
      const response = await fetch(url);
      if (response.status < 500) return;
    } catch {
      // not up yet
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  throw new Error(`${what} didn't start at ${url}`);
}

function start(command, args, options) {
  // In its own process group, so stopping it stops what it starts, such as npx's vite.
  const child = spawn(command, args, { stdio: ["ignore", "pipe", "pipe"], detached: true, ...options });
  let output = "";
  child.stdout.on("data", (chunk) => (output += chunk));
  child.stderr.on("data", (chunk) => (output += chunk));
  child.output = () => output;
  processes.push(child);
  return child;
}

before(async () => {
  data = mkdtempSync(join(tmpdir(), "bindery-showcase-web-"));
  const classpathFile = join(data, "classpath.txt");
  execFileSync("mvn", ["-B", "-ntp", "-q", "-f", join(here, "test/vellum-server/pom.xml"), "dependency:build-classpath",
    `-Dmdep.outputFile=${classpathFile}`], { stdio: "inherit" });
  start("java", ["-cp", readFileSync(classpathFile, "utf8").trim(), "com.humanfactor.emf.repository.launch.ServerLauncher"], {
    env: {
      ...process.env,
      VELLUM_REPOSITORY_PORT: "47801",
      VELLUM_ADMIN_PORT: "0",
      VELLUM_DB_URL: `jdbc:h2:file:${join(data, "vellum")}`,
      VELLUM_USERS: "demo:demo",
      VELLUM_EVENTS_ENABLED: "true",
      VELLUM_ALLOWED_ORIGINS: "http://localhost:5199",
      VELLUM_BLOB_DIR: join(data, "blobs"),
    },
  });
  start("npx", ["vite", "preview"], { cwd: here });
  await waitFor("http://localhost:47801/", "Vellum");
  await waitFor(SITE, "The showcase");
  browser = await chromium.launch();
});

after(async () => {
  await browser?.close();
  for (const child of processes) {
    try {
      process.kill(-child.pid);
    } catch {
      // already gone
    }
  }
  if (data) rmSync(data, { recursive: true, force: true });
});

async function newPage() {
  const page = await (await browser.newContext({ viewport: { width: 1280, height: 800 } })).newPage();
  page.errors = [];
  page.on("pageerror", (error) => page.errors.push(error.message));
  await page.goto(SITE);
  return page;
}

async function done(page, text) {
  await page.locator("footer", { hasText: text }).waitFor({ timeout: 60_000 }).catch(async (error) => {
    const alerts = await page.locator("[role=alert]").allInnerTexts();
    throw new Error(`Waiting for "${text}": ${alerts.join(" ") || error.message}`);
  });
}

async function coverShown(page) {
  const cover = page.locator(".cover img");
  await cover.waitFor({ timeout: 30_000 });
  return cover.evaluate((image) => image.complete && image.naturalWidth > 0);
}

test("spi09_twoBrowsersShareTheClassicsThroughVellum", async () => {
  const alice = await newPage();
  await alice.getByRole("button", { name: "Create the Classics…" }).click();
  await alice.getByRole("button", { name: "Create", exact: true }).click();
  await done(alice, "Created Classics");
  await alice.getByText("Book Moby-Dick").click();
  assert.equal(await coverShown(alice), true, "the cover is read from the browser's storage (FS-04)");

  await alice.getByRole("button", { name: "Save On Vellum…" }).click();
  await alice.getByLabel(/Project on/).fill("Shared-Classics");
  await alice.getByRole("button", { name: "Save On Vellum", exact: true }).click();
  await alice.getByRole("button", { name: "Sign In" }).click();
  await done(alice, "on Vellum as Shared-Classics");

  const bob = await newPage();
  await bob.locator("section", { hasText: "Vellum on" }).getByRole("button", { name: "Connect…" }).click();
  await bob.getByRole("button", { name: "Sign In" }).click();
  await bob.getByRole("button", { name: "Shared-Classics" }).click();
  await done(bob, "Opened Shared-Classics");
  await bob.getByText("Book Moby-Dick").click();
  assert.equal(await coverShown(bob), true, "the cover comes from the server's blob store (SH-05)");
  await bob.getByLabel("Title").fill("Moby-Dick; or, The Whale");
  await bob.getByLabel("Title").press("Enter");
  await bob.getByRole("button", { name: "Save", exact: true }).click();
  await done(bob, "Saved Shared-Classics");
  await bob.getByRole("button", { name: "Commit…" }).click();
  await bob.getByRole("button", { name: "Commit", exact: true }).click();
  await done(bob, "Committed Shared-Classics");

  // Alice hears of Bob's commit and catches up (ON-09).
  const notice = alice.getByRole("status").filter({ hasText: "Another user committed" });
  await notice.waitFor({ timeout: 30_000 });
  await notice.getByRole("button", { name: "Update" }).click();
  await done(alice, "Updated Shared-Classics");
  await alice.getByText("Book Moby-Dick; or, The Whale").waitFor({ timeout: 10_000 });

  // And keeps a copy in her browser (SPI-09).
  await alice.getByRole("button", { name: "Save On This Browser…" }).click();
  await alice.getByLabel("Library name").fill("From Vellum");
  await alice.getByRole("dialog").getByRole("button", { name: "Save", exact: true }).click();
  // Her copy can't keep the project's version history, so she's asked first (EDOC-801).
  const asked = alice.getByRole("dialog", { name: "Feature not carried" });
  await asked.getByText("can't keep the version history of Shared-Classics").waitFor({ timeout: 30_000 });
  await asked.getByRole("button", { name: "Continue without it" }).click();
  await done(alice, "Saved a copy");
  await alice.getByRole("button", { name: "From Vellum" }).waitFor();

  assert.deepEqual([...alice.errors, ...bob.errors], []);
});
