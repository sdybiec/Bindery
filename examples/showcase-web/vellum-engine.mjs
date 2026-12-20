// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Serves Vellum's offline engine: the three J2CL bundles releng/vellum-web.sh builds from the pinned Vellum commit, at
// engine/bootstrap.bundle.js, engine/jre.bundle.js and engine/app.bundle.js, and the Web Worker that loads them,
// src/engine.worker.ts bundled by esbuild into the classic script engine/worker.js, since a classic worker is what can
// importScripts the bundles, and Vite's dev server serves workers as modules. From memory in `vite dev`, as assets in
// `vite build`. Adapted from Vellum's vellum-example-spa/vite-plugin-vellum-engine.mjs.
import { build } from "esbuild";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const TARGET = fileURLToPath(new URL("../../.vellum/vellum-engine-mergecore/target/", import.meta.url));
const NAMES = ["engine/bootstrap.bundle.js", "engine/jre.bundle.js", "engine/app.bundle.js"];

function rank(file) {
  return file.includes("bootstrap") ? 0 : file.includes("-jre-") ? 1 : 2;
}

function bundles() {
  const folder = existsSync(TARGET)
    ? readdirSync(TARGET).filter((name) => name.startsWith("vellum-engine-mergecore-") && !name.endsWith(".jar"))
      .map((name) => join(TARGET, name))[0]
    : undefined;
  if (folder === undefined) {
    throw new Error(`Vellum's engine isn't built in ${TARGET}: run releng/vellum-web.sh first.`);
  }
  const files = readdirSync(folder).filter((name) => name.endsWith(".bundle.js")).sort((a, b) => rank(a) - rank(b));
  if (files.length !== NAMES.length) {
    throw new Error(`Expected ${NAMES.length} engine bundles in ${folder}, found ${files.length}.`);
  }
  return files.map((file, i) => ({ name: NAMES[i], source: readFileSync(join(folder, file)) }));
}

async function worker() {
  const result = await build({
    entryPoints: [fileURLToPath(new URL("./src/engine.worker.ts", import.meta.url))],
    bundle: true,
    format: "iife",
    target: "es2022",
    write: false,
    logLevel: "silent",
  });
  return { name: "engine/worker.js", source: result.outputFiles[0].contents };
}

async function all() {
  return [...bundles(), await worker()];
}

/** @returns {import('vite').Plugin} */
export function vellumEngine() {
  return {
    name: "bindery-vellum-engine",
    configureServer(server) {
      const built = all().then((list) => new Map(list.map((bundle) => [`/${bundle.name}`, bundle.source])));
      server.middlewares.use((request, response, next) => {
        const path = request.url?.split("?")[0].replace(server.config.base, "/");
        built.then((byPath) => {
          const source = path && byPath.get(path);
          if (!source) return next();
          response.setHeader("Content-Type", "application/javascript; charset=utf-8");
          response.end(source);
        }, next);
      });
    },
    async generateBundle() {
      for (const bundle of await all()) {
        this.emitFile({ type: "asset", fileName: bundle.name, source: bundle.source });
      }
    },
  };
}
