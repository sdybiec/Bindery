// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Duplicate business keys in the browser's Vellum engine (SH-10; 05-browser.md, Vellum engine, Business keys), as the
// desktop's VellumKeyConflictTest tests them.
import { beforeAll, describe, expect, it } from "vitest";
import {
  create, type EClass, EcorePackage, type EList, type EObject, type EPackage, type EReference, globalRegistry,
} from "@emf-sapwood/core";
import { AddCommand, DeleteCommand, RemoveCommand, SetCommand } from "@emf-sapwood/edit";
import { EDocumentException, type EDocumentKeySettings } from "@humanfactor/bindery-web";
import { type KeyResolution, type VellumDocument, type VellumKeyConflict, withoutKeys } from "../src/index.ts";
import { Browser, newServer } from "./support.ts";

const NS = "http://bindery.test/vellum/company/1.0.0";
const SERVER = "models.example.com";
const URI = `vellum://${SERVER}/company/company`;

let pkg: EPackage;

const make = (type: string, features: Record<string, unknown>) => {
  const object = create(EcorePackage.getEClassifier(type) as EClass);
  Object.entries(features).forEach(([name, value]) => object.eSet(name, value));
  return object;
};
const list = (owner: EObject, name: string) => owner.eGet(name) as EList<EObject>;
const add = (owner: EObject, name: string, ...objects: EObject[]) => {
  list(owner, name).addAll(objects);
  return owner;
};

/**
 * A company of departments, whose staff are told apart by their names, as departments are by theirs. Projects list
 * people and departments; a project's crew is the other end of its people's project.
 */
beforeAll(() => {
  const text = EcorePackage.getEClassifier("EString");
  const [company, department, person] = ["Company", "Department", "Person"].map((name) => make("EClass", { name }));
  const project = make("EClass", { name: "Project" });
  const many = { upperBound: -1 };
  const first = make("EAttribute", { name: "first", eType: text });
  const last = make("EAttribute", { name: "last", eType: text, defaultValueLiteral: "Lee" });
  const badge = make("EAttribute", { name: "badge", eType: EcorePackage.getEClassifier("EInt") });
  add(person, "eStructuralFeatures", first, last, badge);
  const staff = make("EReference", { name: "staff", eType: person, containment: true, ...many });
  const name = make("EAttribute", { name: "name", eType: text });
  const units = make("EReference", { name: "units", eType: department, containment: true, ...many });
  add(department, "eStructuralFeatures", name, staff, make("EReference", { name: "head", eType: person }), units);
  const members = make("EReference", { name: "members", eType: person, ...many });
  const teams = make("EReference", { name: "teams", eType: department, ...many });
  const crew = make("EReference", { name: "crew", eType: person, ...many });
  const its = make("EReference", { name: "project", eType: project });
  add(project, "eStructuralFeatures", members, teams, crew);
  add(person, "eStructuralFeatures", its);
  crew.eSet("eOpposite", its);
  its.eSet("eOpposite", crew);
  const departments = make("EReference", { name: "departments", eType: department, containment: true, ...many });
  add(company, "eStructuralFeatures", departments,
    make("EReference", { name: "projects", eType: project, containment: true, ...many }));
  pkg = add(make("EPackage", { name: "company", nsPrefix: "company", nsURI: NS }), "eClassifiers",
    company, department, person, project) as EPackage;
  [staff, members, crew].forEach((each) => add(each, "eKeys", first, last));
  [departments, units, teams].forEach((each) => add(each, "eKeys", name));
  globalRegistry.register(pkg);
});

const object = (type: string) => create(pkg.getEClassifier(type) as EClass);

/** Everyone is called Lee, so a first name in use is a key in use. */
function person(first: string): EObject {
  const result = object("Person");
  result.eSet("first", first);
  result.eSet("last", "Lee");
  return result;
}

const project = (document: VellumDocument) => list(document.root, "projects").get(0);
const unit = (name: string, ...people: EObject[]) => {
  const result = add(object("Department"), "staff", ...people);
  result.eSet("name", name);
  return result;
};
const department = (document: VellumDocument, at: number) => list(document.root, "departments").get(at);
const staff = (document: VellumDocument, at = 0) => [...list(department(document, at), "staff")];
const names = (document: VellumDocument, at = 0) => staff(document, at).map((each) => each.eGet("first"));
const feature = (owner: EObject, name: string) => owner.eClass().getEStructuralFeature(name)!;
const set = (document: VellumDocument, owner: EObject, name: string, value: unknown) =>
  document.commandStack.execute(new SetCommand(document.editingDomain, owner, feature(owner, name), value));
