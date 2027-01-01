// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import { EDocumentError, EDocumentException } from "@humanfactor/bindery-web";
import { CopyInUseError, ModelChangedError, ServerError, UnknownModelError } from "emfstore-web-client";
import { expect, test } from "vitest";
import { EmfStoreDocumentEngine } from "../src/index.ts";
import { failure } from "../src/errors.ts";

const uri = "emfstore://models.example.com/_a1/sales/Orders";
const server = "models.example.com";

test("WEB-08: what the server answers has the desktop's codes", () => {
  const codes = [
    [0, "EDOC-601"],
    [401, "EDOC-501"],
    [403, "EDOC-502"],
    [404, "EDOC-101"],
    [409, "EDOC-703"],
    [410, "EDOC-705"],
    [423, "EDOC-707"],
    [500, "EDOC-401"],
    [503, "EDOC-604"],
  ] as const;
  for (const [status, code] of codes) {
    const cause = new ServerError(status, "The reason.");
    const made = failure(cause, uri, server, "write");
    expect([made.code, made.cause]).toEqual([code, cause]);
    expect(made.message, "every placeholder has a value").not.toMatch(/[{}]|undefined/);
  }
  expect(failure(new UnknownModelError(["http://a/1"]), uri, server, "read").message).toContain("http://a/1");
  expect(failure(new CopyInUseError(), uri, server, "read").code).toBe("EDOC-112");
  expect(failure(new ModelChangedError(), uri, server, "write").code).toBe("EDOC-206");
  const unknown = new ModelChangedError({ cause: new UnknownModelError(["http://a/1"]) });
  expect(failure(unknown, uri, server, "read")).toMatchObject({ code: "EDOC-201", message: expect.stringContaining("http://a/1") });
  const known = new EDocumentException(EDocumentError.READ_ONLY, { uri: "Orders" });
  expect(failure(known, uri, server, "read")).toBe(known);
});

test("WEB-08: a project that can't be loaded is asked for again by the next Open", async () => {
  let asked = 0;
  const engine = new EmfStoreDocumentEngine({
    client: (name) => {
      expect(name).toBe(server);
      asked++;
      throw new ServerError(0, "No connection");
    },
  });
  await expect(engine.open(uri)).rejects.toMatchObject({ code: "EDOC-601" });
  await expect(engine.open(uri)).rejects.toMatchObject({ code: "EDOC-601" });
  expect([asked, await engine.hasPending()]).toEqual([2, false]);
  await expect(engine.open("emfstore://models.example.com/new/Orders")).rejects.toMatchObject({ code: "EDOC-102" });
});
