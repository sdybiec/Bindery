// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

import { ResourceSet } from "@emf-sapwood/core";
import { afterEach, beforeAll, expect, test } from "vitest";
import { EDocumentEngines } from "@humanfactor/bindery-web";
import type { EmfStoreDocument } from "../src/index.ts";
import { add, answering, closeAll, Connection, issue, issues, newPage, newProject, newStorage, open, registerModel, set, setup, titles, tracker, until } from "./support.ts";

beforeAll(registerModel);
afterEach(closeAll);

const code = (expected: string) => expect.objectContaining({ code: expected });

test("DIR-01: opens the desktop's documents by their addresses", async () => {
  const project = newProject();
  const page = await newPage();
  expect((await page.documents(project)).sort()).toEqual([
    expect.stringMatching(/\/Browser%20\d+$/), // the element the project was made with, which isn't in a folder
    `${project}/sales/Orders`,
    `${project}/shared/Products`,
  ]);
  const orders = await open(page, `${project}/sales/Orders`);
  expect(orders.displayName).toBe("Orders");
  expect(titles(orders)).toEqual(["Order 1", "Order 2"]);
  expect(orders.rootResource.contents.toArray()).toEqual([orders.root]);
  expect(() => orders.rootResource.contents.add(tracker())).toThrow("one root element");
  expect(await open(page, `${project}/sales/Orders`)).toBe(orders);
  await expect(page.open(project)).rejects.toEqual(code("EDOC-102"));
  await expect(page.open(`${project}/sales`)).rejects.toEqual(code("EDOC-101"));
  await expect(page.open(`${project}/sales/None`)).rejects.toEqual(code("EDOC-101"));
  await expect(page.open(`emfstore://${setup.server}/_none/Orders`)).rejects.toEqual(code("EDOC-101"));
  await orders.close();
});

test("DIR-01: a project without folders opens by its own address", async () => {
  const page = await newPage();
  const old = await open(page, `emfstore://${setup.server}/${setup.old}`);
  expect(old.uri).toBe(`emfstore://${setup.server}/${setup.old}/Old`);
  expect(titles(old)).toEqual(["One"]);
  await old.close();
});

test("SH-04: Save commits nothing, Commit sends, and another page gets it with Update", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  let serverChanged = 0;
  theirs.addListener({ serverChanged: () => serverChanged++ });
  add(orders, orders.root, "issues", issue("Order 3"));
  expect(orders.isSaveNeeded).toBe(true);
  await orders.save();
  expect([orders.isSaveNeeded, orders.hasPending, await mine.hasPending()]).toEqual([false, true, true]);
  await theirs.update();
  expect(titles(theirs)).toEqual(["Order 1", "Order 2"]);

  const root = theirs.root;
  await orders.commit("Added Order 3");
  expect([orders.hasPending, orders.isOutOfDate]).toEqual([false, false]);
  await until(() => theirs.isOutOfDate);
  expect(serverChanged).toBe(1);
  expect(titles(theirs), "nothing comes before Update").toEqual(["Order 1", "Order 2"]);
  await theirs.update();
  expect(titles(theirs)).toEqual(["Order 1", "Order 2", "Order 3"]);
  expect(theirs.root, "the elements stay the same objects").toBe(root);
  expect([theirs.isOutOfDate, serverChanged]).toEqual([false, 2]);
  await orders.close();
  await theirs.close();
});

test("SH-04: a Commit behind the server fails with EDOC-703, and Sync brings both together", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  add(theirs, theirs.root, "issues", issue("Theirs"));
  await theirs.commit("Theirs");
  set(orders, issues(orders)[0], "title", "Mine");
  await expect(orders.commit("Mine")).rejects.toEqual(code("EDOC-703"));
  expect([orders.isOutOfDate, orders.hasPending, orders.isSaveNeeded]).toEqual([true, true, false]);
  await orders.sync("Mine");
  expect(titles(orders)).toEqual(["Mine", "Order 2", "Theirs"]);
  expect([orders.isOutOfDate, orders.hasPending]).toEqual([false, false]);
  expect(orders.commandStack.canUndo()).toBe(false);
  await theirs.update();
  expect(titles(theirs)).toEqual(["Mine", "Order 2", "Theirs"]);
});