const put = (document: VellumDocument, owner: EObject, name: string, value: EObject) => {
  document.commandStack.execute(new AddCommand(document.editingDomain, owner, feature(owner, name), [value]));
  return value;
};
const hire = (document: VellumDocument, name: string, at = 0) => put(document, department(document, at), "staff", person(name));

/**
 * Two users' copies of a company of two departments: Ann and Bob in the first, Cy in the second. `settings` are what
 * my app's code says about every list with keys.
 */
async function company(settings: EDocumentKeySettings | null, before?: (theirs: VellumDocument) => Promise<void>,
  schema?: (schema: unknown) => unknown) {
  const server = newServer();
  const servers = new Map([[SERVER, server]]);
  const me = new Browser(servers, "me", schema);
  const them = new Browser(servers, "them");
  const root = object("Company");
  add(root, "departments", add(object("Department"), "staff", person("Ann"), person("Bob")),
    add(object("Department"), "staff", person("Cy")));
  add(root, "projects", object("Project"));
  const theirs = await (await them.engines({ metamodel: NS })).engines.create(URI, root) as VellumDocument;
  await before?.(theirs);
  const { engines } = await me.engines({
    metamodel: NS,
    vellum: { keySettings: (reference: EReference) => list(reference, "eKeys").size > 0 ? settings : null },
  });
  const mine = await engines.open(URI) as VellumDocument;
  return { mine, theirs, engines, me, server };
}

/** They add an Eve and commit; I add another, and get her back. */
async function bothHireEve(mine: VellumDocument, theirs: VellumDocument): Promise<EObject> {
  hire(theirs, "Eve");
  await theirs.commit("theirs");
  return hire(mine, "Eve");
}

async function errorOf(action: () => Promise<void>) {
  try {
    await action();
  } catch (e) {
    expect(e).toBeInstanceOf(EDocumentException);
    const { code, diagnostic } = e as EDocumentException;
    return `${code} ${(diagnostic.values as Record<string, unknown>).count}`;
  }
  return "no error";
}

async function updateFindsOne(mine: VellumDocument): Promise<VellumKeyConflict> {
  expect(await errorOf(() => mine.update())).toBe("EDOC-702 1");
  expect(mine.keyConflicts()).toHaveLength(1);
  return mine.keyConflicts()[0];
}

const decide = (document: VellumDocument, conflict: VellumKeyConflict, choice: KeyResolution) =>
  document.resolveKeys(new Map([[conflict, choice]]));

async function bothSee(mine: VellumDocument, theirs: VellumDocument, expected: string[]) {
  await mine.commit("mine");
  await theirs.update();
  expect(names(mine)).toEqual(expected);
  expect(names(theirs)).toEqual(expected);
}

