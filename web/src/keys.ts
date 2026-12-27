// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Business keys in the browser (06-keys.md): the key policy of each reference and the check for elements that share a
// key, as com.humanfactor.emf.bindery.keys has them on the desktop. docs/spec/keys.json holds examples that
// both are tested on.
import {
  Decimal, EAttribute, EClass, EReference, type EAnnotation, type EList, type EObject, type EPackage,
  type EStructuralFeature,
} from "@emf-sapwood/core";
import { EDocumentAttachment } from "./attachments.ts";

/** The source of the annotation on a reference, whose details {@link parseKeySettings} reads. */
export const KEY_ANNOTATION = "http://humanfactor.com/emf/conflict";

// Each list goes from the loosest value to the strictest: EDocumentKeyPolicies compares them.
const SCOPES = ["owner", "document"] as const;
const COMPARISONS = ["exact", "ignoreCase", "normalized"] as const;
const EMPTY_KEYS = ["ignore", "compare"] as const;
const ON_DUPLICATE = ["allow", "warn", "conflict", "reject"] as const;

/** Which elements are compared: those of one owner's list, or of the reference across the document. */
export type EDocumentKeyScope = typeof SCOPES[number];
/**
 * When two texts are equal: the same text, whatever their case, or also whatever spaces they start with, end with or
 * repeat. Values that aren't text are always compared exactly.
 */
export type EDocumentKeyComparison = typeof COMPARISONS[number];
/** Whether elements whose keys are all unset or blank are compared. One with only some keys set always is. */
export type EDocumentEmptyKeys = typeof EMPTY_KEYS[number];
/** What a duplicate means: nothing, a warning, the user must decide it before a commit, or it can't be committed. */
export type EDocumentOnDuplicate = typeof ON_DUPLICATE[number];

/** What one source says about a reference's key policy. A setting left out is left to the sources before it. */
export interface EDocumentKeySettings {
  /** The names of the key attributes. */
  readonly keys?: readonly string[];
  readonly scope?: EDocumentKeyScope;
  readonly comparison?: EDocumentKeyComparison;
  readonly emptyKeys?: EDocumentEmptyKeys;
  readonly onDuplicate?: EDocumentOnDuplicate;
}

/** Says a setting is wrong; {@link EDocumentKeyPolicies.getProblems} reports its message. */
export class EDocumentKeySettingsError extends Error {
  override readonly name = "EDocumentKeySettingsError";
}

const DETAILS = {
  "key.scope": SCOPES,
  "key.compare": COMPARISONS,
  "key.empty": EMPTY_KEYS,
  "key.onDuplicate": ON_DUPLICATE,
} as const;

/**
 * Reads settings written as text, as the annotation and a project's settings are: `key`, names separated by spaces,
 * `key.scope`, `key.compare`, `key.empty` and `key.onDuplicate`. A blank value says nothing, and a detail that isn't
 * about keys, such as `order`, is left alone.
 * @throws EDocumentKeySettingsError if a value, or a detail that starts with `key.`, isn't one of those
 */
export function parseKeySettings(details: ReadonlyMap<string, string | null>): EDocumentKeySettings {
  for (const detail of details.keys()) {
    if (detail.startsWith("key.") && !Object.hasOwn(DETAILS, detail)) {
      throw new EDocumentKeySettingsError(`"${detail}" isn't a key setting`);
    }
  }
  const value = <D extends keyof typeof DETAILS>(detail: D): (typeof DETAILS)[D][number] | undefined => {
    const text = strip(details.get(detail) ?? "");
    const values: readonly string[] = DETAILS[detail];
    if (text !== "" && !values.includes(text)) {
      throw new EDocumentKeySettingsError(`"${text}" isn't a value of ${detail}, which can be ${values.join(", ")}`);
    }
    return text === "" ? undefined : text as (typeof DETAILS)[D][number];
  };
  const keys = strip(details.get("key") ?? "").split(/[ \t\n\v\f\r]+/).filter((name) => name !== "");
  return {
    keys: keys.length === 0 ? undefined : [...new Set(keys)],
    scope: value("key.scope"),
    comparison: value("key.compare"),
    emptyKeys: value("key.empty"),
    onDuplicate: value("key.onDuplicate"),
  };
}

