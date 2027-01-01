// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The folders of an EMFStore project (09-model-folders.md), read and written as the desktop's EmfStoreFolders does.
import {
  create,
  type EClass,
  type EList,
  type EObject,
  type EPackage,
  type EStructuralFeature,
  globalRegistry,
  ResourceSet,
} from "@emf-sapwood/core";
import { loadXmi } from "@emf-sapwood/xmi";
import type { Project } from "emfstore-web-client";
import { isName } from "./address.ts";

/** The model of EMFStore's folders, from its bundle org.eclipse.emf.emfstore.client.directory. */
const DIRECTORY = "http://eclipse.org/emf/emfstore/client/directory/1.0";
const ECORE = "http://www.eclipse.org/emf/2002/Ecore";
const MODEL = `<?xml version="1.0" encoding="UTF-8"?>
<ecore:EPackage xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xmlns:ecore="${ECORE}" name="directory" nsURI="${DIRECTORY}" nsPrefix="org.eclipse.emf.emfstore.client.directory">
  <eClassifiers xsi:type="ecore:EClass" name="Node" abstract="true">
    <eStructuralFeatures xsi:type="ecore:EAttribute" name="name"/>
  </eClassifiers>
  <eClassifiers xsi:type="ecore:EClass" name="Directory" eSuperTypes="#//Node">
    <eStructuralFeatures xsi:type="ecore:EReference" name="children" upperBound="-1" eType="#//Node" containment="true"/>
  </eClassifiers>
  <eClassifiers xsi:type="ecore:EClass" name="Element" eSuperTypes="#//Node">
    <eStructuralFeatures xsi:type="ecore:EReference" name="content" containment="true"/>
  </eClassifiers>
  <eClassifiers xsi:type="ecore:EClass" name="ProjectDirectory" eSuperTypes="#//Directory"/>
</ecore:EPackage>`;

/** Registers the folders' package, unless the app has it already. */
export function directoryPackage(): EPackage {
  const known = globalRegistry.getEPackage(DIRECTORY);
  if (known !== null) {
    return known;
  }
  const resource = new ResourceSet().createResource("bindery:/directory.ecore");
  loadXmi(resource, new TextEncoder().encode(MODEL));
  const loaded = resource.contents.get(0) as EPackage;
  const setType = (owner: string, name: string, type: string): void => {
    const feature = (loaded.getEClassifier(owner) as EClass).getEStructuralFeature(name) as EStructuralFeature & EObject;
    feature.eSet("eType", globalRegistry.getEObject(`${ECORE}#//${type}`));
  };
  setType("Node", "name", "EString");
  setType("Element", "content", "EObject");
  globalRegistry.register(loaded);
  return loaded;
}

/** A folder or a document of a project. */
export interface FolderItem {
  readonly path: readonly string[];
  /** Its node in the tree, or null for a document in a project without one. */
  readonly node: EObject | null;
  /** The document's root element, or null for a folder. */
  readonly root: EObject | null;
}

const isKind = (object: EObject, name: string): boolean => {
  const eClass = object.eClass();
  return eClass.ePackage?.nsURI === DIRECTORY && (eClass.name === name || eClass.eAllSuperTypes.some((each) => each.name === name));
};
const nameOf = (node: EObject): string => node.eGet("name") as string;
const contentOf = (node: EObject): EObject | null => (isKind(node, "Element") ? (node.eGet("content") as EObject | null) : null);
const childrenOf = (folder: EObject): EList<EObject> => folder.eGet("children") as EList<EObject>;

/** What a project's folders hold, as the project is now. */
export class EmfStoreFolders {
  readonly #copy: Project;
  readonly #projectName: string;

  constructor(copy: Project, projectName: string) {
    this.#copy = copy;
    this.#projectName = projectName;
  }

  /** The folder or document at a path, or null. */
  find(path: readonly string[]): FolderItem | null {
    let items: FolderItem[] | null = this.#top();
    let found: FolderItem | null = null;
    for (const name of path) {
      found = items?.find((each) => each.path.at(-1) === name) ?? null;
      if (found === null) {
        return null;
      }
      items = found.root === null ? this.#children(childrenOf(found.node!).toArray(), found.path, null) : null;
    }
    return found;
  }

