// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Making one element of several that share a key (06-keys.md, Combining), as the desktop's KeyCombination does, and
// replacing elements by one kept. Internal to keys.ts, except EDocumentKeyDifference.
import {
  createFeatureMapEntry, Decimal, type EAttribute, type EList, type EObject, type EReference, type EStructuralFeature,
  type FeatureMap, type FeatureMapEntry,
} from "@emf-sapwood/core";
import { EDocumentAttachment } from "./attachments.ts";

/**
 * A feature that elements to be combined have different values of (06-keys.md, Combining), from
 * `EDocumentDuplicateKey.getDifferences`.
 */
export class EDocumentKeyDifference {
  readonly feature: EStructuralFeature;
  /** For a map, the key whose entries differ, and otherwise null. */
  readonly key: unknown;
  /**
   * The elements whose values differ, one for each value, with the element to keep first if it has one. Where
   * {@link readOnly}, the element to keep, if it has the feature, and those whose value is lost.
   */
  readonly elements: readonly EObject[];
  /** Whether the kept element's value can't be changed, so there is nothing to choose. */
  readonly readOnly: boolean;

  constructor(feature: EStructuralFeature, key: unknown, elements: readonly EObject[], readOnly: boolean) {
    this.feature = feature;
    this.key = key;
    this.elements = Object.freeze([...elements]);
    this.readOnly = readOnly;
    Object.freeze(this);
  }

  /** Whether `other` is about the same feature and, for a map, the same key. The elements may be others. */
  isAbout(other: EDocumentKeyDifference): boolean {
    return this.feature === other.feature && exact(this.key) === exact(other.key);
  }
}

/** What one element has where only one can be kept: a feature's value, or a map's entry for a key. */
interface Held {
  readonly element: EObject;
  readonly value: unknown;
}

type Choose = (difference: EDocumentKeyDifference) => EObject | null | undefined;

export class KeyCombination {
  readonly #keys: readonly EAttribute[];
  readonly #kept: EObject;
  readonly #dropped: readonly EObject[];
  /** The element to keep, then the others. */
  readonly #all: readonly EObject[];

  constructor(keys: readonly EAttribute[], kept: EObject, dropped: Iterable<EObject>) {
    this.#keys = keys;
    this.#kept = kept;
    this.#dropped = [...dropped];
    this.#all = [kept, ...this.#dropped];
  }