/** What makes two elements of one many-valued reference duplicates, and what to do about them. */
export class EDocumentKeyPolicy {
  readonly reference: EReference;
  /** The single-valued attributes compared, all together; at least one. */
  readonly keys: readonly EAttribute[];
  readonly scope: EDocumentKeyScope;
  readonly comparison: EDocumentKeyComparison;
  readonly emptyKeys: EDocumentEmptyKeys;
  readonly onDuplicate: EDocumentOnDuplicate;

  constructor(reference: EReference, keys: readonly EAttribute[], scope: EDocumentKeyScope = "owner",
    comparison: EDocumentKeyComparison = "exact", emptyKeys: EDocumentEmptyKeys = "ignore",
    onDuplicate: EDocumentOnDuplicate = "warn") {
    if (keys.length === 0) {
      throw new RangeError("A key policy needs at least one key");
    }
    this.reference = reference;
    this.keys = Object.freeze([...keys]);
    this.scope = scope;
    this.comparison = comparison;
    this.emptyKeys = emptyKeys;
    this.onDuplicate = onDuplicate;
    Object.freeze(this);
  }

  /**
   * Whether two elements with these values have the same key.
   * @param one an element's value of each of {@link keys}, in their order, null for one that is unset
   * @param other another element's, the same way
   */
  isSameKey(one: readonly unknown[], other: readonly unknown[]): boolean {
    return this.comparable(one) === this.comparable(other);
  }

  /** The values as they are compared: the same text exactly when the keys are the same. @internal */
  comparable(values: readonly unknown[]): string {
    return JSON.stringify(values.map((value, i) => isText(this.keys[i], value) ? `s${this.#text(value)}` : exact(value)));
  }

  #text(text: string): string {
    if (this.comparison === "exact") {
      return text;
    }
    const spaced = this.comparison === "normalized" ? text.split(SPACES).filter((word) => word !== "").join(" ") : text;
    // Upper case first: "ß" and "SS", or the two forms of the Greek "s", are then the same.
    return spaced.toUpperCase().toLowerCase();
  }
}

/** Where a setting comes from, each source overriding the ones before it. */
export type EDocumentKeySource = "metamodel" | "annotation" | "project" | "code";

/** A mistake in what one source says about a reference's keys. All that source says about it is ignored. */
export interface EDocumentKeyProblem {
  readonly reference: EReference;
  readonly source: EDocumentKeySource;
  /** What is wrong, naming the reference. */
  readonly message: string;
}

/**
 * Gives a source's settings for a reference, or null for one it says nothing about. It may throw what
 * {@link parseKeySettings} throws.
 */
export type EDocumentKeySettingsProvider = (reference: EReference) => EDocumentKeySettings | null | undefined;

interface Resolved {
  readonly policy: EDocumentKeyPolicy | null;
  readonly problems: readonly EDocumentKeyProblem[];
}

/**
 * The key policy of each reference (06-keys.md, The key policy), from four sources, each overriding the ones before it
 * setting by setting: the reference's `eKeys`, the annotation on it, the project's settings, and the application's
 * code. Code can only make a policy stricter, because nobody else sees it.
 *
 * Policies are remembered, so when a metamodel or a project's settings change, make a new one.
 */
export class EDocumentKeyPolicies {
  readonly #project: EDocumentKeySettingsProvider | null;
  readonly #code: EDocumentKeySettingsProvider | null;
  readonly #resolved = new Map<EReference, Resolved>();

  constructor(sources: {
    readonly project?: EDocumentKeySettingsProvider | null;
    readonly code?: EDocumentKeySettingsProvider | null;
  } = {}) {
    this.#project = sources.project ?? null;
    this.#code = sources.code ?? null;
  }

