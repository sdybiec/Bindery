// Copyright (c) 2026 Bindery contributors. This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0, which is available at https://www.eclipse.org/legal/epl-2.0/
// SPDX-License-Identifier: EPL-2.0

// Builds Bindery's browser packages into the form npm publishes (00-overview.md, npm), in target/npm/<folder>:
// JavaScript and type declarations compiled from src/ into dist/, the icons, the README and the license, and a
// package.json whose exports name dist/. The packages in the repository keep running from their TypeScript sources,
// for the tests and for apps that link them from a checkout.
//
//   node releng/npm/stage.mjs           build the packages and list what each tarball holds
//   node releng/npm/stage.mjs --smoke   also install the tarballs into an empty project and import them in Node
//
// Run `npm ci` in releng/npm, web/, web-vellum/ and web-emfstore/ first.

import { execFileSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, relative } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "../..");
const out = join(root, "target/npm");
const tsc = join(root, "releng/npm/node_modules/typescript/bin/tsc");
const REPOSITORY = "https://github.com/sdybiec/Bindery";

/** The packages, in publishing order: the others depend on web. */
export const PACKAGES = ["web", "web-vellum", "web-emfstore"];

function read(path) {
  return JSON.parse(readFileSync(path, "utf8"));
}

/** The version all packages state; they are published together, at one version. */
export function version() {
  const versions = new Set(PACKAGES.map((folder) => read(join(root, folder, "package.json")).version));
  if (versions.size !== 1) {
    throw new Error(`${PACKAGES.join("/, ")}/ state different versions (${[...versions].join(", ")}); they are published at one`);
  }
  return [...versions][0];
}

/** A dependency as published: Sapwood, Vellum and the EMFStore client at a compatible version, so an app's own copy is the one used. */
function published(name, range, ver) {
  if (range.startsWith("file:")) {
    if (name !== "@humanfactor/bindery-web") {
      throw new Error(`${name} is linked from ${range}, and only @humanfactor/bindery-web may be`);
    }
    return `^${ver}`;
  }
  if (!/^\d+\.\d+\.\d+$/.test(range)) {
    throw new Error(`${name} must be pinned to one version in the repository, not ${range}`);
  }
  return `^${range}`;
}

function stage(folder, ver) {
  const source = join(root, folder);
  const target = join(out, folder);
  rmSync(target, { recursive: true, force: true });
  mkdirSync(target, { recursive: true });

  // Compiled where the package's own node_modules resolve its imports; the others read web's staged declarations.
  const config = {
    compilerOptions: {
      target: "ES2022",
      lib: ["ES2022", "DOM", "DOM.Iterable"],
      module: "ESNext",
      moduleResolution: "Bundler",
      rewriteRelativeImportExtensions: true,
      declaration: true,
      sourceMap: true,
      inlineSources: true,
      strict: true,
      skipLibCheck: true,
      types: [],
      rootDir: join(source, "src"),
      outDir: join(target, "dist"),
      ...(folder !== "web" ? { paths: { "@humanfactor/bindery-web": [join(out, "web/dist/index.d.ts")] } } : {}),
    },
    include: [join(source, "src")],
  };
  const tsconfig = join(target, "tsconfig.json");
  writeFileSync(tsconfig, JSON.stringify(config, null, 2));
  execFileSync(process.execPath, [tsc, "-p", tsconfig], { stdio: "inherit" });
  rmSync(tsconfig);

  const manifest = read(join(source, "package.json"));
  const dependencies = Object.fromEntries(
    Object.entries(manifest.dependencies ?? {}).map(([name, range]) => [name, published(name, range, ver)]));
  const exports = { ".": { types: "./dist/index.d.ts", import: "./dist/index.js" } };
  const files = ["dist"];
  if (existsSync(join(source, "icons"))) {
    exports["./icons/*"] = "./icons/*";
    files.push("icons");
    cpSync(join(source, "icons"), join(target, "icons"), { recursive: true });
  }
  writeFileSync(join(target, "package.json"), JSON.stringify({
    name: manifest.name,
    version: ver,
    description: manifest.description,
    license: manifest.license,
    type: "module",
    engines: manifest.engines,
    exports,
    types: "./dist/index.d.ts",
    files,
    dependencies,
    repository: { type: "git", url: `git+${REPOSITORY}.git`, directory: folder },
    homepage: `${REPOSITORY}/tree/main/${folder}#readme`,
    bugs: { url: `${REPOSITORY}/issues` },
    keywords: ["emf", "ecore", "sapwood", "bindery", "model-driven", "typescript"],
    publishConfig: { access: "public", provenance: true },
  }, null, 2) + "\n");
  cpSync(join(source, "README.md"), join(target, "README.md"));
  cpSync(join(root, "LICENSE"), join(target, "LICENSE"));
  return target;
}