test("SH-04: Update keeps changes that aren't committed", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  set(theirs, issues(theirs)[1], "title", "Theirs");
  await theirs.commit("Theirs");
  add(orders, orders.root, "issues", issue("Mine"));
  const added = issues(orders)[2];
  await orders.update();
  expect(titles(orders)).toEqual(["Order 1", "Theirs", "Mine"]);
  expect([orders.hasPending, orders.isSaveNeeded]).toEqual([true, false]);
  expect(issues(orders).map((each) => orders.objectState(each))).toEqual(["CLEAN", "CLEAN", "NEW"]);
  expect(orders.objectState(orders.root)).toBe("CHANGED");
  expect(issues(orders)[2]).toBe(added);
  await orders.commit("Mine");
  expect(orders.objectState(added)).toBe("CLEAN");
  await theirs.update();
  expect(titles(theirs)).toEqual(["Order 1", "Theirs", "Mine"]);
  await new Promise((resolve) => setTimeout(resolve, 300));
  expect([orders.isOutOfDate, theirs.isOutOfDate], "nobody hears of versions they have").toEqual([false, false]);
});

test("SH-09: a conflict changes nothing, shows both sides, and is decided for each element", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  set(theirs, issues(theirs)[0], "title", "Theirs 1");
  set(theirs, issues(theirs)[1], "title", "Theirs 2");
  await theirs.commit("Theirs");
  set(orders, issues(orders)[0], "title", "Mine 1");
  set(orders, issues(orders)[1], "title", "Mine 2");
  await expect(orders.sync("Mine")).rejects.toMatchObject({
    code: "EDOC-702",
    message: "Update found 2 conflicts in Orders.",
  });
  expect(titles(orders)).toEqual(["Mine 1", "Mine 2"]);
  const [first, second] = issues(orders);
  const conflicts = new Map(orders.conflicts().map((each) => [each.element, each]));
  for (const [element, number] of [[first, 1], [second, 2]] as const) {
    const { deleted, linked, features } = conflicts.get(element)!;
    expect([deleted, linked, features.map((each) => [each.feature.name, each.mine, each.theirs])])
      .toEqual([false, [], [["title", `Mine ${number}`, `Theirs ${number}`]]]);
  }
  expect([orders.conflictCount, orders.objectState(first)]).toEqual([2, "CONFLICT"]);

  // another change to the same comes in while the user decides
  set(theirs, issues(theirs)[1], "title", "Theirs 2b");
  await theirs.commit("Theirs");
  await orders.resolve(new Map([[first, "KEEP_THEIRS"], [second, "KEEP_MINE"]]));
  expect(titles(orders)).toEqual(["Theirs 1", "Mine 2"]);
  expect([orders.conflictCount, orders.hasPending]).toEqual([0, true]);
  await orders.commit("Mine");
  await theirs.update();
  expect(titles(theirs)).toEqual(["Theirs 1", "Mine 2"]);
});

test("SH-09: a new conflict that came up since is asked about, and what was decided stays decided", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  set(orders, issues(orders)[0], "title", "Mine 1");
  set(orders, issues(orders)[1], "title", "Mine 2");
  set(theirs, issues(theirs)[0], "title", "Theirs 1");
  await theirs.commit("Theirs");
  await expect(orders.update()).rejects.toEqual(code("EDOC-702"));
  set(theirs, issues(theirs)[1], "title", "Theirs 2");
  await theirs.commit("Theirs");
  await expect(orders.resolve("KEEP_THEIRS")).rejects.toEqual(code("EDOC-702"));
  expect(orders.conflicts().map((each) => each.element)).toEqual([issues(orders)[1]]);
  await orders.resolve("KEEP_MINE");
  expect(titles(orders)).toEqual(["Theirs 1", "Mine 2"]);
});