  /** The reference's key policy, or null if it has no keys. */
  getPolicy(reference: EReference): EDocumentKeyPolicy | null {
    return this.#resolve(reference).policy;
  }

  /** The mistakes in what is said about the references of these packages and their subpackages. */
  getProblems(packages: Iterable<EPackage>): EDocumentKeyProblem[] {
    const problems: EDocumentKeyProblem[] = [];
    for (const each of packages) {
      for (const classifier of values<EObject>(each, "eClassifiers")) {
        if (classifier instanceof EClass) {
          for (const feature of values<EStructuralFeature>(classifier, "eStructuralFeatures")) {
            if (feature instanceof EReference) {
              problems.push(...this.#resolve(feature).problems);
            }
          }
        }
      }
      problems.push(...this.getProblems(values<EPackage>(each, "eSubpackages")));
    }
    return problems;
  }

  #resolve(reference: EReference): Resolved {
    let known = this.#resolved.get(reference);
    if (known === undefined) {
      known = resolve(reference, this.#project, this.#code);
      this.#resolved.set(reference, known);
    }
    return known;
  }
}

function resolve(reference: EReference, project: EDocumentKeySettingsProvider | null,
  code: EDocumentKeySettingsProvider | null): Resolved {
  const problems: EDocumentKeyProblem[] = [];
  let keys: readonly EAttribute[] = [];
  let scope: EDocumentKeyScope = "owner";
  let comparison: EDocumentKeyComparison = "exact";
  let emptyKeys: EDocumentEmptyKeys = "ignore";
  let onDuplicate: EDocumentOnDuplicate = "warn";

  const read = (source: EDocumentKeySource, reading: () => void) => {
    try {
      reading();
    } catch (e) {
      if (!(e instanceof EDocumentKeySettingsError)) {
        throw e;
      }
      const owner = reference.eContainingClass;
      const name = owner === null ? reference.name : `${owner.name}.${reference.name}`;
      problems.push({ reference, source, message: `${name}: ${e.message}` });
    }
  };
  const override = (settings: EDocumentKeySettings | null | undefined) => {
    if (isSilent(settings)) {
      return;
    }
    keys = named(reference, settings) ?? keys; // before anything else is taken: a mistake here takes nothing
    scope = settings.scope ?? scope;
    comparison = settings.comparison ?? comparison;
    emptyKeys = settings.emptyKeys ?? emptyKeys;
    onDuplicate = settings.onDuplicate ?? onDuplicate;
  };
  const tighten = (settings: EDocumentKeySettings | null | undefined) => {
    if (isSilent(settings)) {
      return;
    }
    const given = named(reference, settings);
    if (given !== null && keys.length > 0 && (given.length !== keys.length || given.some((key, i) => key !== keys[i]))) {
      throw new EDocumentKeySettingsError("code can't replace the keys that the model or the project gives");
    }
    keys = given ?? keys;
    scope = stricter(SCOPES, scope, settings.scope);
    comparison = stricter(COMPARISONS, comparison, settings.comparison);
    emptyKeys = stricter(EMPTY_KEYS, emptyKeys, settings.emptyKeys);
    onDuplicate = stricter(ON_DUPLICATE, onDuplicate, settings.onDuplicate);
  };

  read("metamodel", () => keys = checked(reference, values<EAttribute>(reference, "eKeys")));
  read("annotation", () => override(annotated(reference)));
  read("project", () => override(project?.(reference)));
  read("code", () => tighten(code?.(reference)));
  return {
    policy: keys.length === 0 ? null : new EDocumentKeyPolicy(reference, keys, scope, comparison, emptyKeys, onDuplicate),
    problems,
  };
}

function isSilent(settings: EDocumentKeySettings | null | undefined): settings is null | undefined {
  return settings === null || settings === undefined || (settings.keys ?? []).length === 0 && settings.scope === undefined
    && settings.comparison === undefined && settings.emptyKeys === undefined && settings.onDuplicate === undefined;
}

function stricter<T>(order: readonly T[], now: T, asked: T | undefined): T {
  return asked === undefined || order.indexOf(asked) < order.indexOf(now) ? now : asked;
}

function annotated(reference: EReference): EDocumentKeySettings | null {
  const annotation = values<EAnnotation>(reference, "eAnnotations").find((each) => each.source === KEY_ANNOTATION);
  return annotation === undefined ? null : parseKeySettings(new Map(values<EObject>(annotation, "details")
    .map((entry) => [String(entry.eGet("key")), entry.eGet("value") as string | null])));
}

/** The attributes that settings name, or null if they name none. */
function named(reference: EReference, settings: EDocumentKeySettings): readonly EAttribute[] | null {
  checkMany(reference);
  if (settings.keys === undefined || settings.keys.length === 0) {
    return null;
  }
  const target = reference.eReferenceType!;
  return checked(reference, settings.keys.map((name) => {
    const attribute = target.eAllStructuralFeatures.find((each) => each.name === name);
    if (!(attribute instanceof EAttribute)) {
      throw new EDocumentKeySettingsError(`${target.name} has no attribute "${name}"`);
    }
    return attribute;
  }));
}

function checked(reference: EReference, attributes: readonly EAttribute[]): readonly EAttribute[] {
  if (attributes.length === 0) {
    return [];
  }
  checkMany(reference);
  const target = reference.eReferenceType!;
  for (const attribute of attributes) {
    if (!target.eAllStructuralFeatures.includes(attribute)) {
      throw new EDocumentKeySettingsError(`${target.name} has no attribute "${attribute.name}"`);
    }
    if (attribute.many) {
      throw new EDocumentKeySettingsError(`"${attribute.name}" can't be a key, because it has many values`);
    }
  }
  return attributes;
}

function checkMany(reference: EReference): void {
  if (!reference.many) {
    throw new EDocumentKeySettingsError("only a reference with many values has keys");
  }
}

/**
 * Finds the elements that have the same key (06-keys.md, Finding duplicates). It looks at the model as it is, however a
 * duplicate arose, and skips references whose policy is `allow`. It resolves no proxies, so it never loads a resource:
 * an element held as a proxy is compared if its resource is already loaded, and skipped if not.
 */
export class EDocumentKeyCheck {
  readonly #policies: EDocumentKeyPolicies;

