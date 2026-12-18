// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
//
// Reads the documents Bindery's XMI engine wrote (SapwoodInteropFixturesTest, in com.humanfactor.emf.bindery.engine.xmi.tests)
// with Sapwood for TypeScript, and checks that a Sapwood app sees what Bindery saved (00-overview.md, Sapwood):
//  - each model file loads with no errors, and Sapwood writes it back byte for byte;
//  - the model reads as Bindery wrote it, across partitions too (FS-03): titles, the favorite reference, and each
//    attachment value as the text form the file holds (FS-04).
//
// Usage, from the repository root, after the Maven build and releng/sapwood.sh:
//   node tools/sapwood/interop.mjs [fixtures] [sapwood]
// fixtures defaults to target/sapwood-interop, sapwood to .sapwood (the checkout releng/sapwood.sh builds).
import { readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const fixtures = resolve(process.argv[2] ?? 'target/sapwood-interop');
const sapwood = resolve(process.argv[3] ?? '.sapwood');
const { ResourceSet } = await import(pathToFileURL(join(sapwood, 'packages/core/dist/index.js')).href);
const { loadXmi, xmiFormat, ecoreFormat } = await import(pathToFileURL(join(sapwood, 'packages/xmi/dist/index.js')).href);

const manifest = JSON.parse(readFileSync(join(fixtures, 'manifest.json'), 'utf8'));
const failures = [];
const fail = (where, what) => failures.push(`${where}: ${what}`);
const list = (value) => (value === null || value === undefined ? [] : typeof value.toArray === 'function' ? value.toArray() : [...value]);

/**
 * A resource set holding the metamodels, each package registered by its namespace URI. Sapwood resolves references
 * between files when asked, not as they are read, so the metamodels' references are resolved before any model loads.
 */
async function newSet() {
  const set = new ResourceSet();
  for (const name of ['types.ecore', 'library.ecore', 'partitioned.ecore']) {
    const file = join(fixtures, 'metamodels', name);
    const resource = set.createResource(pathToFileURL(file).href);
    loadXmi(resource, readFileSync(file));
  }
  await set.resolveAll();
  // Finding 1: a ResourceSet does not look up registered packages when it resolves a reference, as Java EMF's does,
  // so references to Ecore's own types (http://www.eclipse.org/emf/2002/Ecore#//EString) stay proxies.
  // A registered package is frozen, so this comes before registering.
  for (const resource of set.resources) resolveRegistered(set, resource);
  for (const resource of set.resources) set.packageRegistry.register(resource.contents.get(0));
  // Finding 2: Sapwood has no conversion for a data type it does not know, so a Sapwood app registers one for
  // Bindery's Attachment (SH-05) to keep the text form the file holds.
  const types = set.packageRegistry.getEPackage(TYPES);
  types.eGet('eFactoryInstance').setConversion(types.getEClassifier('Attachment'), {
    createFromString: (literal) => literal,
    convertToString: (value) => String(value),
  });
  return set;
}

const TYPES = 'http://www.humanfactor.com/bindery/types/1.0.0';

/** Replaces the proxies in a resource's cross-references that a registered package can answer. */
function resolveRegistered(set, resource) {
  const visit = (object) => {
    for (const feature of object.eClass().eAllReferences ?? []) {
      if (feature.containment || feature.derived || feature.transient) continue;
      const value = object.eGet(feature);
      const target = (proxy) => (proxy?.eIsProxy?.() ? set.packageRegistry.getEObject(proxy.eProxyURI().toString()) : null);
      if (feature.many) {
        list(value).forEach((each, i) => {
          const found = target(each);
          if (found !== null) value.set(i, found);
        });
      } else {
        const found = target(value);
        if (found !== null) object.eSet(feature, found);
      }
    }
    list(object.eContents()).forEach(visit);
  };
  list(resource.contents).forEach(visit);
}

/** Loads one model file into the set; fails on load errors. */
function load(set, relative) {
  const file = join(fixtures, relative);
  const resource = set.createResource(pathToFileURL(file).href);
  try {
    loadXmi(resource, readFileSync(file));
  } catch (e) {
    fail(relative, `does not load: ${resource.errors.map((each) => each.message).join('; ') || e.message}`);
  }
  return resource;
}

/** Fails if Sapwood does not write the file back as Bindery wrote it. */
function writtenBack(resource, relative) {
  const bytes = readFileSync(join(fixtures, relative));
  const written = xmiFormat.write(resource);
  if (!Buffer.from(written).equals(bytes)) {
    const want = bytes.toString('utf8').split('\n');
    const got = new TextDecoder().decode(written).split('\n');
    const at = want.findIndex((line, i) => line !== got[i]);
    fail(relative, `written back differently at line ${at + 1}:\n    Bindery: ${want[at]}\n    Sapwood: ${got[at]}`);
  }
}

const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

for (const document of manifest.documents) {
  const set = await newSet();
  const resources = new Map(document.files.map((file) => [file, load(set, file)]));
  await set.resolveAll(); // the references between partitions (FS-03)
  for (const [file, resource] of resources) {
    if (resource.errors.length === 0) writtenBack(resource, file);
  }
  let root = resources.get(document.files[0])?.contents.get(0);
  if (root?.eClass().name === 'PartitionedDocument') {
    if (root.eGet('contentType') !== manifest.nsURI) {
      fail(document.name, `the descriptor names content type ${root.eGet('contentType')}`);
    }
    const id = root.eGet('rootPartition');
    const file = document.files.find((each) => each.endsWith(`/${id}.xmi`));
    root = file ? resources.get(file).contents.get(0) : undefined;
  }
  if (!root || root.eClass().name !== 'Library') {
    fail(document.name, 'no Library root');
    continue;
  }
  const books = list(root.eGet('books'));
  const titles = books.map((book) => book.eGet('title'));
  if (!same(titles, document.titles)) fail(document.name, `titles ${JSON.stringify(titles)}`);
  if (root.eGet('favorite')?.eGet('title') !== document.titles.at(-1)) fail(document.name, 'the favorite is not the last book');
  const [cover, file] = document.attachments;
  const first = books[0];
  if (String(first?.eGet('cover')) !== cover) fail(document.name, `cover reads ${first?.eGet('cover')}`);
  const files = list(first?.eGet('files') ?? []).map(String);
  if (!same(files, [file, file])) fail(document.name, `files read ${JSON.stringify(files)}`);
  console.log(`${failures.some((f) => f.startsWith(document.name) || document.files.some((each) => f.startsWith(each))) ? 'FAIL' : 'ok  '} ${document.name} (${document.files.length} file(s))`);
}

if (failures.length > 0) {
  console.error(`\n${failures.length} problem(s) reading Bindery's documents with Sapwood:\n- ${failures.join('\n- ')}`);
  process.exit(1);
}
console.log(`Sapwood read and wrote back all ${manifest.documents.length} documents as Bindery saved them.`);
