// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Working out the server's value of a list from the operations on both sides (05-browser.md, Conflict resolution;
// SH-09). Vellum merges list changes by itself, so these feed operations in Vellum's wire form directly.
import { beforeAll, describe, expect, it } from "vitest";
import { create, type EClass, globalRegistry, type EObject, type EPackage } from "@emf-sapwood/core";
import { conflictFeatures } from "../src/conflict-values.ts";
import { LIBRARY, registerLibrary } from "./support.ts";

beforeAll(registerLibrary);

async function library() {
  const pkg = globalRegistry.getEPackage(LIBRARY) as EPackage;
  const root = create(pkg.getEClassifier("Library") as EClass);
  const books = root.eClass().getEStructuralFeature("books")!;
  const list = () => [...(root.eGet(books) as Iterable<EObject>)];
  for (let i = 0; i < 3; i++) {
    (root.eGet(books) as { add(book: EObject): void }).add(create(pkg.getEClassifier("Book") as EClass));
  }
  const ids = new Map(list().map((book, i) => [`b${i}`, book]));
  const find = (id: string) => ids.get(id) ?? null;
  return { root, books, list, find };
}

const move = (oldIndex: number, newIndex: number) => ({ op: "moveRef", element: "lib", feature: "books", value: "x", oldIndex, newIndex });

describe("a list's values in a conflict", () => {
  it("undoes the pending operations and does the incoming ones", async () => {
    const { root, books, list, find } = await library();
    const [b0, b1, b2] = list();
    (root.eGet(books) as { move(to: number, from: number): void }).move(1, 0); // the model has the pending move done
    const [feature] = conflictFeatures(root, "lib", [move(0, 1)], [move(0, 2)], find);
    expect(feature.feature).toBe(books);
    expect(feature.mine).toEqual([b1, b0, b2]);
    expect(feature.theirs).toEqual([b1, b2, b0]);
  });

  it("gives an object the local copy doesn't have as undefined, and leaves out features only one side changed", async () => {
    const { root, list, find } = await library();
    const [b0, b1, b2] = list();
    const pending = [move(0, 0), { op: "attribute", element: "lib", feature: "name", oldValue: null, newValue: { k: "s", v: "Ana's" } }];
    const incoming = [{ op: "multiRef", element: "lib", feature: "books", isAdd: true, index: 1, values: ["new"] }];
    const features = conflictFeatures(root, "lib", pending, incoming, find);
    expect(features.map((each) => each.feature.name)).toEqual(["books"]);
    expect(features[0].theirs).toEqual([b0, undefined, b1, b2]);
  });

  it("reads attribute values back from Vellum's wire form", async () => {
    const { root, find } = await library();
    const pending = [{ op: "attribute", element: "lib", feature: "name", oldValue: null, newValue: { k: "s", v: "Ana's" } }];
    const incoming = [
      { op: "attribute", element: "lib", feature: "name", oldValue: null, newValue: { k: "s", v: "Bob's draft" } },
      { op: "composite", subOperations: [{ op: "attribute", element: "lib", feature: "name", oldValue: null, newValue: { k: "s", v: "Bob's" } }] },
    ];
    const [feature] = conflictFeatures(root, "lib", pending, incoming, find);
    expect(feature.mine).toBe(root.eGet(root.eClass().getEStructuralFeature("name")!));
    expect(feature.theirs).toBe("Bob's");
  });
});