  constructor(policies: EDocumentKeyPolicies) {
    this.#policies = policies;
  }

  /**
   * The duplicates in a whole document, in the order of the first element of each list; those compared across the
   * document come last.
   * @param roots the contents of each of the document's resources
   */
  check(roots: Iterable<EObject>): EDocumentDuplicateKey[] {
    const duplicates: EDocumentDuplicateKey[] = [];
    const across = new Map<EDocumentKeyPolicy, Set<EObject>>();
    for (const owner of everything(roots)) {
      for (const policy of this.#policiesOf(owner)) {
        const elements = elementsOf(owner, policy.reference);
        if (policy.scope === "owner") {
          find(policy, owner, elements, duplicates);
          continue;
        }
        const all = across.get(policy);
        if (all === undefined) {
          across.set(policy, elements);
        } else {
          elements.forEach((element) => all.add(element));
        }
      }
    }
    across.forEach((elements, policy) => find(policy, null, elements, duplicates));
    return duplicates;
  }

  /**
   * The duplicates in one element's own lists, such as while it is being edited. Leaves out the references that are
   * compared across the document, which takes the whole document.
   */
  checkLists(owner: EObject): EDocumentDuplicateKey[] {
    const duplicates: EDocumentDuplicateKey[] = [];
    for (const policy of this.#policiesOf(owner)) {
      if (policy.scope === "owner") {
        find(policy, owner, elementsOf(owner, policy.reference), duplicates);
      }
    }
    return duplicates;
  }

