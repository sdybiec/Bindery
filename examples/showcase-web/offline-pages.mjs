// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Writes sw.js, the service worker that keeps the built site in the browser, so the page loads without a connection
// and libraries with a local copy can be edited there (05-browser.md, Working offline). Only `vite build` has it.
import { createHash } from "node:crypto";
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, relative, sep } from "node:path";
import { fileURLToPath } from "node:url";

/** @returns {import('vite').Plugin} */
export function offlinePages() {
  let folder;
  return {
    name: "bindery-offline-pages",
    apply: "build",
    configResolved(config) {
      folder = join(config.root, config.build.outDir);
    },
    closeBundle() {
      const files = readdirSync(folder, { recursive: true, withFileTypes: true })
        .filter((each) => each.isFile() && each.name !== "sw.js")
        .map((each) => join(each.parentPath, each.name))
        .sort();
      const hash = createHash("sha256");
      files.forEach((each) => hash.update(each).update(readFileSync(each)));
      const names = files.map((each) => relative(folder, each).split(sep).join("/"));
      const worker = readFileSync(fileURLToPath(new URL("./src/sw.js", import.meta.url)), "utf8");
      writeFileSync(join(folder, "sw.js"), worker
        .replace("__VERSION__", JSON.stringify(hash.digest("hex").slice(0, 16)))
        .replace("__FILES__", JSON.stringify(names)));
    },
  };
}
