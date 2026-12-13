// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Run with: node --test web/test/*.test.ts (Node.js 22.18 or later, which runs TypeScript without a build step).
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { test } from "node:test";
import { CATALOG_VERSION, EDocumentError, ERRORS, errorInfo, fill, message, recovery } from "../src/index.ts";

const spec = JSON.parse(readFileSync(new URL("../../docs/spec/errors.json", import.meta.url), "utf8"));

test("SPI-07 the catalog has every code errors.json has, in order", () => {
  assert.equal(CATALOG_VERSION, spec.version);
  assert.deepEqual(
    ERRORS.map((e) => e.code),
    spec.errors.map((e: { code: string }) => e.code),
  );
  assert.deepEqual(JSON.parse(JSON.stringify(ERRORS)), spec.errors);
});

test("SPI-07 EDOC-101 fills its message and recovery", () => {
  const error = EDocumentError.NOT_FOUND;
  assert.equal(error.code, "EDOC-101");
  assert.equal(message(error, { uri: "Orders" }), "Orders was not found.");
  assert.equal(recovery(error, {}), "Choose another document");
  assert.equal(errorInfo("EDOC-101"), error);
  assert.equal(errorInfo("EDOC-999"), undefined);
});

test("SPI-07 EDOC-303 picks the singular form for 1 and the plural otherwise", () => {
  const error = EDocumentError.UNRESOLVED_REFERENCES;
  assert.equal(message(error, { count: 1, uri: "Orders" }), "1 reference in Orders could not be resolved.");
  assert.equal(message(error, { count: 3, uri: "Orders" }), "3 references in Orders could not be resolved.");
  assert.equal(message(error, { count: "1", uri: "Orders" }), "1 reference in Orders could not be resolved.");
  assert.equal(message(error, { count: 0, uri: "Orders" }), "0 references in Orders could not be resolved.");
});

test("SPI-07 a placeholder without a value is left as written", () => {
  assert.equal(fill("{uri} was not found on {server}.", { uri: "Orders" }), "Orders was not found on {server}.");
  assert.equal(fill("{count} {count:error/errors}", {}), "{count} {count:error/errors}");
});

test("every message names only placeholders the entry lists", () => {
  for (const error of ERRORS) {
    const named = new Set([...`${error.message} ${error.recovery}`.matchAll(/\{(\w+)/g)].map((m) => m[1]));
    assert.deepEqual([...named].sort(), [...new Set(error.placeholders)].sort(), error.code);
  }
});

test("the icons are the brand's SVGs", () => {
  const brand = new URL("../../docs/brand/icons/", import.meta.url);
  const shipped = new URL("../icons/", import.meta.url);
  const names = readdirSync(brand).filter((n) => n.endsWith(".svg")).sort();
  assert.deepEqual(readdirSync(shipped).filter((n) => n.endsWith(".svg")).sort(), names);
  for (const name of names) {
    assert.equal(readFileSync(new URL(name, shipped), "utf8"), readFileSync(new URL(name, brand), "utf8"), name);
  }
});