  /**
   * The duplicates among these elements, for a caller that reads the lists itself.
   * @param owner the element whose list they are, or null if they are the reference's elements across the document
   * @param elements the elements, in order; one that is there twice counts once
   */
  static checkElements(policy: EDocumentKeyPolicy, owner: EObject | null,
    elements: Iterable<EObject>): EDocumentDuplicateKey[] {
    const duplicates: EDocumentDuplicateKey[] = [];
    if (policy.onDuplicate !== "allow") {
      find(policy, owner, new Set(elements), duplicates);
    }
    return duplicates;
  }

  #policiesOf(owner: EObject): EDocumentKeyPolicy[] {
    const found: EDocumentKeyPolicy[] = [];
    for (const reference of owner.eClass().eAllReferences) {
      const policy = reference.many ? this.#policies.getPolicy(reference) : null;
      if (policy !== null && policy.onDuplicate !== "allow") {
        found.push(policy);
      }
    }
    return found;
  }
}

/** Two or more elements of one reference that have the same key, from {@link EDocumentKeyCheck}. */
export class EDocumentDuplicateKey {
  /** The policy they break, with the reference and its keys. */
  readonly policy: EDocumentKeyPolicy;
  /** The element whose list they are in, or null when the whole document was compared. */
  readonly owner: EObject | null;
  /**
   * The first element's value of each key, null for one that is unset. The others' may be written differently, where
   * the policy's comparison lets them.
   */
  readonly values: readonly unknown[];
  /** The elements, in the document's order. */
  readonly elements: readonly EObject[];

  constructor(policy: EDocumentKeyPolicy, owner: EObject | null, values: readonly unknown[], elements: readonly EObject[]) {
    this.policy = policy;
    this.owner = owner;
    this.values = Object.freeze([...values]);
    this.elements = Object.freeze([...elements]);
    Object.freeze(this);
  }

  /**
   * The elements that got this key by changes that aren't committed: at the committed version they weren't in the list,
   * or had another key. Empty if the changes have no part in the duplicate, as when the elements shared another key
   * before and were changed together.
   * @param committedKey an element's values for the policy's keys at the committed version; null if it wasn't there, or,
   *     where one owner's list is compared, wasn't in the owner's list
   */
  getNew(committedKey: (element: EObject) => readonly unknown[] | null): EObject[] {
    const changed: EObject[] = [];
    let first: readonly unknown[] | null = null;
    let sameBefore = true;
    for (const element of this.elements) {
      const before = committedKey(element);
      if (before === null || !this.policy.isSameKey(before, keyOf(element, this.policy))) {
        changed.push(element);
      }
      first ??= before;
      sameBefore &&= before !== null && this.policy.isSameKey(first!, before);
    }
    return sameBefore ? [] : changed;
  }

