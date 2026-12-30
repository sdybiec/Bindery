// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Duplicate business keys in the browser's Vellum engine (SH-10; 05-browser.md, Vellum engine, Business keys): which
// elements share a key because of changes the server hasn't received, and what the user chose for them, as the
// desktop's VellumKeys has it. The desktop reads the committed keys from a copy of the project with the pending
// operations undone; the browser has the operations alone, so it follows them back for the elements it asks about.
import type { EAttribute, EObject, EPackage, EReference, Resource } from "@emf-sapwood/core";
import { type EditingDomain, RecordingCommand } from "@emf-sapwood/edit";
import {
  type EDocumentDuplicateKey, EDocumentKeyCheck, type EDocumentKeyDifference, EDocumentKeyPolicies,
  type EDocumentKeySettingsProvider,
} from "@humanfactor/bindery-web";
import { idOf } from "@emf-vellum/sapwood";
import { flatten, type Operation, valueOf } from "./conflict-values.ts";

/** What to do with the elements that share a key (SH-10). None is ever chosen for the user. */
export type KeyResolution =
  /** Keep every element, with the key they share. */
  | "KEEP_ALL"
  /** Drop theirs, and point the references to them at mine. */
  | "KEEP_MINE"
  /** Drop mine, and point the references to them at theirs. */
  | "KEEP_THEIRS"
  /**
   * Give theirs what only mine has, then do as `KEEP_THEIRS`. When all of them are mine, the first is kept. Where they
   * differ, the user chooses whose value to take: see `VellumDocument.keyDifferences`.
   */
  | "COMBINE";

/** For each value that elements to combine differ in, the element whose value to take. */
export type KeyValues = ReadonlyMap<EDocumentKeyDifference, EObject>;

/**
 * Two or more elements that have the same business key, which the user has to decide before the next Commit (SH-10), as
 * the desktop's `EDocumentKeyConflict`.
 */
export interface VellumKeyConflict {
  /** The reference whose elements are compared. */
  readonly reference: EReference;
  /** The element whose list they are in, or null when the whole document is compared. */
  readonly owner: EObject | null;
  /** The attributes that make up the key. */
  readonly keys: readonly EAttribute[];
  /** The first element's value of each key, null for one that is unset. */
  readonly values: readonly unknown[];
  /** The elements this user's uncommitted changes added, or gave this key; at least one. */
  readonly mine: readonly EObject[];
  /** The elements that were committed with this key; empty when all of them are mine. */
  readonly theirs: readonly EObject[];
  /** Whether the key policy never lets a duplicate be committed: keeping all of them then settles nothing. */
  readonly rejected: boolean;
}

interface Found {
  readonly conflict: VellumKeyConflict;
  readonly duplicate: EDocumentDuplicateKey;
}

/** A document's key policies, the duplicates to decide and the ones the user chose to keep. */
export class VellumKeys {
  readonly #policies: EDocumentKeyPolicies;
  /** Elements the user chose to keep though they share a key, by ID. */
  #kept: { readonly reference: EReference; readonly ids: ReadonlySet<string> }[] = [];
  /** What the merge of another branch that waits to be committed wrote (ON-06), as `addBrought` names it. */
  #brought: ReadonlySet<string> = new Set();

  constructor(code: EDocumentKeySettingsProvider | null) {
    this.#policies = new EDocumentKeyPolicies({ code });
  }

  /** Adds a warning to the model's resource for each mistake in the key policies of its metamodel. */
  report(resource: Resource, metamodel: EPackage): void {
    for (const problem of this.#policies.getProblems([metamodel])) {
      resource.warnings.push({ message: problem.message });
    }
  }

  /** Forgets what the user chose to keep and what was merged: it was committed, or the document shows another project. */
  forget(): void {
    this.#kept = [];
    this.#brought = new Set();
  }

  /**
   * Remembers what a merge of another branch wrote, so that it is theirs in a duplicate though it isn't committed on
   * this branch yet.
   */
  setBrought(brought: Iterable<string>): void {
    this.#brought = new Set(brought);
  }