/** The files npm would put in a staged package's tarball. */
function contents(target) {
  const [pack] = JSON.parse(execFileSync("npm", ["pack", "--dry-run", "--json", "--ignore-scripts"], { cwd: target, encoding: "utf8" }));
  return pack.files.map((file) => file.path).sort();
}

/** Installs the tarballs into an empty project, from npm's registry for everything else, and imports them in Node. */
function smoke(targets) {
  const work = mkdtempSync(join(tmpdir(), "bindery-npm-"));
  try {
    const tarballs = targets.map((target) =>
      join(target, JSON.parse(execFileSync("npm", ["pack", "--json", "--ignore-scripts", "--pack-destination", work], { cwd: target, encoding: "utf8" }))[0].filename)
        .replace(target, work));
    writeFileSync(join(work, "package.json"), JSON.stringify({ name: "smoke", private: true, type: "module" }));
    execFileSync("npm", ["install", "--no-audit", "--no-fund", "--loglevel=error", ...tarballs], { cwd: work, stdio: "inherit" });
    writeFileSync(join(work, "smoke.mjs"), `
      const web = await import("@humanfactor/bindery-web");
      const vellum = await import("@humanfactor/bindery-web-vellum");
      const emfstore = await import("@humanfactor/bindery-web-emfstore");
      if (typeof web.EDocumentEngines !== "function" || typeof web.XmiDocumentEngine !== "function") throw new Error("bindery-web's API is missing");
      if (typeof vellum.VellumDocumentEngine !== "function") throw new Error("bindery-web-vellum's API is missing");
      if (typeof emfstore.EmfStoreDocumentEngine !== "function") throw new Error("bindery-web-emfstore's API is missing");
      console.log("The packages install from their tarballs and import in Node.");
    `);
    execFileSync(process.execPath, ["smoke.mjs"], { cwd: work, stdio: "inherit" });
    // An app type-checks against the declarations, as a bundler would resolve them.
    writeFileSync(join(work, "app.ts"), `
      import { EDocumentEngines, XmiDocumentEngine, type EDocument } from "@humanfactor/bindery-web";
      import { VellumDocumentEngine, type VellumDocumentEngineOptions } from "@humanfactor/bindery-web-vellum";
      import { EmfStoreDocumentEngine, type EmfStoreDocumentEngineOptions } from "@humanfactor/bindery-web-emfstore";
      const engines: EDocumentEngines = new EDocumentEngines();
      engines.register(new XmiDocumentEngine());
      export const open = (uri: string): Promise<EDocument> => engines.open(uri);
      export const vellum = (options: VellumDocumentEngineOptions) => new VellumDocumentEngine(options);
      export const emfstore = (options: EmfStoreDocumentEngineOptions) => new EmfStoreDocumentEngine(options);
    `);
    writeFileSync(join(work, "tsconfig.json"), JSON.stringify({
      compilerOptions: { target: "ES2022", lib: ["ES2022", "DOM"], module: "ESNext", moduleResolution: "Bundler", strict: true, noEmit: true, types: [] },
      files: ["app.ts"],
    }));
    execFileSync(process.execPath, [tsc, "-p", join(work, "tsconfig.json")], { cwd: work, stdio: "inherit" });
    console.log("An app type-checks against the packages' declarations.");
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const ver = version();
  const targets = PACKAGES.map((folder) => stage(folder, ver));
  for (const target of targets) {
    const name = read(join(target, "package.json")).name;
    console.log(`${name}@${ver} in ${relative(root, target)}:`);
    for (const file of contents(target)) {
      console.log(`  ${file}`);
    }
  }
  if (process.argv.includes("--smoke")) {
    smoke(targets);
  }
}
