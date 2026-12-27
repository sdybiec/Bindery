// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The values a conflict is over (05-browser.md, Conflict resolution; SH-09): for each feature of a conflicting element
// that both the local copy's pending operations and the server's incoming ones change, the value the model has now and
// the value the server's versions give it, as the desktop's EmfConflict reads them from the server's project. The
// browser's workspace gives operations rather than the server's project, so the server's value is worked out from them:
// a single value is the last incoming operation's, and a list is the model's with the pending operations undone and the
// incoming ones done.

import { ECORE_NS_URI, EDataType, EEnum, EReference, type EObject, type EStructuralFeature } from "@emf-sapwood/core";

/** A feature both sides of a conflict changed: the value the model has (`mine`) and the server's (`theirs`). */
export interface VellumConflictFeature {
  readonly feature: EStructuralFeature;
  /** The model's value: an array for a many-valued feature. */
  readonly mine: unknown;
  /**
   * The value the server's versions give the feature: an array for a many-valued feature. An object the local copy
   * doesn't have, such as one the other user created, is `undefined`.
   */
  readonly theirs: unknown;
}

export interface Operation {
  readonly op?: string;
  readonly element?: unknown;
  readonly feature?: unknown;
  readonly subOperations?: readonly unknown[];
  readonly isAdd?: boolean;
  readonly index?: number;
  readonly values?: readonly unknown[];
  readonly oldIndex?: number;
  readonly newIndex?: number;
  readonly newValue?: unknown;
}

const SINGLE = new Set(["attribute", "singleRef"]);
const LIST = new Set(["multiAttr", "multiRef", "moveAttr", "moveRef"]);

/** A value in a list being worked out: one the model has, or one an operation carries in Vellum's wire form. */
export type Entry = { readonly value: unknown } | { readonly wire: unknown };

/**
 * The features of `object` (whose ID is `id`) that the `local` operations and the `incoming` ones both change, with
 * mine and theirs. `local` are all the operations the server hasn't received, in order, and `incoming` the conflicting
 * ones the server sent. `resolve` finds an object of the local copy by ID. Maps and feature maps aren't listed.
 */
export function conflictFeatures(object: EObject, id: string, local: readonly unknown[], incoming: readonly unknown[],
  resolve: (id: string) => EObject | null): VellumConflictFeature[] {
  const mine = flatten(local).filter((each) => each.element === id && typeof each.feature === "string");
  const theirs = flatten(incoming).filter((each) => each.element === id && typeof each.feature === "string");
  const result: VellumConflictFeature[] = [];
  for (const name of new Set(mine.map((each) => each.feature as string))) {
    const feature = object.eClass().getEStructuralFeature(name);
    const ours = mine.filter((each) => each.feature === name);
    const others = theirs.filter((each) => each.feature === name);
    if (feature == null || others.length === 0) {
      continue;
    }
    if (feature.many) {
      if (![...ours, ...others].every((each) => LIST.has(each.op ?? ""))) {
        continue;
      }
      const now = [...(object.eGet(feature) as Iterable<unknown>)];
      const list: Entry[] = now.map((value) => ({ value }));
      for (const operation of [...ours].reverse()) {
        undo(list, operation);
      }
      for (const operation of others) {
        apply(list, operation);
      }
      result.push({ feature, mine: now, theirs: list.map((entry) => valueOf(feature, entry, resolve)) });
    } else {
      const last = others[others.length - 1];
      if (!SINGLE.has(last.op ?? "")) {
        continue;
      }
      result.push({ feature, mine: object.eGet(feature), theirs: valueOf(feature, { wire: last.newValue }, resolve) });
    }
  }
  return result;
}

/** The operations, with each composite's in its place. */
export function flatten(operations: readonly unknown[]): Operation[] {
  const out: Operation[] = [];
  for (const each of operations) {
    const operation = each as Operation;
    if (operation.op === "composite") {
      out.push(...flatten(operation.subOperations ?? []));
    } else {
      out.push(operation);
    }
  }
  return out;
}

/** Does a list operation to `list`. */
function apply(list: Entry[], operation: Operation): void {
  if (operation.op === "moveAttr" || operation.op === "moveRef") {
    move(list, operation.oldIndex ?? 0, operation.newIndex ?? 0);
  } else if (operation.isAdd) {
    list.splice(clamp(operation.index, list.length), 0, ...(operation.values ?? []).map((wire) => ({ wire })));
  } else {
    list.splice(clamp(operation.index, list.length), (operation.values ?? []).length);
  }
}

/** Undoes a list operation on `list`. */
function undo(list: Entry[], operation: Operation): void {
  if (operation.op === "moveAttr" || operation.op === "moveRef") {
    move(list, operation.newIndex ?? 0, operation.oldIndex ?? 0);
  } else if (operation.isAdd) {
    list.splice(clamp(operation.index, list.length), (operation.values ?? []).length);
  } else {
    list.splice(clamp(operation.index, list.length), 0, ...(operation.values ?? []).map((wire) => ({ wire })));
  }
}

function move(list: Entry[], from: number, to: number): void {
  if (from < 0 || from >= list.length) {
    return;
  }
  const [entry] = list.splice(from, 1);
  list.splice(clamp(to, list.length), 0, entry);
}

function clamp(index: number | undefined, length: number): number {
  return Math.min(Math.max(index ?? 0, 0), length);
}

/** An entry's value: the model's own, or an operation's read as `@emf-vellum/sapwood` writes it back. */
export function valueOf(feature: EStructuralFeature, entry: Entry, resolve: (id: string) => EObject | null): unknown {
  if ("value" in entry) {
    return entry.value;
  }
  const wire = entry.wire;
  if (wire == null) {
    return null;
  }
  if (feature instanceof EReference) {
    return typeof wire === "string" ? resolve(wire) ?? undefined : undefined;
  }
  const v = (wire as { v?: unknown }).v;
  const type = feature.eType;
  if (type instanceof EEnum) {
    return type.getEEnumLiteral(String(v)) ?? undefined;
  }
  if (type instanceof EDataType && type.ePackage?.nsURI !== ECORE_NS_URI && typeof v === "string") {
    const factory = type.ePackage!.eGet("eFactoryInstance") as { createFromString(type: EDataType, text: string): unknown };
    return factory.createFromString(type, v);
  }
  return v;
}
