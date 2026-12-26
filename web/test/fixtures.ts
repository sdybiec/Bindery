// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Test fixtures for the browser API. The files in fixtures/ were written by the desktop's XMI engine
// (SapwoodInteropFixturesTest, in com.humanfactor.emf.bindery.engine.xmi.tests): the library metamodel, Bindery's
// types package, a plain library document, and a partitioned one: its Tessera descriptor (Partitioned.library, which
// names the partition folder Library.library.partitions) and its partition files. Copied here so the web tests run without a Maven
// build; the interop check (tools/sapwood/interop.mjs) keeps reading the freshly written ones.
import { readdirSync, readFileSync } from "node:fs";
import { globalRegistry, MemoryURIHandler, type EObject, ResourceSet, URI } from "@emf-sapwood/core";
import { loadXmi } from "@emf-sapwood/xmi";

export const LIBRARY = "http://bindery.test/interop/library/1.0.0";
/** The library metamodel's next version, in which a book's `title` is its `heading`. */
export const LIBRARY_2 = "http://bindery.test/interop/library/2.0.0";

export function fixture(name: string): Uint8Array {
  return new Uint8Array(readFileSync(new URL(`fixtures/${name}`, import.meta.url)));
}

export function text(bytes: Uint8Array): string {
  return new TextDecoder().decode(bytes);
}

let registered = false;

const metamodels = new ResourceSet();

/** Registers the library metamodel and Bindery's types package in Sapwood's global registry, once. */
export async function registerLibrary(): Promise<void> {
  if (registered) {
    return;
  }
  registered = true;
  await register({ "types.ecore": fixture("types.ecore"), "library.ecore": fixture("library.ecore") });
}

/** Registers {@link LIBRARY_2} beside the first version, for a test file of its own: it is the newest from then on. */
export async function registerLibrary2(): Promise<void> {
  await registerLibrary();
  if (globalRegistry.getEPackage(LIBRARY_2) != null) {
    return;
  }
  const first = new TextDecoder().decode(fixture("library.ecore"));
  const second = first.replaceAll(LIBRARY, LIBRARY_2).replace('name="title"', 'name="heading"');
  await register({ "library2.ecore": new TextEncoder().encode(second) });
}

async function register(files: Record<string, Uint8Array>): Promise<void> {
  const resources = Object.entries(files).map(([name, bytes]) => {
    const resource = metamodels.createResource(`file:/fixtures/${name}`);
    loadXmi(resource, bytes);
    return resource;
  });
  await metamodels.resolveAll();
  // Sapwood's ResourceSet doesn't look up registered packages when it resolves a reference, so references to
  // Ecore's own types stay proxies until resolved through the registry (00-overview.md, Sapwood).
  for (const resource of resources) {
    const visit = (object: EObject) => {
      for (const feature of list(object.eClass().eAllReferences)) {
        if (feature.containment || feature.derived || feature.transient) continue;
        const value = object.eGet(feature);
        const target = (proxy: any) =>
          proxy?.eIsProxy?.() ? globalRegistry.getEObject(proxy.eProxyURI().toString()) : null;
        if (feature.many) {
          list(value).forEach((each, i) => {
            const found = target(each);
            if (found !== null) (value as any).set(i, found);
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
  for (const resource of resources) {
    globalRegistry.register(resource.contents.get(0) as any);
  }
}

export function list(value: any): any[] {
  if (value === null || value === undefined) return [];
  return typeof value.toArray === "function" ? value.toArray() : [...value];
}

/** The content of the attachment values in Library.library, as the desktop wrote it (SapwoodInteropFixturesTest). */
export const COVER = new TextEncoder().encode("not really a PNG");
export const LOG = new TextEncoder().encode("a log");
export const COVER_DIGEST = "9d243875ccf8e0cf70d797323c36fd79dc5d0e4a369fa3d29940f598636f3fb5";
export const LOG_DIGEST = "5775e775a009a883570f8738b2efba72ebd889bebd792398088abf4b78a55133";

/** Library.library and its attachment folder (FS-04, XMI storage), as the desktop stores them. */
export function library(): Record<string, Uint8Array> {
  return {
    "Library.library": fixture("Library.library"),
    [`Library.library.attachments/${COVER_DIGEST}`]: COVER,
    [`Library.library.attachments/${LOG_DIGEST}`]: LOG,
  };
}

/** The root partition of Partitioned.library, and the partition holding its book "Plain". */
export const ROOT_PARTITION = "p-3235035b-3291-45f1-9851-3d42c5e47704";
export const PLAIN_PARTITION = "p-bed09e7c-6778-4ad2-a330-9669b75fe9d0";

/** Partitioned.library, its partition files and its attachment folder (FS-03, FS-04), as the desktop stores them. */
export function partitioned(): Record<string, Uint8Array> {
  const files: Record<string, Uint8Array> = {
    "Partitioned.library": fixture("Partitioned.library"),
    [`Partitioned.library.attachments/${COVER_DIGEST}`]: COVER,
    [`Partitioned.library.attachments/${LOG_DIGEST}`]: LOG,
  };
  const folder = "Library.library.partitions/partitions";
  for (const name of readdirSync(new URL(`fixtures/${folder}`, import.meta.url))) {
    files[`${folder}/${name}`] = fixture(`${folder}/${name}`);
  }
  return files;
}

/** An in-memory store holding the fixture files under `mem:/`. */
export async function memoryWith(files: Record<string, Uint8Array>): Promise<MemoryURIHandler> {
  const memory = new MemoryURIHandler("mem");
  for (const [path, bytes] of Object.entries(files)) {
    await memory.write(URI.createURI(`mem:/${path}`), bytes);
  }
  return memory;
}

export async function stored(memory: MemoryURIHandler, path: string): Promise<string> {
  return text((await memory.read(URI.createURI(`mem:/${path}`))).contents);
}
