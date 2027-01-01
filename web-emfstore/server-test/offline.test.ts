// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Documents of projects that the browser keeps local copies of (05-browser.md, Working offline).
import { XmiDocumentEngine } from "@humanfactor/bindery-web";
import { afterEach, beforeAll, expect, test } from "vitest";
import {
  add, answering, Browser, closeAll, issue, issues, newPage, newProject, open, registerModel, set, setup, titles, until, useLastProjects,
} from "./support.ts";

beforeAll(registerModel);
useLastProjects(9);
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
  expect(await page.localCopies(setup.server)).toEqual([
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
  expect([orders.hasPending, await page.localCopies(setup.server)]).toEqual([false, [expect.objectContaining({ hasPending: false })]]);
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

test("EDOC-112: one window has the local copy, and others can read the project from the server", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const browser = new Browser();
  const [first, second] = [await newPage(browser), await newPage(browser)];
  const orders = await open(first, uri);
  add(orders, orders.root, "issues", issue("Saved"));
  await orders.save();
  const no = answering(false);
  await expect(second.open(uri, no)).rejects.toEqual(code("EDOC-112"));
  expect(no.asked).toEqual(["Orders belongs to a project that is open in another window."]);
  await expect(second.create(`${project}/New`, issue("New"), answering(true))).rejects.toEqual(code("EDOC-112"));
  await expect(second.removeLocalCopy(project, answering(true))).rejects.toEqual(code("EDOC-105"));
  await expect(first.removeLocalCopy(project, answering(true))).rejects.toEqual(code("EDOC-105"));
  const read = await open(second, uri, answering(true));
  expect([read.isReadOnly, titles(read)]).toEqual([true, ["Order 1", "Order 2"]]);
  await expect(read.commit("")).rejects.toEqual(code("EDOC-402"));
  await orders.close();
  const moved = await open(second, `${project}/shared/Products`);
  expect([moved.isReadOnly, moved.hasPending]).toEqual([false, true]);
});

test("a copy leaves the device with removeLocalCopy only, which asks if changes would be lost", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const page = await newPage(new Browser());
  let orders = await open(page, uri);
  add(orders, orders.root, "issues", issue("Saved"));
  await orders.close("save");
  expect(await page.hasPending()).toBe(true);
  await expect(page.removeLocalCopy(project, answering(false))).rejects.toEqual(code("EDOC-103"));
  await page.removeLocalCopy(project, answering(true));
  expect([await page.localCopies(setup.server), await page.hasPending()]).toEqual([[], false]);
  orders = await open(page, uri);
  expect(titles(orders)).toEqual(["Order 1", "Order 2"]);
  await orders.close();
  await page.removeLocalCopy(project); // nothing to lose
  expect(await page.localCopies(setup.server)).toEqual([]);
});

test("Checkout replaces the local copy after asking, and Open finds a document that was added since", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const browser = new Browser();
  const page = await newPage(browser);
  let orders = await open(page, uri);
  add(orders, orders.root, "issues", issue("Mine"));
  await orders.save();
  await expect(page.checkout(uri, answering(true))).rejects.toEqual(code("EDOC-105"));
  await orders.close();
  const theirs = await open(await newPage(), uri);
  add(theirs, theirs.root, "issues", issue("Theirs"));
  await theirs.commit("Theirs");
  await expect(page.checkout(uri, answering(false))).rejects.toEqual(code("EDOC-103"));
  await expect(page.checkout(`${project}/sales/None`, answering(true))).rejects.toEqual(code("EDOC-101"));
  browser.isOnline = false;
  await expect(page.checkout(uri, answering(true))).rejects.toEqual(code("EDOC-601"));
  browser.isOnline = true;
  orders = await open(page, uri);
  expect(titles(orders), "nothing is lost so far").toEqual(["Order 1", "Order 2", "Mine"]);
  await orders.close();
  orders = (await page.checkout(uri, answering(true))) as typeof orders;
  expect([titles(orders), orders.hasPending]).toEqual([["Order 1", "Order 2", "Theirs"], false]);
  await orders.close();

  const added = await theirs.engine.create(`${project}/sales/Added`, issue("Added")) as typeof orders;
  await added.commit("Added");
  browser.isOnline = false;
  await expect(page.open(`${project}/sales/Added`)).rejects.toEqual(code("EDOC-601"));
  browser.isOnline = true;
  expect((await open(page, `${project}/sales/Added`)).displayName).toBe("Added");
  await expect(page.open(`${project}/sales/None`)).rejects.toEqual(code("EDOC-101"));
});

test("SPI-05, EDOC-206: changes from before a model upgrade can only be saved elsewhere", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const browser = new Browser();
  const page = await newPage(browser);
  const orders = await open(page, uri);
  const products = await open(page, `${project}/shared/Products`);
  add(orders, orders.root, "issues", issue("Mine"));
  browser.isUpgraded = true;
  await expect(orders.commit("Mine", answering(true))).rejects.toMatchObject({
    code: "EDOC-206",
    message: expect.stringMatching(/^Your uncommitted changes to Orders can't move to version \S+ of its metamodel: /),
  });
  expect([orders.isReadOnly, products.isReadOnly, orders.hasPending, orders.isSaveNeeded]).toEqual([true, true, true, false]);
  expect(orders.commandStack.canUndo()).toBe(false);
  await expect(orders.sync("Mine")).rejects.toEqual(code("EDOC-206"));
  await expect(orders.saveAs(`${project}/sales/Copy`)).rejects.toEqual(code("EDOC-206"));
  await expect(page.create(`${project}/sales/New`, issue("New"))).rejects.toEqual(code("EDOC-206"));
  const elsewhere = new XmiDocumentEngine();
  const copy = await orders.saveOn("mem:/orders.xmi", answering(true), elsewhere);
  expect(titles(copy)).toEqual(["Order 1", "Order 2", "Mine"]);
  await copy.close();
  await orders.close();
  await products.close();
  browser.isUpgraded = false;
  expect(titles(await page.checkout(uri, answering(true)))).toEqual(["Order 1", "Order 2"]);
});

test("EDOC-401: Save fails when the disk is full, and a Commit succeeds", async () => {
  const uri = `${newProject()}/sales/Orders`;
  const browser = new Browser();
  const problems: string[] = [];
  const page = await newPage(browser, (project) => problems.push(project));
  const orders = await open(page, uri);
  add(orders, orders.root, "issues", issue("Mine"));
  browser.isFull = true;
  await expect(orders.save()).rejects.toEqual(code("EDOC-401"));
  expect([orders.isSaveNeeded, orders.hasPending]).toEqual([true, false]);
  browser.isFull = false;
  await orders.save();
  browser.client.workAs("somebody else");
  await expect(orders.commit("Mine"), "nobody sends another user's changes").rejects.toEqual(code("EDOC-501"));
  await browser.client.logIn(setup.user, setup.password);
  browser.beforeSending = () => {
    browser.isFull = true;
  };
  await orders.commit("Mine");
  expect([orders.hasPending, problems.length > 0, new Set(problems).size]).toEqual([false, true, 1]);
  browser.isFull = false;
  expect(titles(await open(await newPage(), uri))).toEqual(["Order 1", "Order 2", "Mine"]);
});

test("a project that was never opened needs a connection", async () => {
  const browser = new Browser();
  browser.isOnline = false;
  const page = await newPage(browser);
  await expect(page.open(`${newProject()}/sales/Orders`)).rejects.toEqual(code("EDOC-601"));
  expect(await page.localCopies(setup.server)).toEqual([]);
});