describe("duplicate keys (SH-10)", () => {
  it("only warns of a duplicate unless the policy says more", async () => {
    const { mine, theirs } = await company(null);
    await bothHireEve(mine, theirs);
    await mine.update();
    expect(mine.keyConflicts()).toEqual([]);
    await bothSee(mine, theirs, names(mine) as string[]);
    expect(names(mine)).toHaveLength(4);
  });

  it("Update merges, then asks about the duplicate", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    const eve = await bothHireEve(mine, theirs);
    const conflict = await updateFindsOne(mine);
    expect(conflict.reference).toBe(feature(department(mine, 0), "staff"));
    expect(conflict.owner).toBe(department(mine, 0));
    expect(conflict.keys.map((each) => each.name)).toEqual(["first", "last"]);
    expect(conflict.values).toEqual(["Eve", "Lee"]);
    expect(conflict.mine).toEqual([eve]);
    expect(conflict.theirs).toHaveLength(1);
    expect(conflict.rejected).toBe(false);
    expect(mine.conflictCount).toBe(0); // no element is in conflict by itself (SH-09)
    expect(await mine.conflicts()).toEqual([]);
    expect(staff(mine)).toHaveLength(4); // their Eve is in the document already
    expect(mine.objectState(eve)).toBe("CONFLICT");
    expect(mine.objectState(conflict.theirs[0])).toBe("CONFLICT");
    expect(mine.objectState(staff(mine)[0])).toBe("CLEAN");
  });

  it("ON-06 a merge of a branch asks about the keys both branches gave, and the branch's are theirs", async () => {
    const { mine: own, theirs: shared, server } = await company({ onDuplicate: "conflict" });
    await Promise.all([own.close(), shared.close()]);
    const servers = new Map([[SERVER, server]]);
    const open = async (browser: Browser, branch?: string) => (await browser.engines({
      metamodel: NS,
      vellum: {
        branchCopies: browser.branchCopies,
        workspace: (at, project, on) => browser.branchWorkspace(at, project, on),
        keySettings: (reference: EReference) => list(reference, "eKeys").size > 0 ? { onDuplicate: "conflict" } : null,
      },
    })).engines.open(URI, { branch }) as Promise<VellumDocument>;
    const theirs = await open(new Browser(servers, "them"));
    await theirs.branches!.switchTo(await theirs.branches!.createBranch("draft"));
    set(theirs, hire(theirs, "Eve"), "badge", 555);
    await theirs.commit("theirs");
    const me = new Browser(servers, "me");
    let mine = await open(me);
    const eve = hire(mine, "Eve");
    await mine.commit("mine"); // committed on trunk already, and still mine

    expect(await errorOf(() => mine.branches!.merge("draft"))).toBe("EDOC-702 1");
    expect(mine.keyConflicts()[0].mine).toEqual([eve]);
    expect(mine.keyConflicts()[0].theirs).toHaveLength(1); // the draft's, though it isn't committed on trunk
    expect(await errorOf(() => mine.commit("merge"))).toBe("EDOC-708 1");

    await mine.close("save");
    mine = await open(me);
    expect(await errorOf(() => mine.commit("merge"))).toBe("EDOC-708 1");
    const [conflict] = mine.keyConflicts();
    expect(conflict.mine).toHaveLength(1);
    expect(conflict.theirs.map((each) => each.eGet("badge"))).toEqual([555]); // after a Close and an Open too
    decide(mine, conflict, "KEEP_MINE");
    await mine.commit("merge");
    expect(names(mine)).toEqual(["Ann", "Bob", "Eve"]);
    expect(staff(mine)[2].eGet("badge")).toBe(0); // mine stayed
    expect((await me.branchCopies.get(SERVER, "company"))!.trunk.merge).toBeUndefined();
  });

  it("the renamed person is mine, whichever comes first", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    set(theirs, staff(theirs)[0], "first", "Eve");
    await theirs.commit("theirs");
    const bob = staff(mine)[1];
    set(mine, bob, "first", "Eve");
    const conflict = await updateFindsOne(mine);
    expect(conflict.mine).toEqual([bob]);
    expect(conflict.theirs).toEqual([staff(mine)[0]]);
  });

  it("refuses Commit until the duplicate is decided, and saves and sends nothing", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    await bothHireEve(mine, theirs);
    await updateFindsOne(mine);
    set(mine, staff(mine)[1], "badge", 7);
    let heard = 0;
    mine.addListener({ statesChanged: () => heard++ });
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 1");
    expect(heard).toBe(1);
    expect(mine.isSaveNeeded).toBe(true);
    await theirs.update();
    expect(staff(theirs)).toHaveLength(3);
  });

  it("another key settles it", async () => {
    const { mine, theirs } = await company({ onDuplicate: "reject" });
    const eve = await bothHireEve(mine, theirs);
    await updateFindsOne(mine);
    set(mine, eve, "first", "Eva");
    expect(mine.keyConflicts()).toEqual([]);
    expect(mine.objectState(eve)).toBe("NEW");
    mine.commandStack.undo();
    expect(mine.keyConflicts()).toHaveLength(1);
    mine.commandStack.redo();
    await bothSee(mine, theirs, names(mine) as string[]);
  });

  it("keeping all commits both, and forgets the choice once committed", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    const eve = await bothHireEve(mine, theirs);
    const conflict = await updateFindsOne(mine);
    let heard = 0;
    mine.addListener({ statesChanged: () => heard++ });
    decide(mine, conflict, "KEEP_ALL");
    expect(heard).toBe(1);
    expect(mine.keyConflicts()).toEqual([]);
    expect(mine.objectState(eve)).toBe("NEW");
    await bothSee(mine, theirs, names(mine) as string[]);
    expect(names(mine)).toHaveLength(4);
    set(mine, eve, "first", "Eva");
    await mine.commit("renamed");
    set(mine, eve, "first", "Eve");
    expect(await errorOf(() => mine.commit("back again"))).toBe("EDOC-708 1");
  });

  it("keeping all doesn't get a rejected key committed", async () => {
    const { mine, theirs } = await company({ onDuplicate: "reject" });
    await bothHireEve(mine, theirs);
    const conflict = await updateFindsOne(mine);
    expect(conflict.rejected).toBe(true);
    decide(mine, conflict, "KEEP_ALL");
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 1");
  });

  it("a third person with the key is a new question", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    await bothHireEve(mine, theirs);
    decide(mine, await updateFindsOne(mine), "KEEP_ALL");
    hire(mine, "Eve");
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
  });

  it("keeping mine deletes theirs and takes over the references to it", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    const eve = await bothHireEve(mine, theirs);
    set(theirs, department(theirs, 1), "head", staff(theirs)[2]);
    await theirs.commit("Eve leads");
    decide(mine, await updateFindsOne(mine), "KEEP_MINE");
    expect(names(mine)).toEqual(["Ann", "Bob", "Eve"]);
    expect(staff(mine)[2]).toBe(eve);
    expect(department(mine, 1).eGet("head")).toBe(eve);
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
    expect(department(theirs, 1).eGet("head")).toBe(staff(theirs)[2]);
  });

  it("keeping theirs deletes mine, and undo brings it back", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    const eve = await bothHireEve(mine, theirs);
    set(mine, department(mine, 0), "head", eve);
    const conflict = await updateFindsOne(mine);
    decide(mine, conflict, "KEEP_THEIRS");
    expect(staff(mine)).not.toContain(eve);
    expect(department(mine, 0).eGet("head")).toBe(conflict.theirs[0]);
    mine.commandStack.undo();
    expect(staff(mine)).toContain(eve);
    expect(department(mine, 0).eGet("head")).toBe(eve);
    expect(mine.keyConflicts()).toHaveLength(1); // undecided again
    mine.commandStack.redo();
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
    expect(department(theirs, 0).eGet("head")).toBe(staff(theirs)[2]);
  });

  it("combining gives theirs what only mine has, and undo takes it apart", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    const eve = await bothHireEve(mine, theirs);
    set(mine, eve, "badge", 7);
    set(mine, eve, "project", project(mine));
    set(mine, department(mine, 0), "head", eve);
    const conflict = await updateFindsOne(mine);
    const [kept] = conflict.theirs;
    expect(mine.keyDifferences(conflict)).toEqual([]);
    decide(mine, conflict, "COMBINE");
    const combined = () => [staff(mine).includes(eve), kept.eGet("badge"), kept.eGet("project"), department(mine, 0).eGet("head")];
    expect(combined()).toEqual([false, 7, project(mine), kept]);
    expect(mine.keyConflicts()).toEqual([]);
    mine.commandStack.undo();
    expect(combined()).toEqual([true, 0, null, eve]);
    expect(eve.eGet("project")).toBe(project(mine));
    expect(mine.keyConflicts()).toHaveLength(1); // undecided again
    mine.commandStack.redo();
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
    const their = staff(theirs)[2];
    expect([their.eGet("badge"), their.eGet("project"), department(theirs, 0).eGet("head")]).toEqual([7, project(theirs), their]);
    expect([...list(project(theirs), "crew")]).toEqual([their]);
  });

  it("combines only when whose value to take is decided for each that differs", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    set(theirs, hire(theirs, "Eve"), "badge", 8);
    await theirs.commit("theirs");
    const eve = hire(mine, "Eve");
    set(mine, eve, "badge", 7);
    const conflict = await updateFindsOne(mine);
    const [kept] = conflict.theirs;
    const [badge, ...more] = mine.keyDifferences(conflict);
    expect(more).toEqual([]);
    expect([badge.feature.name, badge.elements, badge.readOnly]).toEqual(["badge", [kept, eve], false]);
    const choices = new Map([[conflict, "COMBINE" as const]]);
    const taking = (element: EObject) => mine.resolveKeys(choices, new Map([[conflict, new Map([[badge, element]])]]));
    expect(() => mine.resolveKeys(choices)).toThrow("Whose badge to take isn't decided");
    expect(() => taking(staff(mine)[0])).toThrow(RangeError);
    expect(staff(mine)).toHaveLength(4); // nothing was changed
    taking(eve);
    expect(kept.eGet("badge")).toBe(7);
    mine.commandStack.undo();
    taking(kept); // asked for before the undo
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
    expect(staff(theirs)[2].eGet("badge")).toBe(8);
  });

  it("combining moves what mine contains, and those that share a key are the next to decide", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    put(theirs, theirs.root, "departments", unit("Sales", person("Eve")));
    await theirs.commit("theirs");
    const [eve, dee] = [person("Eve"), person("Dee")];
    put(mine, mine.root, "departments", unit("Sales", eve, dee));
    set(mine, department(mine, 0), "head", dee);
    decide(mine, await updateFindsOne(mine), "COMBINE");
    expect(list(mine.root, "departments").size).toBe(3);
    expect(names(mine, 2)).toEqual(["Eve", "Eve", "Dee"]);
    expect(department(mine, 0).eGet("head")).toBe(dee);
    const [next, ...more] = mine.keyConflicts();
    expect(more).toEqual([]);
    expect(next.mine).toEqual([eve]);
    decide(mine, next, "COMBINE");
    await mine.commit("mine");
    await theirs.update();
    expect(names(theirs, 2)).toEqual(["Eve", "Dee"]);
    expect(department(theirs, 0).eGet("head")).toBe(staff(theirs, 2)[1]);
  });

  it("combines elements that are all mine into the first", async () => {
    const { mine, theirs } = await company({ onDuplicate: "reject" });
    const eve = hire(mine, "Eve");
    set(mine, hire(mine, "Eve"), "badge", 7);
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
    decide(mine, mine.keyConflicts()[0], "COMBINE");
    expect(staff(mine)[2]).toBe(eve);
    expect(eve.eGet("badge")).toBe(7);
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
  });

  it("decides several at once as one command, with conflicts asked for before another edit", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    hire(theirs, "Dee");
    await bothHireEve(mine, theirs);
    hire(mine, "Dee");
    expect(await errorOf(() => mine.update())).toBe("EDOC-702 2");
    const conflicts = mine.keyConflicts();
    set(mine, staff(mine)[0], "badge", 7);
    mine.resolveKeys(new Map(conflicts.map((each) => [each, "KEEP_THEIRS"])));
    expect(names(mine)).toEqual(["Ann", "Bob", "Dee", "Eve"]);
    mine.commandStack.undo();
    expect(staff(mine)).toHaveLength(6);
  });

  it("Commit finds a duplicate that is all mine, saved or not", async () => {
    const { mine } = await company({ onDuplicate: "conflict" });
    hire(mine, "Eve");
    await mine.save();
    hire(mine, "Eve");
    expect(mine.keyConflicts()).toEqual([]); // nothing has looked yet
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
    const [conflict] = mine.keyConflicts();
    expect(conflict.mine).toHaveLength(2);
    expect(conflict.theirs).toEqual([]);
    expect(() => decide(mine, conflict, "KEEP_THEIRS")).toThrow(RangeError);
    expect(() => decide(mine, conflict, "KEEP_MINE")).toThrow(RangeError);
    expect(staff(mine)).toHaveLength(4);
  });

  it("Sync stops between the merge and the commit", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    await bothHireEve(mine, theirs);
    expect(await errorOf(() => mine.sync("mine"))).toBe("EDOC-702 1");
    expect(staff(mine)).toHaveLength(4); // their Eve came in
    await theirs.update();
    expect(staff(theirs)).toHaveLength(3); // mine wasn't sent
    expect(await errorOf(() => mine.sync("mine"))).toBe("EDOC-708 1");
    decide(mine, mine.keyConflicts()[0], "KEEP_ALL");
    await mine.sync("mine");
    await theirs.update();
    expect(staff(theirs)).toHaveLength(4);
  });

  it("a duplicate that was committed never stops a commit", async () => {
    const { mine } = await company({ onDuplicate: "reject" }, async (theirs) => {
      hire(theirs, "Eve");
      hire(theirs, "Eve");
      await theirs.commit("two Eves");
    });
    const eve = staff(mine)[2];
    set(mine, eve, "first", "Eva");
    set(mine, eve, "first", "Eve");
    set(mine, staff(mine)[0], "first", "Anna");
    mine.commandStack.execute(new DeleteCommand(mine.editingDomain, [eve]));
    mine.commandStack.undo(); // created again, at the same place with the same key
    await mine.commit("mine");
    expect(mine.keyConflicts()).toEqual([]);
  });

  it("resolving element conflicts finds the duplicates the merge leaves", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    await bothHireEve(mine, theirs);
    set(theirs, staff(theirs)[0], "first", "Anna");
    await theirs.commit("Anna");
    set(mine, staff(mine)[0], "first", "Annie");
    expect(await errorOf(() => mine.update())).toBe("EDOC-702 1");
    expect(await mine.conflicts()).toHaveLength(1); // only the name both changed
    expect(mine.keyConflicts()).toEqual([]); // nothing is merged yet
    await mine.resolve("KEEP_MINE");
    expect(mine.conflictCount).toBe(0);
    expect(mine.keyConflicts()).toHaveLength(1);
  });

  it("one key in two departments is no duplicate, until someone moves", async () => {
    const { mine, theirs } = await company({ onDuplicate: "reject" });
    hire(theirs, "Eve");
    await theirs.commit("theirs");
    const eve = hire(mine, "Eve", 1);
    await mine.update();
    await mine.commit("mine");
    put(mine, department(mine, 0), "staff", eve);
    expect(await errorOf(() => mine.commit("moved"))).toBe("EDOC-708 1");
    expect(mine.keyConflicts()[0].mine).toEqual([eve]);
  });

  it("across the document, moving an element that shared a key already changes nothing", async () => {
    const { mine } = await company({ onDuplicate: "reject", scope: "document" }, async (theirs) => {
      hire(theirs, "Cy");
      await theirs.commit("a second Cy");
    });
    put(mine, department(mine, 0), "staff", staff(mine, 1)[0]);
    await mine.commit("moved");
    hire(mine, "Cy", 1);
    expect(await errorOf(() => mine.commit("a third"))).toBe("EDOC-708 1");
    expect(mine.keyConflicts()[0].owner).toBeNull();
    expect(mine.keyConflicts()[0].theirs).toHaveLength(2);
  });

  it("a list that only refers to its elements: keeping theirs takes mine out of the list", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" }, async (document) => {
      hire(document, "Eve");
      const other = hire(document, "Eve", 1);
      put(document, project(document), "members", other);
      await document.commit("two Eves");
    });
    const eve = staff(mine)[2];
    put(mine, project(mine), "members", eve);
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 1");
    const [conflict] = mine.keyConflicts();
    expect(conflict.mine).toEqual([eve]);
    expect(mine.keyDifferences(conflict)).toEqual([]);
    expect(() => decide(mine, conflict, "COMBINE")).toThrow("Only the elements of a list that contains them");
    decide(mine, conflict, "KEEP_THEIRS");
    expect([...list(project(mine), "members")]).toEqual(conflict.theirs);
    expect(staff(mine)).toContain(eve);
    await bothSee(mine, theirs, ["Ann", "Bob", "Eve"]);
  });

  it("a department added with two of one name is a duplicate, and one deleted and brought back isn't", async () => {
    const { mine } = await company({ onDuplicate: "reject" }, async (theirs) => {
      hire(theirs, "Cy", 1);
      await theirs.commit("two of Cy");
    });
    mine.commandStack.execute(new DeleteCommand(mine.editingDomain, [department(mine, 1)]));
    mine.commandStack.undo();
    await mine.commit("brought back");
    put(mine, mine.root, "departments", add(object("Department"), "staff", person("Eve"), person("Eve")));
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
  });

  it("in a list that is one end of a two-way reference, whichever end was set", async () => {
    const { mine } = await company({ onDuplicate: "reject" }, async (document) => {
      const [ann, bob] = staff(document);
      set(document, bob, "first", "Ann");
      hire(document, "Ann", 1);
      set(document, ann, "project", project(document));
      set(document, bob, "project", project(document));
      await document.commit("three of Ann, two in the crew");
    });
    const [ann, bob] = staff(mine);
    set(mine, ann, "project", null);
    set(mine, ann, "project", project(mine));
    mine.commandStack.execute(new RemoveCommand(mine.editingDomain, project(mine), feature(project(mine), "crew"), [bob]));
    put(mine, project(mine), "crew", bob);
    await mine.commit("out and in again");
    const third = staff(mine, 1)[1];
    set(mine, third, "project", project(mine));
    expect(await errorOf(() => mine.commit("a third"))).toBe("EDOC-708 1");
    expect(mine.keyConflicts()[0].mine).toEqual([third]);
    mine.commandStack.undo();
    put(mine, project(mine), "crew", third);
    expect(mine.keyConflicts()[0].mine).toEqual([third]);
  });

  it("a new list that refers to two committed elements with one key has the duplicate", async () => {
    const { mine } = await company({ onDuplicate: "conflict" }, async (document) => {
      hire(document, "Cy");
      await document.commit("two of Cy");
    });
    put(mine, mine.root, "projects", add(object("Project"), "members", staff(mine)[2], staff(mine, 1)[0]));
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
  });

  it("a choice doesn't delete an element when another choice deleted the one to keep", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict", scope: "document" });
    put(theirs, theirs.root, "departments", unit("Sales", person("Eve")));
    await theirs.commit("theirs");
    const sales = put(mine, mine.root, "departments", unit("Sales"));
    const eve = hire(mine, "Eve");
    expect(await errorOf(() => mine.update())).toBe("EDOC-702 2");
    mine.resolveKeys(new Map(mine.keyConflicts().map((each) =>
      [each, each.reference.name === "departments" ? "KEEP_MINE" : "KEEP_THEIRS"])));
    expect(list(mine.root, "departments").contains(sales)).toBe(true);
    expect(staff(mine)).toContain(eve);
    expect(mine.keyConflicts()).toEqual([]);
  });

  it("refuses to delete what the element to keep is in, but takes it out of a list that only refers to it", async () => {
    const { mine } = await company({ onDuplicate: "conflict", scope: "document" }, async (document) => {
      const sales = put(document, department(document, 0), "units", unit("Sales"));
      put(document, project(document), "teams", sales);
      await document.commit("Sales");
    });
    const sales = list(department(mine, 0), "units").get(0);
    const inner = put(mine, sales, "units", unit("Sales"));
    hire(mine, "Cy");
    put(mine, project(mine), "teams", inner);
    expect(await errorOf(() => mine.commit("mine"))).toBe("EDOC-708 2");
    const about = (name: string) => mine.keyConflicts().find((each) => each.reference.name === name)!;
    expect(() => mine.resolveKeys(new Map([[about("staff"), "KEEP_THEIRS"], [about("units"), "KEEP_MINE"]]))).toThrow(RangeError);
    expect(names(mine)).toEqual(["Ann", "Bob", "Cy"]); // nothing was changed
    decide(mine, about("teams"), "KEEP_MINE");
    expect([...list(project(mine), "teams")]).toEqual([inner]);
    expect(list(department(mine, 0), "units").contains(sales)).toBe(true);
  });

  it("Sync refuses a duplicate that is all mine before it brings anything in", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    hire(theirs, "Dee");
    await theirs.commit("theirs");
    hire(mine, "Eve");
    hire(mine, "Eve");
    expect(await errorOf(() => mine.sync("mine"))).toBe("EDOC-708 2");
    expect(names(mine)).toEqual(["Ann", "Bob", "Eve", "Eve"]);
  });

  it("an unset key counts as its default, as it was committed", async () => {
    const { mine } = await company({ onDuplicate: "reject" }, async (theirs) => {
      for (const eve of [person("Eve"), person("Eve")]) {
        eve.eUnset("last");
        put(theirs, department(theirs, 0), "staff", eve);
      }
      await theirs.commit("two Eves");
    });
    const eve = staff(mine)[2];
    set(mine, eve, "last", "Ray");
    set(mine, eve, "last", "Lee"); // set to the default, which it had by being unset
    set(mine, staff(mine)[0], "badge", 7);
    await mine.commit("mine");
    expect(mine.keyConflicts()).toEqual([]);
  });

  it("the options of one Open replace the engine's settings", async () => {
    const { mine, engines } = await company({ onDuplicate: "reject" });
    await mine.close();
    const again = await engines.open(URI, { keySettings: () => null } as never) as VellumDocument;
    hire(again, "Eve");
    hire(again, "Eve");
    await again.commit("two Eves");
    expect(staff(again)).toHaveLength(4);
  });

  it("a mistake in the policy is a warning of the resource, also after Save As...", async () => {
    const { mine } = await company({ keys: ["surname"], onDuplicate: "reject" });
    const warnings = () => mine.rootResource.warnings.map((each) => each.message).filter((each) => each.startsWith("Department.staff: "));
    expect(warnings()).toHaveLength(1);
    await mine.save();
    expect(warnings()).toHaveLength(1);
    await mine.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(warnings()).toHaveLength(1);
  });

  it("Save As... leaves nothing to decide: the new project has everything", async () => {
    const { mine, theirs } = await company({ onDuplicate: "conflict" });
    await bothHireEve(mine, theirs);
    await updateFindsOne(mine);
    await mine.saveAs(`vellum://${SERVER}/copy/copy`);
    expect(mine.keyConflicts()).toEqual([]);
    set(mine, staff(mine)[0], "badge", 7);
    await mine.commit("mine");
  });
});