  /**
   * Keeps one of the elements in place of others (06-keys.md, Deciding a duplicate). In a list that contains its
   * elements, the others are deleted with everything in them, and references to them then point to the one kept, except
   * where it can't take them: a reference of the kept element's own, one whose type it doesn't have, and one whose
   * opposite holds a single element and is set already. References to elements inside the others are removed. In a list
   * that only refers to its elements, the others are taken out of the list, and stay in the document.
   * @param roots the contents of the document's resources
   * @throws RangeError if one of `dropped` contains `kept`, or is it; nothing is changed
   */
  keep(kept: EObject, dropped: Iterable<EObject>, roots: Iterable<EObject>): void {
    const reference = this.policy.reference;
    const others = new Set(dropped);
    for (let up: EObject | null = kept; up !== null; up = reference.containment ? up.eContainer() : null) {
      if (others.has(up)) {
        throw new RangeError("The element to keep is in one that would be dropped");
      }
    }
    if (others.size === 0) {
      return;
    }
    const tops = [...roots];
    if (!reference.containment) {
      for (const owner of this.owner === null ? [...everything(tops)] : [this.owner]) {
        if (reference.eContainingClass!.isInstance(owner)) {
          (owner.eGet(reference) as EList<EObject>).removeAll(others);
        }
      }
      return;
    }
    // Everything that goes, and the references to it from what stays, before anything changes.
    const going = new Set(everything(others));
    const usages: { readonly holder: EObject; readonly reference: EReference; readonly target: EObject }[] = [];
    for (const holder of everything(tops)) {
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
      if (usage.holder !== kept && others.has(usage.target)) {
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
function* everything(roots: Iterable<EObject>): Generator<EObject> {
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

function find(policy: EDocumentKeyPolicy, owner: EObject | null, elements: ReadonlySet<EObject>,
  duplicates: EDocumentDuplicateKey[]): void {
  if (elements.size < 2) {
    return;
  }
  const byKey = new Map<string, EObject[]>();
  for (const element of elements) {
    if (policy.emptyKeys === "compare" || !policy.keys.every((key) => isEmpty(element, key))) {
      const key = policy.comparable(keyOf(element, policy));
      const same = byKey.get(key);
      if (same === undefined) {
        byKey.set(key, [element]);
      } else {
        same.push(element);
      }
    }
  }
  for (const same of byKey.values()) {
    if (same.length > 1) {
      duplicates.push(new EDocumentDuplicateKey(policy, owner, keyOf(same[0], policy), same));
    }
  }
}

function keyOf(element: EObject, policy: EDocumentKeyPolicy): unknown[] {
  return policy.keys.map((key) => element.eGet(key) ?? null);
}

function isEmpty(element: EObject, key: EAttribute): boolean {
  if (!element.eIsSet(key)) {
    return true;
  }
  const value = element.eGet(key);
  return value === null || value === undefined || isText(key, value) && BLANK.test(value);
}

/** The elements of the owner's list that are loaded, each once. */
function elementsOf(owner: EObject, reference: EReference): Set<EObject> {
  const elements = new Set<EObject>();
  for (const element of values<EObject>(owner, reference)) {
    const loaded = element.eIsProxy() ? loadedFor(owner, element) : element;
    if (loaded !== null) {
      elements.add(loaded);
    }
  }
  return elements;
}

/** The element a proxy stands for, if its resource is loaded, or null. */
function loadedFor(owner: EObject, proxy: EObject): EObject | null {
  const [resource, fragment] = split(String(proxy.eProxyURI()));
  const found = fragment === null ? null : owner.eResource()?.resourceSet?.getResource(resource) ?? null;
  return found === null || !found.isLoaded ? null : found.getEObject(fragment!);
}

function split(uri: string): [string, string | null] {
  const hash = uri.indexOf("#");
  return hash < 0 ? [uri, null] : [uri.slice(0, hash), uri.slice(hash + 1)];
}

function values<T>(object: EObject, feature: EStructuralFeature | string): T[] {
  return [...object.eGet(feature) as Iterable<T>];
}

// Java's Character.isWhitespace or isSpaceChar, which the desktop uses, differ from JavaScript's \s: they have the
// separators U+001C to U+001F, and not the byte order mark U+FEFF.
const SPACES = /[\t-\r\x1c-\x1f\p{Z}]+/u;
const BLANK = /^[\t-\r\x1c-\x1f\p{Z}]*$/u;

/** Java's String.strip, which leaves no-break spaces. */
function strip(text: string): string {
  const kept = [...text].map((c) => !BLANK.test(c) || /[\u00a0\u2007\u202f]/.test(c));
  return [...text].slice(kept.indexOf(true), kept.lastIndexOf(true) + 1).join("");
}

/** Whether an attribute's value is a text, and not a single character, which is compared exactly. */
function isText(attribute: EAttribute | undefined, value: unknown): value is string {
  const type = attribute?.eAttributeType?.instanceClassName;
  return typeof value === "string" && type !== "char" && type !== "java.lang.Character";
}

const identities = new WeakMap<object, number>();
let lastIdentity = 0;

/** A value that isn't text, as a text that only an equal value has: equal as Java's `equals` says. */
function exact(value: unknown): string {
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