  /**
   * Adds what a merge wrote to that of an earlier one that waits to be committed too: the operations pending after it
   * that weren't before it.
   * @returns all of it: the ID of each element, and the feature written, unless it was written whole
   */
  addBrought(before: readonly unknown[], after: readonly unknown[]): string[] {
    const had = new Set((flatten(before) as WireOperation[]).map(signature));
    const written = new Set(this.#brought);
    for (const operation of flatten(after) as WireOperation[]) {
      if (had.has(signature(operation))) {
        continue;
      }
      for (const { id } of operation.elements ?? []) {
        written.add(String(id));
      }
      if (typeof operation.child === "string") {
        written.add(operation.child);
      }
      if (typeof operation.element === "string") {
        written.add(`${operation.element} ${String(operation.feature)}`);
      }
    }
    this.#brought = written;
    return [...written].sort();
  }

  #isBrought(element: EObject, keys: readonly EAttribute[]): boolean {
    const id = idOf(element);
    return this.#brought.has(id) || keys.some((key) => this.#brought.has(`${id} ${key.name}`));
  }

  /**
   * The duplicates to decide in the model as it is now.
   * @param pending every operation the server hasn't received, in order
   */
  find(resource: Resource, pending: readonly unknown[]): Found[] {
    if (pending.length === 0) {
      return [];
    }
    const duplicates = new EDocumentKeyCheck(this.#policies).check(resource.contents).filter((each) =>
      each.policy.onDuplicate === "reject" || each.policy.onDuplicate === "conflict" && !this.#isKept(each));
    if (duplicates.length === 0) {
      return [];
    }
    const committed = new CommittedKeys(pending);
    const found: Found[] = [];
    for (const duplicate of duplicates) {
      const { reference, keys, onDuplicate } = duplicate.policy;
      let mine = duplicate.getNew((element) => committed.key(duplicate, element));
      const merged = mine.filter((element) => this.#isBrought(element, keys));
      if (merged.length > 0) {
        mine = duplicate.elements.filter((element) => !merged.includes(element)); // committed on this branch or not
      }
      if (mine.length > 0) {
        found.push({
          duplicate,
          conflict: Object.freeze({
            reference,
            owner: duplicate.owner,
            keys,
            values: duplicate.values,
            mine: Object.freeze(mine),
            theirs: Object.freeze(duplicate.elements.filter((each) => !mine.includes(each))),
            rejected: onDuplicate === "reject",
          }),
        });
      }
    }
    return found;
  }

  /** What the elements of a duplicate differ in, if they can be combined. */
  differences(found: readonly Found[], conflict: VellumKeyConflict): readonly EDocumentKeyDifference[] {
    const now = found.find((each) => isSame(conflict, each.conflict));
    if (now === undefined || !now.conflict.reference.containment) {
      return [];
    }
    const { kept, dropped } = split(now.conflict, "COMBINE");
    return now.duplicate.getDifferences(kept, dropped);
  }

  /**
   * Does what the user chose, as one command that can be undone. Those not chosen for stay to be decided.
   * @param values for each conflict to combine, whose values to take
   * @throws RangeError if a choice would leave no element with the key, or delete the one to keep, or if elements to
   *     combine can't be, or differ in a value that isn't decided; nothing is changed
   */
  resolve(found: readonly Found[], choices: ReadonlyMap<VellumKeyConflict, KeyResolution>,
    values: ReadonlyMap<VellumKeyConflict, KeyValues>, resource: Resource, domain: EditingDomain): void {
    const keep: Found[] = [];
    const changes: (() => void)[] = [];
    for (const each of found) {
      const choice = [...choices].find(([conflict]) => isSame(conflict, each.conflict))?.[1];
      if (choice === undefined) {
        continue;
      }
      if (choice === "KEEP_ALL") {
        keep.push(each);
        continue;
      }
      const { reference, theirs } = each.conflict;
      const combining = choice === "COMBINE";
      if (!combining && theirs.length === 0) {
        throw new RangeError("All the elements with this key are mine");
      }
      if (combining && !reference.containment) {
        throw new RangeError("Only the elements of a list that contains them can be combined");
      }
      const { kept, dropped } = split(each.conflict, choice);
      if (reference.containment && dropped.some((other) => contains(other, kept))) {
        throw new RangeError("The element to keep is in one that would be deleted");
      }
      const taken = combining
        ? [...[...values].find(([conflict]) => isSame(conflict, each.conflict))?.[1] ?? []] : [];
      for (const difference of combining ? each.duplicate.getDifferences(kept, dropped) : []) {
        const chosen = taken.find(([other]) => other.isAbout(difference))?.[1];
        if (!difference.readOnly && (chosen === undefined || !difference.elements.includes(chosen))) {
          throw new RangeError(`Whose ${difference.feature.name} to take isn't decided`);
        }
      }
      changes.push(() => {
        // Another choice may have deleted some of them, or something they were in.
        if (kept.eResource() !== resource) {
          return;
        }
        const left = dropped.filter((other) => other.eResource() === resource);
        if (combining) {
          each.duplicate.combine(kept, left, (now) => taken.find(([other]) => other.isAbout(now))?.[1], resource.contents);
        } else {
          each.duplicate.keep(kept, left, resource.contents);
        }
      });
    }
    if (changes.length > 0) {
      domain.commandStack.execute(new KeepCommand(domain, changes));
    }
    for (const { duplicate } of keep) {
      this.#kept.push({ reference: duplicate.policy.reference, ids: new Set(duplicate.elements.map(idOf)) });
    }
  }

  #isKept(duplicate: EDocumentDuplicateKey): boolean {
    return this.#kept.some((kept) => kept.reference === duplicate.policy.reference &&
      duplicate.elements.every((element) => kept.ids.has(idOf(element))));
  }
}

