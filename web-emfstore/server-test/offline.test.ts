// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Documents of projects that the browser keeps local copies of (05-browser.md, EMFStore engine, Local copies).
import { afterEach, beforeAll, expect, test } from "vitest";
import {
  add, answering, Browser, closeAll, issue, issues, newPage, newProject, open, registerModel, set, setup, titles, until, useLastProjects,
} from "./support.ts";

beforeAll(registerModel);
useLastProjects(5);
afterEach(closeAll);

const code = (expected: string) => expect.objectContaining({ code: expected });

test("SH-04: saved changes outlive the page and are committed after working without a connection", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const browser = new Browser();
  let page = await newPage(browser);
  let orders = await open(page, uri);
  add(orders, orders.root, "issues", issue("Saved"));
  await orders.save();
  set(orders, issues(orders)[0], "title", "Unsaved");
  await orders.close("discard");

  browser.isOnline = false;
  page = await newPage(browser);
  expect(await page.localProjects(setup.server)).toEqual([
    { uri: project, name: expect.stringMatching(/^Browser/), hasPending: true, savedAt: expect.any(Date) },
  ]);
  expect(await page.documents(project)).toContain(uri);
  orders = await open(page, uri);
  expect(titles(orders)).toEqual(["Order 1", "Order 2", "Saved"]);
  expect([orders.hasPending, orders.isSaveNeeded, orders.objectState(issues(orders)[2])]).toEqual([true, false, "NEW"]);
  set(orders, issues(orders)[0], "title", "Offline");
  await orders.save();
  await page.create(`${project}/sales/New`, issue("New"));
  await expect(orders.commit("Offline")).rejects.toEqual(code("EDOC-601"));
  await expect(orders.update()).rejects.toEqual(code("EDOC-601"));
  expect(orders.hasPending).toBe(true);

  const theirs = await open(await newPage(), uri);
  set(theirs, issues(theirs)[1], "title", "Theirs");
  await theirs.commit("Theirs");
  browser.isOnline = true;
  await expect(orders.sync("Offline"), "the server wants a login").rejects.toEqual(code("EDOC-501"));
  await browser.client.logIn(setup.user, setup.password);
  await orders.sync("Offline");
  expect(titles(orders)).toEqual(["Offline", "Theirs", "Saved"]);
  expect([orders.hasPending, await page.localProjects(setup.server)]).toEqual([false, [expect.objectContaining({ hasPending: false })]]);
  await theirs.update();
  expect(titles(theirs)).toEqual(["Offline", "Theirs", "Saved"]);
  // after the login, the page hears of new versions again
  set(theirs, issues(theirs)[1], "title", "Later");
  await theirs.commit("Later");
  await until(() => orders.isOutOfDate);
});

test("a conflict that came up while there was no connection is decided as usual", async () => {
  const uri = `${newProject()}/sales/Orders`;
  const browser = new Browser();
  let orders = await open(await newPage(browser), uri);
  set(orders, issues(orders)[0], "title", "Mine");
  await orders.save();
  await orders.close();
  const theirs = await open(await newPage(), uri);
  set(theirs, issues(theirs)[0], "title", "Theirs");
  await theirs.commit("Theirs");
  orders = await open(await newPage(browser), uri);
  expect(titles(orders)).toEqual(["Mine", "Order 2"]);
  await until(() => orders.isOutOfDate);
  await expect(orders.sync("Mine")).rejects.toEqual(code("EDOC-702"));
  await orders.resolve("KEEP_THEIRS");
  await orders.close();
  orders = await open(await newPage(browser), uri);
  expect([titles(orders), orders.hasPending]).toEqual([["Theirs", "Order 2"], false]);
});

test("one tab has the local copy, and others can read the project", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const browser = new Browser();
  const [first, second] = [await newPage(browser), await newPage(browser)];
  const orders = await open(first, uri);
  await expect(second.open(uri)).rejects.toEqual(code("EDOC-105"));
  await expect(second.deleteLocal(project)).rejects.toEqual(code("EDOC-105"));
  await expect(first.deleteLocal(project)).rejects.toEqual(code("EDOC-105"));
  expect(titles(await open(second, uri, { readOnly: true }))).toEqual(["Order 1", "Order 2"]);
  await expect(second.open(`${project}/shared/Products`)).rejects.toEqual(code("EDOC-105"));
  await orders.close();
  const moved = await open(second, `${project}/shared/Products`);
  add(moved, moved.root, "issues", issue("Product 2"));
  await moved.save(answering(true));
  await moved.close();
  await second.deleteLocal(project);
  expect(await second.localProjects(setup.server)).toEqual([]);
  expect(titles(await open(first, `${project}/shared/Products`))).toEqual(["Product 1"]);
});

test("a project that was never opened needs a connection", async () => {
  const browser = new Browser();
  browser.isOnline = false;
  const page = await newPage(browser);
  await expect(page.open(`${newProject()}/sales/Orders`)).rejects.toEqual(code("EDOC-601"));
  expect(await page.localProjects(setup.server)).toEqual([]);
});
