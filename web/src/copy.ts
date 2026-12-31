// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Copies a model from one engine to another (Save On...).
import { create, type EObject } from "@emf-sapwood/core";

/** A copy of `root` and everything it contains, with references inside it pointing into the copy. */
export function copyOf(root: EObject): EObject {
  const copies = new Map<EObject, EObject>();
  const kept = (feature: { derived: boolean; transient: boolean; changeable: boolean }) =>
    !feature.derived && !feature.transient && feature.changeable;
  const copyTree = (object: EObject): EObject => {
    const copy = create(object.eClass());
    copies.set(object, copy);
    for (const attribute of object.eClass().eAllAttributes) {
      if (!kept(attribute) || !object.eIsSet(attribute)) continue;
      if (attribute.many) {
        const list = copy.eGet(attribute) as { add(value: unknown): void };
        for (const each of toArray(object.eGet(attribute))) list.add(each);
      } else {
        copy.eSet(attribute, object.eGet(attribute));
      }
    }
    for (const containment of object.eClass().eAllContainments) {
      if (!kept(containment) || !object.eIsSet(containment)) continue;
      if (containment.many) {
        const list = copy.eGet(containment) as { add(child: EObject): void };
        for (const child of toArray(object.eGet(containment))) list.add(copyTree(child as EObject));
      } else {
        copy.eSet(containment, copyTree(object.eGet(containment) as EObject));
      }
    }
    return copy;
  };
  const result = copyTree(root);
  for (const [original, copy] of copies) {
    for (const reference of original.eClass().eAllReferences) {
      if (reference.containment || reference.container || !kept(reference) || !original.eIsSet(reference)) continue;
      const target = (each: EObject) => copies.get(each) ?? each;
      const value = original.eGet(reference);
      if (reference.many) {
        const list = copy.eGet(reference) as { contains(o: EObject): boolean; add(o: EObject): void };
        for (const each of toArray(value)) {
          const mapped = target(each as EObject);
          if (!list.contains(mapped)) list.add(mapped);
        }
      } else if (value !== null && value !== undefined) {
        copy.eSet(reference, target(value as EObject));
      }
    }
  }
  return result;
}

function toArray(value: unknown): unknown[] {
  if (value === null || value === undefined) return [];
  const list = value as { toArray?: () => unknown[] };
  return typeof list.toArray === "function" ? list.toArray() : [...(value as Iterable<unknown>)];
}
