// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Business keys (06-keys.md): the examples in docs/spec/keys.json, which the desktop's EDocumentKeyExamplesTest runs
// too, and what they can't say.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import {
  create, createFeatureMapEntry, createProxy, EcorePackage, type EAttribute, type EClass, type EFactory, type EList, type EObject,
  type EPackage, type EReference, type EStructuralFeature, type FeatureMap, ResourceSet,
} from "@emf-sapwood/core";
import {
  EDocumentKeyCheck, EDocumentKeyPolicies, EDocumentKeyPolicy, type EDocumentDuplicateKey, KEY_ANNOTATION, parseKeySettings,
} from "../src/index.ts";

type Tree = { id: string; class: string } & Record<string, unknown>;
type Settings = Record<string, Record<string, string>>;
interface Case {
  name: string;
  eKeys?: Record<string, string[]>;
  annotations?: Settings;
  project?: Settings;
  code?: Settings;
  policies?: Record<string, Record<string, string> | null>;
  problems?: { reference: string; source: string; message: string }[];
  roots?: Tree[];
  duplicates?: { reference: string; owner: string | null; values: (string | null)[]; elements: string[] }[];
  keep?: { kept: string; dropped: string[]; roots?: Tree[]; refused?: boolean };
  combine?: { kept: string; dropped: string[]; take?: Record<string, string>; roots?: Tree[]; refused?: boolean;
    differences?: { feature: string; elements: string[]; readOnly?: boolean }[]; duplicates?: Case["duplicates"] };
}
interface FeatureSpec { name: string; type: string; many?: boolean; containment?: boolean; opposite?: string;
  default?: string; unsettable?: boolean; unchangeable?: boolean; derived?: boolean }

const spec: { model: Record<string, FeatureSpec[]>; cases: Case[] } =
  JSON.parse(readFileSync(new URL("../../docs/spec/keys.json", import.meta.url), "utf8"));

const ecore = (name: string) => EcorePackage.getEClassifier(name) as EClass;
const ecoreFactory = EcorePackage.eGet("eFactoryInstance") as EFactory;
const make = (type: string, features: Record<string, unknown>): EObject => {
  const made = create(ecore(type));
  Object.entries(features).forEach(([name, value]) => made.eSet(name, value));
  return made;
};
const add = (owner: EObject, list: string, ...elements: EObject[]) => (owner.eGet(list) as EList<EObject>).addAll(elements);

/** The model of the examples, made anew for each test, with what the test says about its keys. */
class Company {
  readonly pack = make("EPackage", { name: "company", nsPrefix: "company", nsURI: "http://bindery.test/company" }) as EPackage;
  readonly ids = new Map<EObject, string>();
  readonly objects = new Map<string, EObject>();

  constructor({ eKeys = {}, annotations = {} }: Pick<Case, "eKeys" | "annotations"> = {}) {
    const model = Object.entries(spec.model);
    model.forEach(([name]) => add(this.pack, "eClassifiers", make("EClass", { name })));
    for (const [name, features] of model) {
      for (const { name: feature, type, many, containment, default: value, unsettable, derived } of features) {
        const reference = type in spec.model;
        add(this.type(name), "eStructuralFeatures", make(reference ? "EReference" : "EAttribute", {
          name: feature, eType: reference ? this.type(type) : EcorePackage.getEClassifier(type), upperBound: many ? -1 : 1,
          ...(containment ? { containment } : {}), ...(unsettable ? { unsettable } : {}), ...(derived ? { derived } : {}),
          ...(value === undefined ? {} : { defaultValueLiteral: value }),
        }));
      }
    }
    for (const [name, features] of model) {
      features.filter((each) => each.opposite !== undefined).forEach((each) =>
        this.feature(`${name}.${each.name}`).eSet("eOpposite", this.feature(`${each.type}.${each.opposite}`)));
    }
    for (const [reference, keys] of Object.entries(eKeys)) {
      const target = this.reference(reference).eReferenceType!.name;
      add(this.reference(reference), "eKeys", ...keys.map((key) => this.feature(`${target}.${key}`)));
    }
    for (const [reference, details] of Object.entries(annotations)) {
      const annotation = make("EAnnotation", { source: KEY_ANNOTATION });
      add(annotation, "details",
        ...Object.entries(details).map(([key, value]) => make("EStringToStringMapEntry", { key, value })));
      add(this.reference(reference), "eAnnotations", annotation);
    }
  }