class KeepCommand extends RecordingCommand {
  readonly #changes: readonly (() => void)[];

  constructor(domain: EditingDomain, changes: readonly (() => void)[]) {
    super(domain, "Resolve Duplicate Keys");
    this.#changes = changes;
  }

  protected override prepare(): boolean {
    return true;
  }

  protected override doExecute(): void {
    this.#changes.forEach((change) => change());
  }
}

/** An element as an operation that creates or deletes it carries it. */
interface WireElement {
  readonly id?: unknown;
  readonly attributes?: Readonly<Record<string, unknown>>;
  readonly references?: Readonly<Record<string, unknown>>;
}

interface WireOperation extends Operation {
  readonly isDelete?: boolean;
  readonly elements?: readonly WireElement[];
  readonly oldValue?: unknown;
  readonly child?: unknown;
  readonly oldParent?: unknown;
  readonly oldFeature?: unknown;
  readonly newParent?: unknown;
}

/** What tells an operation from the others: not where in a list it puts something, which a merge moves. */
function signature({ op, isDelete, isAdd, elements, element, feature, child, newParent, values, newValue }: WireOperation): string {
  return JSON.stringify([op, isDelete, isAdd, elements?.map(({ id }) => id), element, feature, child, newParent, values, newValue]);
}

/** What elements' keys were at the version the local copy is based on: as they are now, with `pending` undone. */
class CommittedKeys {
  readonly #operations: readonly WireOperation[];
  /** Where in the operations each element is named. */
  readonly #naming = new Map<unknown, Set<number>>();