test("SH-09: for an element another user deleted, only theirs can be kept", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  (theirs.root.eGet("issues") as { removeAt(index: number): unknown }).removeAt(0);
  await theirs.commit("Theirs");
  const [first] = issues(orders);
  set(orders, first, "title", "Mine");
  await expect(orders.update()).rejects.toEqual(code("EDOC-702"));
  const conflict = orders.conflicts().find((each) => each.element === first);
  expect([conflict?.deleted, conflict?.features]).toEqual([true, []]);
  await expect(orders.resolve(new Map([[first, "KEEP_MINE"]]))).rejects.toThrow("only theirs");
  await orders.resolve(new Map());
  expect(titles(orders)).toEqual(["Order 2"]);
});

test("Close with Discard goes back to the last Save, and saved changes wait for the next Open", async () => {
  const project = newProject();
  const page = await newPage();
  const uri = `${project}/sales/Orders`;
  let orders = await open(page, uri);
  add(orders, orders.root, "issues", issue("Saved"));
  await orders.save();
  set(orders, issues(orders)[0], "title", "Unsaved");
  await expect(orders.close()).rejects.toThrow("unsaved changes");
  await orders.close("discard");
  expect(orders.isOpen).toBe(false);
  orders = await open(page, uri);
  expect(titles(orders)).toEqual(["Order 1", "Order 2", "Saved"]);
  expect([orders.isSaveNeeded, orders.hasPending]).toEqual([false, true]);
  await orders.commit("Saved");
  await orders.close();
  expect(titles(await open(await newPage(), uri))).toEqual(["Order 1", "Order 2", "Saved"]);
});

test("DIR-04: the project's documents are saved and discarded together, after asking (EDOC-407)", async () => {
  const project = newProject();
  const page = await newPage();
  const orders = await open(page, `${project}/sales/Orders`);
  const products = await open(page, `${project}/shared/Products`);
  add(products, products.root, "issues", issue("Product 2"));
  add(orders, issues(orders)[0], "related", issues(products)[1]);
  await expect(orders.save()).rejects.toEqual(code("EDOC-407"));
  expect([orders.isSaveNeeded, products.isSaveNeeded]).toEqual([true, true]);
  const yes = answering(true);
  await orders.save(yes);
  expect(yes.asked).toEqual(["Products has unsaved changes that must be saved too."]);
  expect([orders.isSaveNeeded, products.isSaveNeeded]).toEqual([false, false]);
  await orders.commit("Both");

  set(orders, issues(orders)[0], "title", "Mine");
  set(products, issues(products)[0], "title", "Mine");
  await expect(orders.close("discard", answering(false))).rejects.toEqual(code("EDOC-407"));
  await orders.close("discard", yes);
  expect(yes.asked[1]).toBe("Products has unsaved changes that must be discarded too.");
  expect(titles(products)).toEqual(["Product 1", "Product 2"]);
  const theirs = await open(await newPage(), `${project}/sales/Orders`);
  expect(((issues(theirs)[0].eGet("related") as Iterable<{ eGet(name: string): unknown }>)[Symbol.iterator]().next().value)?.eGet("title"))
    .toBe("Product 2");
});

test("New adds a document and its folders, and asks before it replaces one", async () => {
  const project = newProject();
  const page = await newPage();
  const uri = `${project}/archive/2026/Invoices`;
  const invoices = await page.create(uri, tracker("Invoice 1")) as Awaited<ReturnType<typeof open>>;
  expect([invoices.uri, invoices.hasPending, invoices.isSaveNeeded]).toEqual([uri, true, false]);
  await expect(page.create(`${project}/sales`, tracker())).rejects.toEqual(code("EDOC-102"));
  await expect(page.create(`${project}/sales/Orders/Below`, tracker())).rejects.toEqual(code("EDOC-102"));
  await expect(page.create(`emfstore://${setup.server}/new/Project`, tracker())).rejects.toEqual(code("EDOC-102"));
  await expect(page.create(`${project}/sales/Orders`, tracker("New"))).rejects.toEqual(code("EDOC-103"));
  await expect(page.create(uri, tracker("New"))).rejects.toEqual(code("EDOC-105"));
  await page.create(`${project}/sales/Orders`, tracker("New"), answering(true));
  await invoices.commit("Invoices");
  const other = await newPage();
  expect(titles(await open(other, uri))).toEqual(["Invoice 1"]);
  expect(titles(await open(other, `${project}/sales/Orders`))).toEqual(["New"]);
});