  type(name: string): EClass {
    return this.pack.getEClassifier(name) as EClass;
  }

  feature(path: string): EStructuralFeature {
    const [type, name] = path.split(".");
    return this.type(type).getEStructuralFeature(name)!;
  }

  reference(path: string): EReference {
    return this.feature(path) as EReference;
  }

  path(feature: EStructuralFeature): string {
    return `${feature.eContainingClass!.name}.${feature.name}`;
  }

  settings(given: Settings | undefined) {
    return given === undefined ? null : (reference: EReference) => {
      const details = given[this.path(reference)];
      return details === undefined ? null : parseKeySettings(new Map(Object.entries(details)));
    };
  }

  /** The objects these trees describe. */
  read(trees: Tree[]): EObject[] {
    const refers: (() => void)[] = [];
    const read = (tree: Tree): EObject => {
      const object = create(this.type(tree.class));
      this.ids.set(object, tree.id);
      this.objects.set(tree.id, object);
      for (const feature of object.eClass().eAllStructuralFeatures) {
        const given = tree[feature.name!];
        if (given === undefined) {
          continue;
        }
        if (!feature.isReference && feature.many) {
          (object.eGet(feature) as EList<unknown>).addAll(
            (given as string[]).map((value) => (feature as EAttribute).eAttributeType!.createFromString(value)));
        } else if (!feature.isReference) {
          object.eSet(feature, (feature as EAttribute).eAttributeType!.createFromString(given as string));
        } else if ((feature as EReference).containment && !feature.many) {
          object.eSet(feature, read(given as Tree));
        } else if ((feature as EReference).containment) {
          add(object, feature.name!, ...(given as Tree[]).map(read));
        } else if (feature.many) {
          refers.push(() => add(object, feature.name!, ...(given as string[]).map((id) => this.objects.get(id)!)));
        } else {
          refers.push(() => object.eSet(feature, this.objects.get(given as string)!));
        }
      }
      return object;
    };
    const roots = trees.map(read);
    refers.forEach((refer) => refer());
    for (const [name, features] of Object.entries(spec.model)) { // now that they are set
      features.filter((each) => each.unchangeable).forEach((each) =>
        this.feature(`${name}.${each.name}`).eSet("changeable", false));
    }
    return roots;
  }

  /** These objects as the examples write them. */
  write(roots: EObject[]): Tree[] {
    const id = (object: EObject) => this.ids.get(object)!;
    return roots.map((object) => {
      const tree: Tree = { id: id(object), class: object.eClass().name! };
      for (const feature of object.eClass().eAllStructuralFeatures) {
        if (object.eIsSet(feature)) {
          const value = object.eGet(feature);
          tree[feature.name!] = !feature.isReference && feature.many
            ? [...value as EList<unknown>].map((each) => this.text(feature as EAttribute, each))
            : !feature.isReference ? this.text(feature as EAttribute, value)
            : (feature as EReference).containment && !feature.many ? this.write([value as EObject])[0]
            : (feature as EReference).containment ? this.write([...value as EList<EObject>])
            : feature.many ? [...value as EList<EObject>].map(id) : id(value as EObject);
        }
      }
      return tree;
    });
  }

  text(attribute: EAttribute, value: unknown): string | null {
    return value === null ? null : ecoreFactory.convertToString(attribute.eAttributeType!, value);
  }

  writeDuplicate(duplicate: EDocumentDuplicateKey) {
    return {
      reference: this.path(duplicate.policy.reference),
      owner: duplicate.owner === null ? null : this.ids.get(duplicate.owner)!,
      values: duplicate.values.map((value, i) => this.text(duplicate.policy.keys[i], value)),
      elements: duplicate.elements.map((element) => this.ids.get(element)!),
    };
  }
}

