// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import { expect, test } from "vitest";
import { formatAddress, parseAddress } from "../src/address.ts";

test("SPI-02: addresses are the desktop's", () => {
  expect(parseAddress("emfstore://models.example.com/_a1/sales/Orders%202026")).toEqual({
    server: "models.example.com",
    project: "_a1",
    path: ["sales", "Orders 2026"],
  });
  expect(parseAddress("emfstore://localhost:9443/_a1")).toEqual({ server: "localhost:9443", project: "_a1", path: [] });
  expect(parseAddress("emfstore://localhost:8080/_a1")?.server).toBe("localhost");
  for (const uri of ["emfstore://localhost/_a1/sales/Orders%202026", "emfstore://localhost:9443/_a1/%C3%84pfel"]) {
    expect(formatAddress(parseAddress(uri)!)).toBe(uri);
  }
});

test("SPI-02: other forms name no document", () => {
  for (const uri of [
    "emfstore://localhost",
    "emfstore://localhost/",
    "emfstore://localhost/_a1/",
    "emfstore://localhost/_a1//Orders",
    "emfstore://localhost/_a1/../Orders",
    "emfstore://localhost/_a1/a%2Fb",
    "emfstore://localhost/_a1/%",
    "emfstore://localhost:0/_a1",
    "emfstore://localhost/_a1?x",
    "emfstore://localhost/new/Orders",
    "emfstore://localhost/local/3/Orders",
    "vellum://localhost/a/a",
  ]) {
    expect(parseAddress(uri), uri).toBeNull();
  }
});
