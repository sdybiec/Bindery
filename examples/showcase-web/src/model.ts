// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The Library model the desktop showcase edits (com.humanfactor.emf.bindery.examples.library), read from its .ecore
// files and registered with Sapwood, so documents move between the desktop and the browser unchanged.
import {
  create,
  globalRegistry,
  ResourceSet,
  type EClass,
  type EObject,
  type EPackage,
  type EStructuralFeature,
} from "@emf-sapwood/core";
import { loadXmi } from "@emf-sapwood/xmi";
import { installAttachmentConversion } from "@humanfactor/bindery-web";
import typesEcore from "../../../com.humanfactor.emf.bindery.core/model/types.ecore?raw";
import libraryEcore from "../../com.humanfactor.emf.bindery.examples.library/model/library.ecore?raw";

export const LIBRARY_NS = "http://www.humanfactor.com/bindery/examples/library/1.0.0";
const TYPES_URI = "platform:/plugin/com.humanfactor.emf.bindery.core/model/types.ecore";

let library: EPackage | null = null;

/** Registers the types and Library packages once; returns the Library package. */
export async function registerLibrary(): Promise<EPackage> {
  if (library !== null) return library;
  const set = new ResourceSet();
  const encoder = new TextEncoder();
  loadXmi(set.createResource(TYPES_URI), encoder.encode(typesEcore));
  loadXmi(set.createResource("platform:/plugin/com.humanfactor.emf.bindery.examples.library/model/library.ecore"),
    encoder.encode(libraryEcore));
  await set.resolveAll();
  // Sapwood's ResourceSet doesn't look up registered packages when it resolves a reference, so references to Ecore's
  // own types stay proxies until resolved through the registry (00-overview.md, Sapwood).
  for (const resource of set.resources) {
    const visit = (object: EObject) => {
      for (const feature of items(object.eClass().eAllReferences)) {
        if (feature.containment || feature.derived || feature.transient) continue;
        const value = object.eGet(feature);
        const target = (proxy: any) =>
          proxy?.eIsProxy?.() ? globalRegistry.getEObject(proxy.eProxyURI().toString()) : null;
        if (feature.many) {
          items(value).forEach((each, i) => {
            const found = target(each);
            if (found !== null) (value as any).set(i, found);
          });
        } else {
          const found = target(value);
          if (found !== null) object.eSet(feature, found);
        }
      }
      items(object.eContents()).forEach(visit);
    };
    items(resource.contents).forEach(visit);
  }
  for (const resource of set.resources) {
    globalRegistry.register(resource.contents.get(0) as any);
  }
  installAttachmentConversion();
  library = globalRegistry.getEPackage(LIBRARY_NS)!;
  return library;
}

/** The elements of an EList, an array or nothing. */
export function items<T = any>(value: unknown): T[] {
  if (value === null || value === undefined) return [];
  const list = value as { toArray?: () => T[] };
  return typeof list.toArray === "function" ? list.toArray() : [...(value as Iterable<T>)];
}

export function eClass(name: string): EClass {
  return library!.getEClassifier(name) as EClass;
}

export function feature(object: EObject, name: string): EStructuralFeature {
  return object.eClass().getEStructuralFeature(name)!;
}

export function get<T = unknown>(object: EObject, name: string): T {
  return object.eGet(feature(object, name)) as T;
}

export function make(name: string, values: Record<string, unknown> = {}): EObject {
  const object = create(eClass(name));
  for (const [key, value] of Object.entries(values)) object.eSet(feature(object, key), value);
  return object;
}

/** What a tree row and the editor call an element: its title or name. */
export function label(object: EObject): string {
  const type = object.eClass().name ?? "Element";
  const text = type === "Book" ? get<string>(object, "title") : get<string>(object, "name");
  return text ? `${type} ${text}` : type;
}