for (const each of spec.cases) {
  test(`example: ${each.name}`, () => {
    const company = new Company(each);
    const policies = new EDocumentKeyPolicies(
      { project: company.settings(each.project), code: company.settings(each.code) });
    for (const [reference, expected] of Object.entries(each.policies ?? {})) {
      const policy = policies.getPolicy(company.reference(reference));
      assert.deepEqual(policy === null ? null : {
        key: policy.keys.map((key) => key.name).join(" "),
        "key.scope": policy.scope,
        "key.compare": policy.comparison,
        "key.empty": policy.emptyKeys,
        "key.onDuplicate": policy.onDuplicate,
      }, expected);
    }
    if (each.problems !== undefined) {
      assert.deepEqual(policies.getProblems([company.pack]).map((problem) =>
        ({ ...problem, reference: company.path(problem.reference) })), each.problems);
    }
    if (each.roots === undefined) {
      return;
    }
    const roots = company.read(each.roots);
    const duplicates = new EDocumentKeyCheck(policies).check(roots);
    if (each.duplicates !== undefined) {
      assert.deepEqual(duplicates.map((duplicate) => company.writeDuplicate(duplicate)), each.duplicates);
    }
    if (each.keep !== undefined) {
      assert.equal(duplicates.length, 1);
      const { kept, dropped, roots: after, refused } = each.keep;
      const objects = dropped.map((id) => company.objects.get(id)!);
      const keep = () => duplicates[0].keep(company.objects.get(kept)!, objects, roots);
      if (refused) {
        assert.throws(keep, RangeError);
      } else {
        keep();
      }
      assert.deepEqual(company.write(roots), refused ? each.roots : after);
    }
    if (each.combine !== undefined) {
      assert.equal(duplicates.length, 1);
      const [duplicate] = duplicates;
      const { take = {}, roots: after, refused } = each.combine;
      const kept = company.objects.get(each.combine.kept)!;
      const dropped = each.combine.dropped.map((id) => company.objects.get(id)!);
      if (refused) {
        assert.throws(() => duplicate.combine(kept, dropped, () => null, roots), RangeError);
        assert.deepEqual(company.write(roots), each.roots);
        return;
      }
      assert.deepEqual(duplicate.getDifferences(kept, dropped).map(({ feature, elements, readOnly }) => ({
        feature: feature.name, elements: elements.map((element) => company.ids.get(element)), ...(readOnly ? { readOnly } : {}),
      })), each.combine.differences);
      assert.deepEqual(company.write(roots), each.roots, "looking for differences changes nothing");
      duplicate.combine(kept, dropped, ({ feature }) => company.objects.get(take[feature.name!]), roots);
      assert.deepEqual(company.write(roots), after);
      assert.deepEqual(new EDocumentKeyCheck(policies).check(roots).map((left) => company.writeDuplicate(left)),
        each.combine.duplicates);
    }
  });
}

const EMPLOYEES = "Department.employees";
const ANN = { class: "Employee", first: "Ann", last: "Lee" };
const byName = { eKeys: { [EMPLOYEES]: ["first", "last"] } };
const check = () => new EDocumentKeyCheck(new EDocumentKeyPolicies());

test("a policy needs a key", () => {
  assert.throws(() => new EDocumentKeyPolicy(new Company().reference(EMPLOYEES), []), RangeError);
});

test("one owner's lists are checked by themselves, without what is compared across the document", () => {
  const trees: Tree[] = [{ id: "root", class: "Department", employees: [{ id: "a", ...ANN }, { id: "b", ...ANN }] }];
  const company = new Company(byName);
  assert.equal(check().checkLists(company.read(trees)[0]).length, 1);
  const across = new Company({ ...byName, annotations: { [EMPLOYEES]: { "key.scope": "document" } } });
  assert.deepEqual(check().checkLists(across.read(trees)[0]), []);
});

