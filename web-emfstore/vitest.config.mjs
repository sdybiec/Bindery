// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
import { readFileSync } from "node:fs";
import { defineConfig } from "vitest/config";

// The tests against a server need to know it, and a page can't read files, so they import this instead.
const serverSetup = {
  name: "server-setup",
  resolveId: (id) => (id === "virtual:server-setup" ? "\0server-setup" : undefined),
  load(id) {
    if (id !== "\0server-setup") {
      return undefined;
    }
    const file = process.env.BINDERY_EMFSTORE_SETUP;
    if (file === undefined) {
      throw new Error("Run these tests through EmfStoreBrowserTest or EmfStoreBrowserUpgradingTest, which start an EMFStore server");
    }
    const setup = JSON.parse(readFileSync(file, "utf8"));
    const files = {
      model: readFileSync(setup.model, "utf8"),
      ...(setup.newer === undefined ? {} : { newer: readFileSync(setup.newer, "utf8") }),
      types: readFileSync(new URL("../web/test/fixtures/types.ecore", import.meta.url), "utf8"),
    };
    return `export const setup = ${JSON.stringify(setup)}; export const files = ${JSON.stringify(files)};`;
  },
};

// @humanfactor/bindery-web is linked by path and has its own copy of Sapwood. Sapwood keeps
// one global package registry and checks classes by identity, so every import of it must reach this package's copy.
export default defineConfig({
  plugins: [serverSetup],
  resolve: { dedupe: ["@emf-sapwood/core", "@emf-sapwood/edit", "@emf-sapwood/xmi", "@emf-sapwood/storage"] },
  test: {
    testTimeout: 120_000,
    // Only with --browser.enabled (npm run test:chromium). The server allows pages of this origin (TestServer), and its
    // certificate is the tests' own.
    browser: {
      name: "chromium",
      provider: "playwright",
      headless: true,
      screenshotFailures: false,
      api: { port: 47804, strictPort: true },
      providerOptions: { context: { ignoreHTTPSErrors: true } },
    },
  },
});