  constructor(pending: readonly unknown[]) {
    this.#operations = flatten(pending) as WireOperation[];
    this.#operations.forEach((operation, at) => {
      const named = [operation.element, operation.child, operation.oldParent, operation.newParent,
        ...(operation.elements ?? []).map((element) => element.id)];
      for (const id of named) {
        if (typeof id === "string") {
          const places = this.#naming.get(id);
          if (places === undefined) {
            this.#naming.set(id, new Set([at]));
          } else {
            places.add(at);
          }
        }
      }
    });
  }

  /** The element's values, or null if it wasn't there, or, where one owner's list is compared, not in the list. */
  key({ policy, owner }: EDocumentDuplicateKey, element: EObject): unknown[] | null {
    const id = idOf(element);
    const list = policy.scope === "owner" && owner !== null ? idOf(owner) : null;
    const reference = policy.reference.name!;
    const values = new Map<string, unknown>(policy.keys.map((key) => [key.name!, element.eGet(key) ?? null]));
    const read = (key: EAttribute, wire: unknown) =>
      values.set(key.name!, (wire == null ? key.defaultValue : valueOf(key, { wire }, () => null)) ?? null);
    let exists = true;
    let listed = true;
    const places = new Set([...this.#naming.get(id) ?? [], ...this.#naming.get(list) ?? []]);
    for (const at of [...places].sort((a, b) => b - a)) {
      const operation = this.#operations[at];
      if (operation.op === "createDelete") {
        const itself = operation.elements!.find((each) => each.id === id);
        const holder = operation.elements!.find((each) => each.id === list);
        if (itself !== undefined) {
          exists = operation.isDelete === true;
          if (exists) {
            policy.keys.forEach((key) => read(key, itself.attributes?.[key.name!]));
          }
        }
        if (holder !== undefined) {
          const held = holder.references?.[reference];
          listed = operation.isDelete === true && (held === id || Array.isArray(held) && held.includes(id));
        }
      } else if (operation.op === "attribute" && operation.element === id) {
        const key = policy.keys.find((each) => each.name === operation.feature);
        if (key !== undefined) {
          read(key, operation.oldValue);
        }
      } else if (operation.op === "reparent" && operation.child === id) {
        listed = operation.oldParent === list && operation.oldFeature === reference;
      } else if (operation.op === "multiRef" && operation.element === list && operation.feature === reference &&
        operation.values!.includes(id)) {
        listed = operation.isAdd !== true; // each end of a two-way reference has an operation of its own
      }
    }
    return exists && (list === null || listed) ? policy.keys.map((key) => values.get(key.name!)) : null;
  }
}

/** The element that a choice keeps in place of others, and those it drops. */
function split({ mine, theirs }: VellumKeyConflict, choice: Exclude<KeyResolution, "KEEP_ALL">) {
  if (choice === "KEEP_MINE") {
    return { kept: mine[0], dropped: theirs };
  }
  return theirs.length === 0 ? { kept: mine[0], dropped: mine.slice(1) } : { kept: theirs[0], dropped: mine };
}

/** Whether `conflict`, which a caller may have asked for before an edit, is this one. */
function isSame(conflict: VellumKeyConflict, other: VellumKeyConflict): boolean {
  const same = (a: readonly EObject[], b: readonly EObject[]) => a.length === b.length && a.every((each, i) => each === b[i]);
  return conflict === other || conflict.reference === other.reference && conflict.owner === other.owner &&
      same(conflict.mine, other.mine) && same(conflict.theirs, other.theirs);
}

function contains(ancestor: EObject, object: EObject): boolean {
  for (let up: EObject | null = object; up !== null; up = up.eContainer()) {
    if (up === ancestor) {
      return true;
    }
  }
  return false;
}

/**
 * A project's conformance schema, as Vellum's server gives it, without the keys of its lists. Vellum's merge asks about
 * two elements of one list that would have the same `eKeys` when the workspace's endpoint tells it the lists' keys, and
 * knows nothing of a key policy that lets them through. An app whose endpoint answers `conformanceSchema` with this
 * leaves the question to the key policy, as the desktop does:
 *
 * ```ts
 * const schemaOf = endpoint.conformanceSchema.bind(endpoint);
 * endpoint.conformanceSchema = async (project) => withoutKeys(await schemaOf(project));
 * ```
 */
export function withoutKeys(schema: unknown): unknown {
  const { c: classes } = (schema ?? {}) as { c?: unknown };
  if (!Array.isArray(classes)) {
    return schema;
  }
  return {
    ...(schema as object),
    c: classes.map((type: { f?: unknown }) => !Array.isArray(type?.f) ? type : {
      ...type,
      f: type.f.map((feature: object) => Object.fromEntries(Object.entries(feature).filter(([name]) => name !== "ek"))),
    }),
  };
}