  getDifferences(): EDocumentKeyDifference[] {
    const differences: EDocumentKeyDifference[] = [];
    const add = (feature: EStructuralFeature, key: unknown, held: readonly Held[]) => {
      if (held.length > 1) {
        differences.push(difference(feature, key, held));
      }
    };
    for (const feature of this.#features()) {
      if (!this.#isWritable(feature)) {
        const losing = this.#dropped.filter((element) => this.#loses(element, feature));
        if (losing.length > 0) {
          const elements = has(this.#kept, feature) ? [this.#kept, ...losing] : losing;
          differences.push(new EDocumentKeyDifference(feature, null, elements, true));
        }
      } else if (isMap(feature)) {
        this.#mapKeys(feature).forEach((key) => add(feature, key, distinct(feature, this.#entries(feature, key))));
      } else if (!feature.many) {
        add(feature, null, distinct(feature, this.#values(feature)));
      }
    }
    return differences;
  }

  /** Gives the kept element what the others have. They are left to be deleted. */
  fill(choose: Choose, roots: readonly EObject[]): void {
    for (const feature of this.#features()) {
      if (!this.#isWritable(feature)) {
        continue;
      }
      if (feature.isFeatureMap) {
        this.#dropped.forEach((element) => this.#addEntries(element, feature));
      } else if (isMap(feature)) {
        this.#mapKeys(feature).forEach((key) => this.#fillEntry(feature, key, choose, roots));
      } else if (feature.many) {
        this.#dropped.forEach((element) => this.#addValues(element, feature));
      } else {
        this.#fillValue(feature, choose, roots);
      }
    }
  }

  #fillValue(feature: EStructuralFeature, choose: Choose, roots: readonly EObject[]): void {
    const held = this.#values(feature);
    const winner = pick(feature, null, held, choose);
    if (winner === null) {
      return;
    }
    if (isContainment(feature)) {
      replaceOthers(winner, held, roots);
    }
    if (winner.element !== this.#kept) {
      this.#kept.eSet(feature, winner.value);
    }
  }

  #fillEntry(feature: EStructuralFeature, key: unknown, choose: Choose, roots: readonly EObject[]): void {
    const held = this.#entries(feature, key);
    const winner = pick(feature, key, held, choose);
    if (winner === null) {
      return;
    }
    const entries = list(this.#kept, feature);
    const index = held[0].element === this.#kept ? entries.indexOf(held[0].value) : entries.size;
    replaceOthers(winner, held, roots);
    if (winner.element !== this.#kept) {
      entries.addAt(index, winner.value);
    }
  }

  /** Moves what a list contains, and adds to one that contains nothing the values only `element`'s has. */
  #addValues(element: EObject, feature: EStructuralFeature): void {
    if (!has(element, feature)) {
      return;
    }
    const joined = list(this.#kept, feature);
    if (isContainment(feature)) {
      // One at a time: Vellum can't record several that move from one container to another at once.
      values(element, feature).forEach((value) => joined.add(value));
      return;
    }
    const matched = values(this.#kept, feature);
    for (const value of values(element, feature)) {
      if (!this.#isBetweenThem(element, value) && !removeEqual(matched, feature, this.#own(element, value))) {
        joined.add(this.#own(element, value));
      }
    }
  }

  #addEntries(element: EObject, map: EStructuralFeature): void {
    if (!has(element, map)) {
      return;
    }
    const joined = this.#kept.eGet(map) as FeatureMap;
    const matched = values<FeatureMapEntry>(this.#kept, map);
    for (const { eStructuralFeature: feature, value } of values<FeatureMapEntry>(element, map)) {
      if (isContainment(feature)) {
        // Taken out first: an entry is in one map, and its object in one container.
        disconnect(element, feature as EReference, value as EObject);
        joined.add(createFeatureMapEntry(feature, value));
      } else if (!this.#isBetweenThem(element, value)) {
        const own = this.#own(element, value);
        const at = matched.findIndex((each) => each.eStructuralFeature === feature && equal(feature, each.value, own));
        if (at < 0) {
          joined.add(createFeatureMapEntry(feature, own));
        } else {
          matched.splice(at, 1);
        }
      }
    }
  }

  /** The features to combine: not the keys, which are the same, nor what is computed or not stored. */
  #features(): EStructuralFeature[] {
    const features = new Set(this.#all.flatMap((element) => [...element.eClass().eAllStructuralFeatures]));
    return [...features].filter((feature) => isStored(feature) && !this.#keys.includes(feature as EAttribute));
  }

  #isWritable(feature: EStructuralFeature): boolean {
    return has(this.#kept, feature) && feature.changeable &&
      !(feature === this.#kept.eClass().eIDAttribute && this.#kept.eIsSet(feature));
  }

  /** Whether the kept element, which can't be given `element`'s value, doesn't have it. */
  #loses(element: EObject, feature: EStructuralFeature): boolean {
    const kept = this.#kept;
    if (!has(element, feature) || !element.eIsSet(feature)) {
      return false;
    }
    if (!has(kept, feature)) {
      return true;
    }
    if (feature.isFeatureMap) {
      return !equalEntries(kept, element, feature);
    }
    if (feature.many) {
      const matched = values(kept, feature);
      return values(element, feature).some((value) => !this.#isBetweenThem(element, value) &&
        !removeEqual(matched, feature, this.#own(element, value)));
    }
    const value = element.eGet(feature);
    return !this.#isBetweenThem(element, value) &&
      !(kept.eIsSet(feature) && equal(feature, kept.eGet(feature), this.#own(element, value)));
  }

  /** Each element's value of a feature that has one, for those that have it set. */
  #values(feature: EStructuralFeature): Held[] {
    return this.#all.filter((element) => has(element, feature) && element.eIsSet(feature) &&
        !this.#isBetweenThem(element, element.eGet(feature)))
      .map((element) => ({ element, value: this.#own(element, element.eGet(feature)) }));
  }

  #mapKeys(feature: EStructuralFeature): unknown[] {
    const keys = new Map<string, unknown>();
    for (const element of this.#all.filter((each) => has(each, feature))) {
      for (const key of values<EObject>(element, feature).map((entry) => entry.eGet("key"))) {
        if (!keys.has(exact(key))) {
          keys.set(exact(key), key);
        }
      }
    }
    return [...keys.values()];
  }

  #entries(feature: EStructuralFeature, key: unknown): Held[] {
    return this.#all.filter((element) => has(element, feature)).flatMap((element) => {
      const entry = values<EObject>(element, feature).find((each) => exact(each.eGet("key")) === exact(key));
      return entry === undefined ? [] : [{ element, value: entry }];
    });
  }

  /** Whether a value is another of the elements to combine: a reference between them says nothing once they are one. */
  #isBetweenThem(element: EObject, value: unknown): boolean {
    return value !== element && this.#all.includes(value as EObject);
  }

  /** An element's reference to itself is one to the kept element. */
  #own(element: EObject, value: unknown): unknown {
    return value === element ? this.#kept : value;
  }
}

function difference(feature: EStructuralFeature, key: unknown, held: readonly Held[]): EDocumentKeyDifference {
  return new EDocumentKeyDifference(feature, key, held.map((each) => each.element), false);
}

function pick(feature: EStructuralFeature, key: unknown, held: readonly Held[], choose: Choose): Held | null {
  const different = distinct(feature, held);
  if (different.length < 2) {
    return different[0] ?? null;
  }
  const chosen = choose(difference(feature, key, different));
  return different.find((each) => each.element === chosen) ?? different[0];
}

/** Deletes the contained objects that lost their place to `winner`, which takes over references to them. */
function replaceOthers(winner: Held, held: readonly Held[], roots: readonly EObject[]): void {
  const others = held.filter((each) => each.element !== winner.element && each.value != null);
  replace(winner.value as EObject | null, new Set(others.map((each) => each.value as EObject)), roots);
}

function distinct(feature: EStructuralFeature, held: readonly Held[]): Held[] {
  const different: Held[] = [];
  for (const each of held) {
    if (!different.some((other) => equal(feature, other.value, each.value))) {
      different.push(each);
    }
  }
  return different;
}

function removeEqual(from: unknown[], feature: EStructuralFeature, value: unknown): boolean {
  const at = from.findIndex((each) => equal(feature, each, value));
  if (at >= 0) {
    from.splice(at, 1);
  }
  return at >= 0;
}

/** Whether two values are the same: attributes by value, references by target, contained objects by content. */
function equal(feature: EStructuralFeature, one: unknown, other: unknown): boolean {
  if (one === other) {
    return true;
  }
  if (one == null || other == null) {
    return one == other;
  }
  if (!feature.isReference) {
    return one instanceof Uint8Array && other instanceof Uint8Array
      ? one.length === other.length && one.every((byte, i) => byte === other[i])
      : exact(one) === exact(other);
  }
  const [left, right] = [one as EObject, other as EObject];
  if (left.eIsProxy() && right.eIsProxy()) {
    return String(left.eProxyURI()) === String(right.eProxyURI());
  }
  return isContainment(feature) && equalContent(left, right);
}

function equalContent(one: EObject, other: EObject): boolean {
  return one.eClass() === other.eClass() && one.eClass().eAllStructuralFeatures.filter(isStored).every((feature) => {
    if (one.eIsSet(feature) !== other.eIsSet(feature)) {
      return false;
    }
    if (feature.isFeatureMap) {
      return equalEntries(one, other, feature);
    }
    if (!feature.many) {
      return equal(feature, one.eGet(feature), other.eGet(feature));
    }
    const [left, right] = [values(one, feature), values(other, feature)];
    return left.length === right.length && left.every((each, i) => equal(feature, each, right[i]));
  });
}

function equalEntries(one: EObject, other: EObject, map: EStructuralFeature): boolean {
  const [left, right] = [values<FeatureMapEntry>(one, map), values<FeatureMapEntry>(other, map)];
  return left.length === right.length && left.every(({ eStructuralFeature: feature, value }, i) =>
    feature === right[i].eStructuralFeature && equal(feature, value, right[i].value));
}

function isStored(feature: EStructuralFeature): boolean {
  return !feature.derived && !feature.transient && !(feature.isReference && (feature as EReference).container);
}

function has(element: EObject, feature: EStructuralFeature): boolean {
  return element.eClass().eAllStructuralFeatures.includes(feature);
}

function isContainment(feature: EStructuralFeature): boolean {
  return feature.isReference && (feature as EReference).containment;
}

function isMap(feature: EStructuralFeature): boolean {
  return feature.many && isContainment(feature) &&
    (feature as EReference).eReferenceType?.instanceClassName === "java.util.Map$Entry";
}

function list(element: EObject, feature: EStructuralFeature): EList<unknown> {
  return element.eGet(feature) as EList<unknown>;
}

/** Deletes these elements with everything in them, and points the references to them at `kept`, if there is one. */
export function replace(kept: EObject | null, others: ReadonlySet<EObject>, roots: readonly EObject[]): void {
  if (others.size === 0) {
    return;
  }
  // Everything that goes, and the references to it from what stays, before anything changes.
  const going = new Set(everything(others));
  const usages: { readonly holder: EObject; readonly reference: EReference; readonly target: EObject }[] = [];
  for (const holder of everything(roots)) {
    if (!going.has(holder)) {
      for (const each of holder.eClass().eAllReferences) {
        if (!each.containment && !each.container && holder.eIsSet(each)) {
          const targets = each.many ? values<EObject>(holder, each) : [holder.eGet(each) as EObject];
          targets.filter((target) => going.has(target))
            .forEach((target) => usages.push({ holder, reference: each, target }));
        }
      }
    }
  }
  for (const usage of usages) {
    if (kept !== null && usage.holder !== kept && others.has(usage.target)) {
      point(usage.holder, usage.reference, usage.target, kept);
    }
  }
  for (const { holder, reference: each, target } of usages) {
    if (each.changeable) {
      disconnect(holder, each, target);
    }
  }
  others.forEach(remove);
}

/** Points a reference to `from` at `to`, if it can hold it; deleting `from` clears it if not. */
function point(holder: EObject, reference: EReference, from: EObject, to: EObject): void {
  if (!reference.changeable || reference.derived || !reference.eReferenceType!.isInstance(to)) {
    return;
  }
  const opposite = reference.eOpposite;
  if (opposite !== null && !opposite.many && to.eIsSet(opposite)) {
    return; // the kept element has one of its own there
  }
  if (!reference.many) {
    holder.eSet(reference, to);
    return;
  }
  const list = holder.eGet(reference) as EList<EObject>;
  const index = list.indexOf(from);
  if (index >= 0 && !list.contains(to)) {
    list.set(index, to);
  }
}

/** Takes `target` out of a reference, if it is still there. */
function disconnect(holder: EObject, reference: EReference, target: EObject): void {
  if (reference.many) {
    (holder.eGet(reference) as EList<EObject>).remove(target);
  } else if (holder.eGet(reference) === target) {
    holder.eSet(reference, null);
  }
}

/** Takes an element out of what contains it, and out of its resource. */
function remove(element: EObject): void {
  const container = element.eContainer();
  if (container !== null) {
    disconnect(container, element.eContainmentFeature()!, element);
  }
  element.eResource()?.contents.remove(element);
}

/** These elements and everything in them, each once and before its contents. Proxies are left out. */
export function* everything(roots: Iterable<EObject>): Generator<EObject> {
  const seen = new Set<EObject>(); // a child in a resource of its own is reached twice
  const pending = [...roots].reverse();
  while (pending.length > 0) {
    const element = pending.pop()!;
    if (!element.eIsProxy() && !seen.has(element)) {
      seen.add(element);
      yield element;
      const contents = element.eContents();
      for (let i = contents.length - 1; i >= 0; i--) {
        pending.push(contents[i]);
      }
    }
  }
}

export function values<T>(object: EObject, feature: EStructuralFeature | string): T[] {
  return [...object.eGet(feature) as Iterable<T>];
}

const identities = new WeakMap<object, number>();
let lastIdentity = 0;

/** A value that isn't text, as a text that only an equal value has: equal as Java's `equals` says. */
export function exact(value: unknown): string {
  if (value === null || value === undefined) {
    return "-";
  }
  if (value instanceof Date) {
    return `t${value.getTime()}`;
  }
  if (value instanceof Decimal) {
    return `d${value.unscaledValue}e${value.scale}`;
  }
  if (value instanceof EDocumentAttachment) {
    return `a${value}`;
  }
  if (typeof value === "object") {
    let identity = identities.get(value);
    if (identity === undefined) {
      identities.set(value, identity = ++lastIdentity);
    }
    return `o${identity}`;
  }
  return `${typeof value} ${Object.is(value, -0) ? "-0" : String(value)}`;
}