test("New files the document of a project without folders under its name", async () => {
  const project = `emfstore://${setup.server}/${setup.old}`;
  const page = await newPage();
  const second = await page.create(`${project}/sales/Second`, tracker("Two")) as Awaited<ReturnType<typeof open>>;
  expect((await page.documents(project)).sort()).toEqual([`${project}/Old`, `${project}/sales/Second`]);
  expect(titles(await open(page, `${project}/Old`))).toEqual(["One"]);
  await second.commit("Second");
});

test("Save As... shows the copy, and the original keeps its last save", async () => {
  const project = newProject();
  const engines = new EDocumentEngines();
  engines.register(await newPage());
  const orders = await engines.open(`${project}/sales/Orders`) as Awaited<ReturnType<typeof open>>;
  set(orders, issues(orders)[0], "title", "Changed");
  await expect(orders.saveAs(`emfstore://elsewhere/${setup.old}/Copy`)).rejects.toEqual(code("EDOC-102"));
  const copy = `${project}/sales/Copy`;
  await orders.saveAs(copy);
  expect([orders.uri, orders.isSaveNeeded, engines.getOpen(copy)]).toEqual([copy, false, orders]);
  expect(titles(orders)).toEqual(["Changed", "Order 2"]);
  const original = await engines.open(`${project}/sales/Orders`);
  expect(titles(original)).toEqual(["Order 1", "Order 2"]);
  const elsewhere = `${newProject()}/Copy`;
  await orders.saveAs(elsewhere);
  await orders.commit("Copied");
  expect(titles(await open(await newPage(), elsewhere))).toEqual(["Changed", "Order 2"]);
});

test("a document that another user deleted closes with the Update that says so", async () => {
  const project = newProject();
  const [mine, other] = [await newPage(), await newPage()];
  const products = await open(mine, `${project}/shared/Products`);
  const orders = await open(mine, `${project}/sales/Orders`);
  const theirs = await open(other, `${project}/sales/Orders`);
  theirs.root.eContainer()!.eSet("content", null);
  await theirs.commit("Deleted");
  let closed = 0;
  orders.addListener({ closed: () => closed++ });
  await products.update();
  expect([closed, orders.isOpen, products.isOpen]).toEqual([1, false, true]);
  expect(await mine.documents(project)).not.toContain(`${project}/sales/Orders`);
});

test("a document whose root was in a resource of its own moves into the project", async () => {
  const uri = `${newProject()}/New`;
  const root = tracker("One");
  const own = new ResourceSet().createResource("mem:/own");
  own.contents.add(root);
  const page = await newPage();
  const created = await page.create(uri, root) as Awaited<ReturnType<typeof open>>;
  expect([own.contents.size, created.root]).toEqual([0, root]);
  await created.commit("New");
  expect(titles(await open(await newPage(), uri))).toEqual(["One"]);
});

test("an element can move between documents, with Undo and Redo", async () => {
  const project = newProject();
  const page = await newPage();
  const orders = await open(page, `${project}/sales/Orders`);
  const products = await open(page, `${project}/shared/Products`);
  const moved = issues(orders)[0];
  add(products, products.root, "issues", moved); // moves it: it can have one container only
  expect([titles(orders), titles(products)]).toEqual([["Order 2"], ["Product 1", "Order 1"]]);
  products.commandStack.undo();
  expect([titles(orders), titles(products)]).toEqual([["Order 1", "Order 2"], ["Product 1"]]);
  products.commandStack.redo();
  await products.commit("Moved", answering(true));
  const other = await newPage();
  expect(titles(await open(other, `${project}/sales/Orders`))).toEqual(["Order 2"]);
  expect(titles(await open(other, `${project}/shared/Products`))).toEqual(["Product 1", "Order 1"]);
});