test("an engine can give the elements itself", () => {
  const company = new Company(byName);
  const [ann, bob, other] = company.read([{ id: "a", ...ANN }, { id: "b", ...ANN, first: "Bob" }, { id: "c", ...ANN }]);
  const policy = new EDocumentKeyPolicies().getPolicy(company.reference(EMPLOYEES))!;
  const [duplicate, ...more] = EDocumentKeyCheck.checkElements(policy, null, [ann, bob, other, ann]);
  assert.deepEqual(more, []);
  assert.deepEqual(company.writeDuplicate(duplicate).elements, ["a", "c"]);
  assert.equal(duplicate.owner, null);
});

/** A department of my Ann and theirs, whose class has these features too, and their duplicate. */
function anns(...features: EObject[]) {
  const company = new Company(byName);
  add(company.type("Employee"), "eStructuralFeatures", ...features);
  const [root] = company.read([{ id: "root", class: "Department", employees: [{ id: "mine", ...ANN }, { id: "theirs", ...ANN }] }]);
  const [mine, theirs] = ["mine", "theirs"].map((id) => company.objects.get(id)!);
  const duplicate = () => check().check([root])[0];
  return { company, root, mine, theirs, duplicate, employees: () => [...root.eGet("employees") as EList<EObject>] };
}

test("combining joins maps by their keys", () => {
  const contacts = make("EReference", { name: "contacts", eType: ecore("EStringToStringMapEntry"), upperBound: -1, containment: true });
  const { root, mine, theirs, duplicate, employees } = anns(contacts);
  const entries = (owner: EObject) =>
    Object.fromEntries([...owner.eGet("contacts") as EList<EObject>].map((each) => [each.eGet("key"), each.eGet("value")]));
  const put = (owner: EObject, given: Record<string, string>) => add(owner, "contacts",
    ...Object.entries(given).map(([key, value]) => make("EStringToStringMapEntry", { key, value })));
  put(mine, { home: "1", work: "2", fax: "3" });
  put(theirs, { work: "4", fax: "3" });
  const [work, ...more] = duplicate().getDifferences(theirs, [mine]);
  assert.deepEqual(more, []);
  assert.equal(work.feature, contacts);
  assert.equal(work.key, "work");
  assert.deepEqual([...work.elements], [theirs, mine]);
  duplicate().combine(theirs, [mine], () => mine, [root]);
  assert.deepEqual(entries(theirs), { home: "1", work: "2", fax: "3" });
  assert.deepEqual(employees(), [theirs]);
});

test("combining joins feature maps", () => {
  const extended = (details: Record<string, string>) => {
    const annotation = make("EAnnotation", { source: "http:///org/eclipse/emf/ecore/util/ExtendedMetaData" });
    add(annotation, "details", ...Object.entries(details).map(([key, value]) => make("EStringToStringMapEntry", { key, value })));
    return annotation;
  };
  const notes = make("EAttribute", { name: "notes", eType: EcorePackage.getEClassifier("EFeatureMapEntry"), upperBound: -1 });
  add(notes, "eAnnotations", extended({ kind: "group", name: "notes" }));
  const computed = { upperBound: -1, derived: true, transient: true, volatile: true };
  const text = make("EAttribute", { name: "text", eType: EcorePackage.getEClassifier("EString"), ...computed });
  const reports = make("EReference", { name: "reports", eType: ecore("EObject"), containment: true, ...computed });
  [text, reports].forEach((each) => add(each, "eAnnotations", extended({ kind: "element", group: "#notes" })));
  const { company, root, mine, theirs, duplicate, employees } = anns(notes, text, reports);
  const cy = create(company.type("Employee"));
  const entry = (feature: EObject, value: unknown) => createFeatureMapEntry(feature as EStructuralFeature, value);
  (mine.eGet("notes") as FeatureMap).addAll([entry(text, "same"), entry(reports, cy), entry(text, "mine")]);
  (theirs.eGet("notes") as FeatureMap).add(entry(text, "same"));
  assert.deepEqual(duplicate().getDifferences(theirs, [mine]), []);
  duplicate().combine(theirs, [mine], () => null, [root]);
  assert.deepEqual([...theirs.eGet("notes") as FeatureMap].map((each) => each.value), ["same", cy, "mine"]);
  assert.equal(cy.eContainer(), theirs);
  assert.deepEqual(employees(), [theirs]);
});