describe("Vellum's own question about keys", () => {
  const field = (n: string, k: "ATTRIBUTE" | "REFERENCE", up: number, extra = {}) => ({
    n, k, lo: 0, up, m: up !== 1, t: k === "ATTRIBUTE" ? "EString" : "Person", vk: "UNCHECKED", el: [], hd: false,
    un: false, rt: k === "ATTRIBUTE" ? null : "Person", ...extra,
  });
  /** What Vellum's server derives from the company's metamodel, in its codec's form. */
  const SCHEMA = {
    mm: NS,
    c: [
      { n: "Department", ab: false, ct: ["Department"], df: ["staff", "head"], f: [
        field("staff", "REFERENCE", -1, { cn: true, uq: true, ek: ["first", "last"] }), field("head", "REFERENCE", 1),
      ] },
      { n: "Person", ab: false, ct: ["Person"], df: ["first", "last", "badge"], f: [
        field("first", "ATTRIBUTE", 1), field("last", "ATTRIBUTE", 1), field("badge", "ATTRIBUTE", 1),
      ] },
    ],
    a: [],
  };

  it("stops a merge the key policy lets through when the workspace knows the lists' keys", async () => {
    const { mine, theirs, server } = await company(null);
    server.govern("company", SCHEMA);
    await bothHireEve(mine, theirs);
    expect(await errorOf(() => mine.update())).toMatch(/^EDOC-702 /);
    expect(mine.conflictCount).toBeGreaterThan(0);
    expect(mine.keyConflicts()).toEqual([]);
    expect(staff(mine)).toHaveLength(3); // nothing merged
  });

  it("isn't asked with withoutKeys, which leaves it to the key policy", async () => {
    for (const [settings, error] of [[null, "no error"], [{ onDuplicate: "conflict" }, "EDOC-702 1"]] as const) {
      const { mine, theirs, server } = await company(settings, undefined, withoutKeys);
      server.govern("company", SCHEMA);
      await bothHireEve(mine, theirs);
      expect(await errorOf(() => mine.update())).toBe(error);
      expect(mine.conflictCount).toBe(0);
      expect(staff(mine)).toHaveLength(4);
    }
  });

  it("withoutKeys removes the lists' keys and nothing else", () => {
    const schema = { v: 1, c: [{ n: "A", f: [{ n: "list", ct: 1, ek: ["x"] }, { n: "x" }] }, { n: "B" }], e: { ek: 1 } };
    expect(withoutKeys(schema)).toEqual({ v: 1, c: [{ n: "A", f: [{ n: "list", ct: 1 }, { n: "x" }] }, { n: "B" }], e: { ek: 1 } });
    expect(schema.c[0].f![0].ek).toEqual(["x"]);
    expect(withoutKeys(null)).toBeNull();
  });
});