test("a read-only document can't be saved or committed", async () => {
  const orders = await open(await newPage(), `${newProject()}/sales/Orders`, { readOnly: true });
  expect(orders.isReadOnly).toBe(true);
  await expect(orders.commit("")).rejects.toEqual(code("EDOC-402"));
});

test("WEB-09: a project is edited without the server, page after page, and synchronized later", async () => {
  const project = newProject();
  const storage = newStorage();
  const offline = new Connection();
  let page = await newPage(storage);
  await (await open(page, `${project}/sales/Orders`)).close();
  const other = await open(await newPage(), `${project}/sales/Orders`);
  set(other, issues(other)[1], "title", "Theirs");
  await other.commit("Theirs");

  offline.isOnline = false;
  page = await newPage(storage, offline);
  let orders = await open(page, `${project}/sales/Orders`);
  set(orders, issues(orders)[0], "title", "Mine");
  await orders.close("save");
  const invoices = await page.create(`${project}/archive/Invoices`, tracker("Invoice 1"));
  await invoices.close();
  page = await newPage(storage, offline);
  orders = await open(page, `${project}/sales/Orders`);
  expect([titles(orders), orders.hasPending]).toEqual([["Mine", "Order 2"], true]);
  add(orders, orders.root, "issues", issue("Order 3"));
  await expect(orders.sync("Offline")).rejects.toEqual(code("EDOC-601"));
  await orders.close();

  page = await newPage(storage);
  orders = await open(page, `${project}/sales/Orders`);
  await until(() => orders.isOutOfDate);
  await expect(orders.commit("Behind")).rejects.toEqual(code("EDOC-703"));
  await orders.sync("Back");
  expect([titles(orders), orders.hasPending, await page.hasPending()]).toEqual([["Mine", "Theirs", "Order 3"], false, false]);
  await other.update();
  expect(titles(other)).toEqual(["Mine", "Theirs", "Order 3"]);
  expect(await (await newPage()).documents(project)).toContain(`${project}/archive/Invoices`);
});

test("WEB-09: conflicts of changes made without the server are found and decided", async () => {
  const project = newProject();
  const storage = newStorage();
  let orders = await open(await newPage(storage), `${project}/sales/Orders`);
  const other = await open(await newPage(), `${project}/sales/Orders`);
  set(orders, issues(orders)[0], "title", "Mine");
  await orders.close("save");
  set(other, issues(other)[0], "title", "Theirs");
  await other.commit("Theirs");
  for (let i = 0; i < 2; i++) { // they aren't kept, so each page finds them again
    orders = await open(await newPage(storage), `${project}/sales/Orders`);
    expect(orders.conflictCount).toBe(0);
    await expect(orders.sync("Mine")).rejects.toEqual(code("EDOC-702"));
    expect(orders.conflictCount).toBe(1);
    if (i === 0) {
      await orders.close();
    }
  }
  await orders.resolve("KEEP_MINE");
  await orders.commit("Mine");
  await other.update();
  expect(titles(other)).toEqual(["Mine", "Order 2"]);
});