  documents(): FolderItem[] {
    const result: FolderItem[] = [];
    const collect = (items: FolderItem[]): void => {
      for (const item of items) {
        if (item.root !== null) {
          result.push(item);
        } else {
          collect(this.#children(childrenOf(item.node!).toArray(), item.path, null));
        }
      }
    };
    collect(this.#top());
    return result;
  }

  /** Whether a document can be at a path: no folder is there, and no document is above it. */
  canStore(path: readonly string[]): boolean {
    const there = path.length === 0 ? null : this.find(path);
    return path.length > 0 && !(there !== null && there.root === null) &&
      path.slice(1).every((_, i) => (this.find(path.slice(0, i + 1))?.root ?? null) === null);
  }

  /** Stores a document at a path that `canStore` accepts, in place of the one there, and creates missing folders. */
  store(path: readonly string[], root: EObject): void {
    const top = this.#copy.resource.contents;
    detach(root);
    const existing = this.find(path);
    if (existing !== null) {
      if (existing.node !== null) {
        existing.node.eSet("content", root);
      } else {
        top.remove(existing.root!);
        top.add(root);
      }
      return;
    }
    const trees = top.toArray().filter((each) => isKind(each, "ProjectDirectory"));
    let folder = trees.sort((a, b) => compare(this.#id(a), this.#id(b)))[0];
    if (folder === undefined) {
      const only = this.#top().find((each) => each.node === null);
      folder = this.#node("ProjectDirectory");
      top.add(folder);
      if (only !== undefined) {
        this.#file(folder, only.path[0], only.root!);
      }
    }
    for (const [i, name] of path.slice(0, -1).entries()) {
      const found = this.find(path.slice(0, i + 1));
      if (found !== null) {
        folder = found.node!;
      } else {
        const made = this.#node("Directory", name);
        childrenOf(folder).add(made);
        folder = made;
      }
    }
    this.#file(folder, path.at(-1)!, root);
  }

  #file(folder: EObject, name: string, root: EObject): void {
    const element = this.#node("Element", name);
    childrenOf(folder).add(element);
    detach(root);
    element.eSet("content", root);
  }

  #node(kind: string, name?: string): EObject {
    const node = create(directoryPackage().getEClassifier(kind) as EClass);
    if (name !== undefined) {
      node.eSet("name", name);
    }
    return node;
  }

  #id(element: EObject): string {
    return this.#copy.elementId(element) ?? "";
  }

  /** The top of the project: what is in its tree's root, and anything a merge left beside that. */
  #top(): FolderItem[] {
    const nodes: EObject[] = [];
    let unfiled: EObject | null = null;
    for (const element of this.#copy.resource.contents) {
      if (isKind(element, "ProjectDirectory")) {
        nodes.push(...childrenOf(element));
      } else if (isKind(element, "Node")) {
        nodes.push(element);
      } else {
        unfiled ??= element;
      }
    }
    return this.#children(nodes, [], unfiled);
  }

  #children(nodes: readonly EObject[], folder: readonly string[], unfiled: EObject | null): FolderItem[] {
    // A document whose root element another user moved or deleted is no document.
    const present = nodes.filter((node) => nameOf(node) != null && !(isKind(node, "Element") && contentOf(node) === null));
    const taken = new Set(present.map(nameOf));
    const names = new Map<EObject, string>();
    const used = new Set<string>();
    for (const node of [...present].sort((a, b) => compare(this.#id(a), this.#id(b)))) {
      const name = nameOf(node);
      names.set(node, used.has(name) ? free(name, taken) : name);
      used.add(name);
    }
    const items: FolderItem[] = [];
    if (unfiled !== null) {
      const name = documentName(this.#projectName);
      items.push({ path: [taken.has(name) ? free(name, taken) : name], node: null, root: unfiled });
    }
    for (const node of present) {
      items.push({ path: [...folder, names.get(node)!], node, root: contentOf(node) });
    }
    return items;
  }
}

/** Takes an element out of its resource: as in EMF, one that gets a container otherwise stays among its contents too. */
function detach(root: EObject): void {
  if (root.eContainer() === null) {
    root.eResource()?.contents.remove(root);
  }
}

/** The name of the document in a project that has no folders. */
function documentName(projectName: string): string {
  const name = projectName.replaceAll("/", "-");
  return isName(name) ? name : "Document";
}

/** The order of Java's strings, so that all clients give duplicate names the same numbers. */
function compare(a: string, b: string): number {
  return a < b ? -1 : a > b ? 1 : 0;
}

function free(name: string, taken: Set<string>): string {
  for (let number = 2; ; number++) {
    const candidate = `${name} (${number})`;
    if (!taken.has(candidate)) {
      taken.add(candidate);
      return candidate;
    }
  }
}