test("combining elements of different classes says what is lost", () => {
  const { company, root, mine, theirs, duplicate, employees } = anns();
  const manager = make("EClass", { name: "Manager" }) as EClass;
  add(manager, "eSuperTypes", company.type("Employee"));
  const car = make("EAttribute", { name: "car", eType: EcorePackage.getEClassifier("EString") });
  add(manager, "eStructuralFeatures", car);
  const boss = create(manager);
  Object.entries({ first: "Ann", last: "Lee", car: "blue" }).forEach(([name, value]) => boss.eSet(name, value));
  (root.eGet("employees") as EList<EObject>).set(0, boss);
  assert.equal(mine.eContainer(), null);
  const [lost, ...more] = duplicate().getDifferences(theirs, [boss]);
  assert.deepEqual(more, []);
  assert.equal(lost.feature, car);
  assert.deepEqual([...lost.elements], [boss]);
  assert.equal(lost.readOnly, true);
  duplicate().combine(theirs, [boss], () => null, [root]);
  assert.deepEqual(employees(), [theirs]);
});

test("equal bytes don't differ", () => {
  const { mine, theirs, duplicate } = anns(make("EAttribute", { name: "photo", eType: EcorePackage.getEClassifier("EByteArray") }));
  mine.eSet("photo", new Uint8Array([1, 2]));
  theirs.eSet("photo", new Uint8Array([1, 2]));
  assert.deepEqual(duplicate().getDifferences(theirs, [mine]), []);
  mine.eSet("photo", new Uint8Array([1, 3]));
  assert.equal(duplicate().getDifferences(theirs, [mine]).length, 1);
});

test("the new ones are those that didn't have the key before", () => {
  const company = new Company(byName);
  const [root] = company.read([{ id: "root", class: "Department",
    employees: [{ id: "old", ...ANN }, { id: "renamed", ...ANN }, { id: "added", ...ANN }] }]);
  const [duplicate] = check().check([root]);
  const before: Record<string, string[]> = { old: ["Ann", "Lee"], renamed: ["Bob", "Lee"] };
  const id = (element: EObject) => company.ids.get(element)!;
  assert.deepEqual(duplicate.getNew((element) => before[id(element)] ?? null).map(id), ["renamed", "added"]);
  assert.deepEqual(duplicate.getNew(() => ["Ann", "Lee"]), [], "it was there before");
  assert.deepEqual(duplicate.getNew(() => ["Eve", "Lee"]), [], "they shared another key before");
});

test("an element in a resource of its own is compared once, and only if that is loaded", () => {
  const company = new Company(byName);
  const [root, bob, ann] = company.read([{ id: "root", class: "Department", employees: [{ id: "a", ...ANN }] },
    { id: "b", ...ANN, first: "Bob" }, { id: "c", ...ANN }]);
  const set = new ResourceSet();
  set.createResource("mem:/main.xmi").contents.add(root);
  add(root, "employees", bob);
  set.createResource("mem:/part.xmi").contents.add(bob);
  assert.deepEqual(check().check([root, bob]), []);

  add(root, "employees", createProxy(company.type("Employee"), "mem:/other.xmi#/"));
  assert.deepEqual(check().check([root, bob]), []);
  assert.equal([...set.resources].length, 2, "nothing was loaded");

  set.createResource("mem:/other.xmi").contents.add(ann);
  const [duplicate] = check().check([root, bob]);
  assert.deepEqual(company.writeDuplicate(duplicate).elements, ["a", "c"]);
});

test("settings read as text lose the spaces around them", () => {
  assert.equal(parseKeySettings(new Map([["key.scope", " document\n"], ["key.empty", null], ["key.compare", " "]])).scope,
    "document");
  assert.throws(() => parseKeySettings(new Map([["key.scope", "\u00a0document"]])), /isn't a value of key.scope/);
});

test("a wrong setting given in code is an error of the application, not a problem of the model", () => {
  const company = new Company(byName);
  const broken = new EDocumentKeyPolicies({ code: () => { throw new TypeError("oops"); } });
  assert.throws(() => broken.getPolicy(company.reference(EMPLOYEES)), TypeError);
});