test("WEB-09: a Commit whose answer got lost is stored once, also with more changes since", async () => {
  const project = newProject();
  const storage = newStorage();
  const connection = new Connection();
  let orders = await open(await newPage(storage, connection), `${project}/sales/Orders`);
  add(orders, orders.root, "issues", issue("Order 3"));
  connection.losesAnswer = true;
  await expect(orders.commit("Order 3")).rejects.toEqual(code("EDOC-601"));
  await orders.close();
  orders = await open(await newPage(storage), `${project}/sales/Orders`);
  expect(orders.hasPending).toBe(true);
  await orders.commit("Order 3");
  expect([titles(orders), orders.hasPending]).toEqual([["Order 1", "Order 2", "Order 3"], false]);
  await orders.close();

  const again = new Connection();
  orders = await open(await newPage(storage, again), `${project}/sales/Orders`);
  add(orders, orders.root, "issues", issue("Order 4"));
  again.losesAnswer = true;
  await expect(orders.commit("Order 4")).rejects.toEqual(code("EDOC-601"));
  set(orders, issues(orders)[0], "title", "Changed");
  await orders.sync("And more");
  expect(orders.hasPending).toBe(false);
  const other = await open(await newPage(), `${project}/sales/Orders`);
  expect(titles(other)).toEqual(["Changed", "Order 2", "Order 3", "Order 4"]);
});

test("WEB-09: one tab at a time has a project's copy, and another shows it read-only (EDOC-112)", async () => {
  const uri = `${newProject()}/sales/Orders`;
  const storage = newStorage();
  const [one, two] = [await newPage(storage), await newPage(storage)];
  const orders = await open(one, uri);
  set(orders, issues(orders)[0], "title", "Mine");
  await orders.save();
  await expect(two.open(uri)).rejects.toEqual(code("EDOC-112"));
  const shown = await open(two, uri, answering(true));
  expect([shown.isReadOnly, titles(shown)]).toEqual([true, ["Order 1", "Order 2"]]);
  await shown.close();
  await orders.close();
  expect(titles(await open(two, uri))).toEqual(["Mine", "Order 2"]);
});

test("WEB-09: Checkout replaces a local copy, and copies are listed and removed", async () => {
  const project = newProject();
  const uri = `${project}/sales/Orders`;
  const server = project.split("/")[2];
  const storage = newStorage();
  const page = await newPage(storage);
  let orders = await open(page, uri);
  set(orders, issues(orders)[0], "title", "Mine");
  await orders.close("save");
  const other = await open(await newPage(), uri);
  set(other, issues(other)[0], "title", "Theirs");
  await other.commit("Theirs");

  await expect(page.checkout(uri)).rejects.toEqual(code("EDOC-103"));
  const [copy] = await page.localCopies(server);
  expect([copy.uri, copy.name !== "", copy.hasPending]).toEqual([project, true, true]);
  orders = (await page.checkout(uri, answering(true))) as EmfStoreDocument;
  expect([titles(orders), orders.hasPending]).toEqual([["Theirs", "Order 2"], false]);
  const tab = await newPage(storage);
  await expect(tab.removeLocalCopy(project)).rejects.toEqual(code("EDOC-112"));
  await orders.close();

  await tab.removeLocalCopy(project);
  expect(await page.localCopies(server)).toEqual([]);
  expect(titles(await open(page, uri))).toEqual(["Theirs", "Order 2"]);
});

test("a page can have many projects in use", async () => {
  const page = await newPage();
  const documents = [];
  for (let i = 0; i < 8; i++) {
    documents.push(await open(page, `${newProject()}/sales/Orders`));
  }
  add(documents[7], documents[7].root, "issues", issue("Order 3"));
  await documents[7].commit("Order 3");
  expect(documents[7].hasPending).toBe(false);
});

test.runIf("document" in globalThis)("a page of a site that the server doesn't allow gets nothing", async () => {
  const frame = document.createElement("iframe");
  frame.setAttribute("sandbox", "allow-scripts"); // so its origin isn't this page's
  const url = JSON.stringify(`${setup.url}/web/v1/login`);
  const body = JSON.stringify(JSON.stringify({ user: setup.user, password: setup.password }));
  frame.srcdoc = `<script>fetch(${url}, { method: "POST", headers: { "Content-Type": "application/json" }, body: ${body} })
    .then(() => "answered", () => "refused").then((result) => parent.postMessage({ result }, "*"))</script>`;
  const result = new Promise((resolve) => {
    addEventListener("message", ({ source, data }) => source === frame.contentWindow && resolve(data.result));
  });
  document.body.append(frame);
  expect(await result).toBe("refused");
  frame.remove();
});
