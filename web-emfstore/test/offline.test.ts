// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Local copies (05-browser.md, Working offline) against a stand-in for the server, which can lose connections and
// answers. server-test/ has the same against a real one.
import { create, type EClass, type EList, type EObject, type EPackage, globalRegistry, ResourceSet } from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import { loadXmi } from "@emf-sapwood/xmi";
import { type EDocument, type EDocumentDiagnostic, EDocumentEngines, XmiDocumentEngine } from "@humanfactor/bindery-web";
import { EmfStoreClient, Project } from "emfstore-web-client";
import { afterEach, beforeEach, expect, test, vi } from "vitest";
import { type EmfStoreDocument, EmfStoreDocumentEngine, type EmfStoreDocumentEngineOptions } from "../src/index.ts";
import { MemoryStorage } from "./memory-storage.ts";

const NS = "http://example.com/shelf/1.0.0";
const NEWER = "http://example.com/shelf/2.0.0";
const PROJECT = "emfstore://models.example.com/p";
const LIBRARY = `${PROJECT}/Library`;

const resource = new ResourceSet().createResource("file:/shelf.ecore");
loadXmi(resource, `<?xml version="1.0" encoding="UTF-8"?>
<ecore:EPackage xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xmlns:ecore="http://www.eclipse.org/emf/2002/Ecore" name="shelf" nsURI="${NS}" nsPrefix="shelf">
  <eClassifiers xsi:type="ecore:EClass" name="Shelf">
    <eStructuralFeatures xsi:type="ecore:EReference" name="books" upperBound="-1" eType="#//Book" containment="true"/>
  </eClassifiers>
  <eClassifiers xsi:type="ecore:EClass" name="Book">
    <eStructuralFeatures xsi:type="ecore:EAttribute" name="title" eType="ecore:EDataType http://www.eclipse.org/emf/2002/Ecore#//EString"/>
  </eClassifiers>
</ecore:EPackage>`);
const model = resource.contents.get(0) as EPackage;
const newerResource = new ResourceSet().createResource("file:/newer.ecore");
loadXmi(newerResource, `<?xml version="1.0" encoding="UTF-8"?>
<ecore:EPackage xmi:version="2.0" xmlns:xmi="http://www.omg.org/XMI" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xmlns:ecore="http://www.eclipse.org/emf/2002/Ecore" name="shelf" nsURI="${NEWER}" nsPrefix="shelf">
  <eClassifiers xsi:type="ecore:EClass" name="Shelf">
    <eStructuralFeatures xsi:type="ecore:EReference" name="books" upperBound="-1" eType="#//Book" containment="true"/>
  </eClassifiers>
  <eClassifiers xsi:type="ecore:EClass" name="Book">
    <eStructuralFeatures xsi:type="ecore:EAttribute" name="title" eType="ecore:EDataType http://www.eclipse.org/emf/2002/Ecore#//EString"/>
  </eClassifiers>
</ecore:EPackage>`);
const feature = (name: string, of: string) => (model.getEClassifier(of) as EClass).getEStructuralFeature(name)!;

interface Element {
  id: string;
  class: string;
  root?: boolean;
  values: Record<string, unknown>;
  unset?: string[];
  isNew?: boolean;
}

/** Keeps one project, and takes commits without merging. */
class Server {
  isOnline = true;
  /** Whether the next answer to a commit gets lost after the server stored it. */
  losesAnswer = false;
  version = 1;
  sessions = new Map<string, string>();
  commits = new Map<string, number>();
  asked: string[] = [];
  elements = new Map<string, Element>();
  /** How a copy from another history or with another model is refused: 410 or 422. */
  refuses = 0;
  namespace = NS;
  /** Runs before a commit is answered. */
  before = () => {};

  /** An administrator upgrades the project's model. The server notices old copies by their checksum or their model. */
  upgrade(refuses: 410 | 422): void {
    this.refuses = refuses;
    this.namespace = NEWER;
    this.elements.forEach((each, id) => this.elements.set(id, { ...each, class: each.class.replace(NS, NEWER) }));
  }

  constructor() {
    this.put({ id: "s", class: `${NS}#//Shelf`, root: true, values: { books: ["a", "b"] } });
    this.put({ id: "a", class: `${NS}#//Book`, values: { title: "A" } });
    this.put({ id: "b", class: `${NS}#//Book`, values: { title: "B" } });
  }

  put(element: Element): void {
    this.elements.set(element.id, element);
  }

  get titles(): unknown[] {
    return (this.elements.get("s")!.values.books as string[]).map((each) => this.elements.get(each)!.values.title);
  }

  state() {
    return { version: this.version, checksum: `${this.version}`, packages: [this.namespace], elements: [...this.elements.values()], deleted: [] };
  }

  readonly fetch = (async (input: RequestInfo | URL, init: RequestInit = {}) => {
    if (!this.isOnline) {
      throw new TypeError("no connection");
    }
    const path = String(input).replace("https://server/web/v1/", "").replace("projects/p/", "").replace(/\?.*/, "");
    this.asked.push(path);
    const body = init.body === undefined ? null : JSON.parse(String(init.body));
    if (path === "login") {
      const session = `session ${this.sessions.size + 1}`;
      this.sessions.set(session, body.user);
      return Response.json({ session, user: body.user });
    }
    if (!this.sessions.has(new Headers(init.headers).get("Authorization")?.replace("Bearer ", "") ?? "")) {
      return Response.json({ error: "Log in" }, { status: 401 });
    }
    switch (path) {
      case "projects":
        return Response.json([{ id: "p", name: "Library", description: null, version: this.version }]);
      case "version":
        return Response.json({ version: this.version, checksum: `${this.version}` });
      case "metamodel":
        return Response.json([{ nsURI: this.namespace, ecore: "" }]);
      case "changes":
        if (this.refuses === 410) {
          return Response.json({ error: "Other" }, { status: 410 });
        }
        // as the newest model
      case "model":
        return Response.json(this.state());
      case "merges":
        return Response.json({ error: "Other" }, { status: this.refuses });
      case "events":
        return new Response(new ReadableStream({
          start: (stream) => init.signal?.addEventListener("abort", () => stream.error(new Error("aborted"))),
        }), { headers: { "Content-Type": "text/event-stream" } });
      case "commits":
        this.before();
        if (this.refuses !== 0) {
          return Response.json({ error: "Other" }, { status: this.refuses });
        }
        return this.#commit(body);
      default:
        throw new Error(`Not expected: ${path}`);
    }
  }) as typeof fetch;

  #commit(body: { id: string; version: number; elements: Element[]; deleted: string[] }): Response {
    if (!this.commits.has(body.id)) {
      if (body.version !== this.version) {
        return Response.json({ error: "There is a newer version" }, { status: 409 });
      }
      for (const { unset = [], isNew, ...each } of body.elements) {
        const values = { ...(isNew ? {} : this.elements.get(each.id)?.values), ...each.values };
        unset.forEach((name) => delete values[name]);
        this.put({ ...each, values });
      }
      body.deleted.forEach((each) => this.elements.delete(each));
      this.commits.set(body.id, ++this.version);
    }
    if (this.losesAnswer) {
      this.losesAnswer = false;
      throw new TypeError("the connection was lost");
    }
    return Response.json({ state: this.state(), overwritten: [] });
  }
}

let server: Server;
let storage: MemoryStorage;

beforeEach(() => {
  globalRegistry.register(model);
  server = new Server();
  storage = new MemoryStorage();
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

interface Page {
  readonly client: EmfStoreClient;
  readonly engine: EmfStoreDocumentEngine;
  open(options?: object): Promise<EmfStoreDocument>;
}

/** A page that was just loaded. Offline it names the user, as an app does. */
async function load(user = "alice", options: Partial<EmfStoreDocumentEngineOptions> = {}): Promise<Page> {
  const client = new EmfStoreClient({ url: "https://server", storage, fetch: server.fetch });
  await (server.isOnline ? client.logIn(user, "") : client.workAs(user));
  const engine = new EmfStoreDocumentEngine({ client: () => client, ...options });
  return { client, engine, open: async (given = {}) => (await engine.open(LIBRARY, given)) as EmfStoreDocument };
}

/** The page ends as in a crash, and another one is loaded without a connection. */
function reload(): Promise<Page> {
  storage = storage.afterCrash();
  server.isOnline = false;
  return load();
}

const books = (document: EDocument) => (document.root.eGet("books") as EList<EObject>).toArray();
const titles = (document: EDocument) => books(document).map((each) => each.eGet("title"));
const setTitle = (document: EDocument, at: number, title: string) =>
  document.editingDomain.execute(new SetCommand(document.editingDomain, books(document)[at], feature("title", "Book"), title));
const book = (title: string) => {
  const made = create(model.getEClassifier("Book") as EClass);
  made.eSet("title", title);
  return made;
};
const addBook = (document: EDocument, title: string) =>
  document.editingDomain.execute(new AddCommand(document.editingDomain, document.root, feature("books", "Shelf"), [book(title)]));
const shelf = (...given: string[]) => {
  const made = create(model.getEClassifier("Shelf") as EClass);
  (made.eGet("books") as EList<EObject>).addAll(given.map(book));
  return made;
};
const answer = (yes: boolean) => {
  const asked: string[] = [];
  return { asked, confirm: async ({ error }: EDocumentDiagnostic) => (asked.push(error.code), yes) };
};
const code = (expected: string) => expect.objectContaining({ code: expected });

test("WEB-09: saved changes outlive the page, and are edited, undone and saved without the server", async () => {
  let page = await load();
  let library = await page.open();
  setTitle(library, 0, "Mine");
  addBook(library, "New");
  await library.save();
  setTitle(library, 1, "Not saved");

  page = await reload();
  library = await page.open();
  expect(titles(library)).toEqual(["Mine", "B", "New"]);
  expect([library.isSaveNeeded, library.hasPending, await page.engine.hasPending()]).toEqual([false, true, true]);
  expect(books(library).map((each) => library.objectState(each))).toEqual(["CHANGED", "CLEAN", "NEW"]);
  expect(await page.engine.documents(PROJECT)).toEqual([LIBRARY]);
  setTitle(library, 1, "Also mine");
  library.commandStack.undo();
  setTitle(library, 1, "Mine too");
  await library.close("save");
  expect(await page.engine.hasPending(), "a closed project's changes count").toBe(true);

  page = await reload();
  library = await page.open();
  await expect(library.commit("Offline")).rejects.toEqual(code("EDOC-601"));
  await expect(library.update()).rejects.toEqual(code("EDOC-601"));
  expect([titles(library), library.hasPending]).toEqual([["Mine", "Mine too", "New"], true]);

  server.isOnline = true;
  await expect(library.commit("No login")).rejects.toEqual(code("EDOC-501"));
  await page.client.logIn("alice", "");
  await library.commit("Back");
  expect([server.titles, server.version]).toEqual([["Mine", "Mine too", "New"], 2]);
  expect([library.hasPending, await page.engine.hasPending()]).toEqual([false, false]);
  await library.close();
  expect(titles(await (await reload()).open())).toEqual(["Mine", "Mine too", "New"]);
});

test("WEB-09: Open shows the local copy, doesn't wait for the server, and says that there is more", async () => {
  await (await (await load()).open()).close();
  server.put({ ...server.elements.get("a")!, values: { title: "Theirs" } });
  server.version++;
  const page = await load();
  server.asked = [];
  const library = await page.open();
  // only the out-of-date notices ask, on the side
  expect(server.asked.filter((each) => !["events", "metamodel", "version"].includes(each))).toEqual([]);
  expect(titles(library)).toEqual(["A", "B"]);
  await vi.waitFor(() => expect(library.isOutOfDate).toBe(true));
  await library.update();
  expect([titles(library), library.isOutOfDate]).toEqual([["Theirs", "B"], false]);
});

test("WEB-09: Open brings a copy up to date that doesn't have the document, unless changes wait", async () => {
  const other = await load("bob");
  const mine = await load();
  await (await mine.open()).close();
  const added = (await other.engine.create(`${PROJECT}/new/Shelf`, shelf("C"))) as EmfStoreDocument;
  await added.commit("Added");
  const uri = `${PROJECT}/new/Shelf`;

  server.isOnline = false;
  await expect(mine.engine.open(uri)).rejects.toEqual(code("EDOC-601"));
  server.isOnline = true;
  const found = await mine.engine.open(uri);
  expect(titles(found)).toEqual(["C"]);
  await expect(mine.engine.open(`${PROJECT}/new/None`)).rejects.toEqual(code("EDOC-101"));
  setTitle(found, 0, "D");
  await found.close("save");
  server.asked = [];
  await expect(mine.engine.open(`${PROJECT}/new/None`)).rejects.toEqual(code("EDOC-101"));
  expect(server.asked).toEqual([]);
});

test("WEB-09: a Save that can't be stored fails with EDOC-401, and nothing is lost", async () => {
  const page = await load();
  const library = await page.open();
  setTitle(library, 0, "First");
  await library.save();
  let events: string[] = [];
  library.addListener({ saved: () => events.push("saved"), dirtyChanged: () => events.push("dirty") });
  setTitle(library, 0, "Second");
  events = [];
  storage.isFull = true;
  await expect(library.save()).rejects.toMatchObject({
    code: "EDOC-401",
    message: "Library could not be saved: The disk is full.",
  });
  expect([library.isSaveNeeded, titles(library)[0], events]).toEqual([true, "Second", []]);
  await expect(library.close("save")).rejects.toEqual(code("EDOC-401"));
  expect(library.isOpen).toBe(true);
  storage.isFull = false;
  await library.save();
  expect([library.isSaveNeeded, events]).toEqual([false, ["saved", "dirty"]]);
  setTitle(library, 0, "Third");
  storage.isFull = true;
  await expect(library.save()).rejects.toEqual(code("EDOC-401"));
  await library.close("discard");
  expect(titles(await (await reload()).open())[0]).toBe("Second");
});

test("WEB-09: New and Save As... that can't be stored leave everything as it was", async () => {
  const page = await load();
  const library = await page.open();
  setTitle(library, 0, "Not saved");
  storage.isFull = true;
  const root = shelf("C");
  await expect(page.engine.create(`${PROJECT}/new/Shelf`, root, answer(true))).rejects.toEqual(code("EDOC-401"));
  expect((root.eGet("books") as EList<EObject>).size, "the app can try again with the same element").toBe(1);
  await expect(library.saveAs(`${PROJECT}/new/Copy`)).rejects.toEqual(code("EDOC-401"));
  expect([library.uri, titles(library), library.isSaveNeeded]).toEqual([LIBRARY, ["Not saved", "B"], true]);
  expect(await page.engine.documents(PROJECT)).toEqual([LIBRARY]);
  storage.isFull = false;
  await library.saveAs(`${PROJECT}/new/Copy`);
  expect([library.uri, titles(library), library.isSaveNeeded]).toEqual([`${PROJECT}/new/Copy`, ["Not saved", "B"], false]);
  const made = await page.engine.create(`${PROJECT}/new/Shelf`, root);
  expect(titles(made)).toEqual(["C"]);
  const again = await reload();
  expect((await again.engine.documents(PROJECT)).sort()).toEqual([LIBRARY, `${PROJECT}/new/Copy`, `${PROJECT}/new/Shelf`]);
  expect(titles(await again.open()), "the original keeps its last save").toEqual(["A", "B"]);
});

test("WEB-09: an edit made while a Save is stored stays unsaved, and a Commit takes it along", async () => {
  const page = await load();
  const library = await page.open();
  const editOnce = (title: string) => {
    storage.before = async () => {
      storage.before = () => Promise.resolve();
      expect(library.isSaveNeeded, "not saved before it is stored").toBe(true);
      setTitle(library, 1, title);
    };
  };
  setTitle(library, 0, "Saved");
  editOnce("Later");
  await library.save();
  expect(library.isSaveNeeded).toBe(true);
  library.commandStack.undo();
  expect([library.isSaveNeeded, titles(library)]).toEqual([false, ["Saved", "B"]]);
  setTitle(library, 0, "Committed");
  editOnce("With it");
  await library.commit("Both");
  expect([library.isSaveNeeded, library.hasPending, server.titles]).toEqual([false, false, ["Committed", "With it"]]);
});

test("WEB-09: Discard also takes back an edit that a failed Commit took along", async () => {
  let library = await (await load()).open();
  setTitle(library, 0, "Saved");
  storage.before = async () => {
    storage.before = () => Promise.resolve();
    setTitle(library, 1, "Later");
  };
  server.isOnline = false;
  await expect(library.commit("Both")).rejects.toEqual(code("EDOC-601"));
  expect([library.isSaveNeeded, titles(library)]).toEqual([true, ["Saved", "Later"]]);
  await library.close("discard");
  library = await (await reload()).open();
  expect([titles(library), library.hasPending]).toEqual([["Saved", "B"], true]);
});

test("WEB-09: a Commit whose answer got lost isn't stored twice, also by the next page", async () => {
  let library = await (await load()).open();
  addBook(library, "Once");
  server.losesAnswer = true;
  await expect(library.commit("Once")).rejects.toEqual(code("EDOC-601"));
  expect([server.version, library.hasPending]).toEqual([2, true]);

  const page = await reload();
  server.isOnline = true;
  await page.client.logIn("alice", "");
  library = await page.open();
  expect([titles(library), library.hasPending]).toEqual([["A", "B", "Once"], true]);
  await library.commit("Again");
  expect([server.titles, server.version, library.hasPending]).toEqual([["A", "B", "Once"], 2, false]);
});

test("WEB-09: a copy that the device can't keep after a Commit is reported, and the Commit succeeds", async () => {
  const errors: string[] = [];
  const page = await load("alice", { onStorageError: ({ message }) => errors.push(message) });
  const library = await page.open();
  setTitle(library, 0, "Mine");
  await library.save();
  storage.before = async () => {
    storage.isFull = server.version > 1;
  };
  await library.commit("Mine");
  expect([server.titles, library.hasPending]).toEqual([["Mine", "B"], false]);
  expect(errors).toContain("The disk is full");
  storage.isFull = false;
  storage.before = () => Promise.resolve();
  await library.close();
  const again = await page.open();
  expect(titles(again)).toEqual(["Mine", "B"]);
  // the device doesn't know that the Commit succeeded, but the server does
  await again.commit("Again");
  expect([server.version, await page.engine.hasPending()]).toEqual([2, false]);
});

test("WEB-09: each user has a copy, and nobody sends another user's changes", async () => {
  const page = await load();
  const library = await page.open();
  setTitle(library, 0, "Alice's");
  await library.save();
  await page.client.logIn("bob", "");
  await expect(library.commit("As bob")).rejects.toEqual(code("EDOC-501"));
  await expect(library.update()).rejects.toEqual(code("EDOC-501"));
  const bobs = await page.open();
  expect([titles(bobs), await page.engine.hasPending()]).toEqual([["A", "B"], true]);
  await bobs.close();
  await library.close();
  expect(await page.engine.hasPending(), "bob has none").toBe(false);
  expect(server.version).toBe(1);
  await page.client.logIn("alice", "");
  expect(titles(await page.open())).toEqual(["Alice's", "B"]);
});

test("WEB-09: without a user's name, a local copy can't be chosen (EDOC-501)", async () => {
  const client = new EmfStoreClient({ url: "https://server", storage, fetch: server.fetch });
  const engine = new EmfStoreDocumentEngine({ client: () => client });
  await expect(engine.open(LIBRARY)).rejects.toEqual(code("EDOC-501"));
  expect(await engine.hasPending()).toBe(false);
});

test("WEB-09: a project that another tab has opens read-only from the server, after asking (EDOC-112)", async () => {
  const [one, two] = [await load(), await load()];
  const library = await one.open();
  setTitle(library, 0, "Waits");
  await library.save();

  await expect(two.open()).rejects.toMatchObject({
    code: "EDOC-112",
    message: "Library belongs to a project that is open in another window.",
  });
  const [no, yes] = [answer(false), answer(true)];
  await expect(two.open(no)).rejects.toEqual(code("EDOC-112"));
  await expect(two.engine.create(`${PROJECT}/new/Shelf`, shelf(), yes)).rejects.toEqual(code("EDOC-112"));
  expect([no.asked, yes.asked]).toEqual([["EDOC-112"], []]);
  expect(await two.engine.documents(PROJECT)).toEqual([LIBRARY]);
  const shown = await two.open(yes);
  expect([yes.asked, shown.isReadOnly, titles(shown)]).toEqual([["EDOC-112"], true, ["A", "B"]]);
  await expect(shown.commit("")).rejects.toEqual(code("EDOC-402"));
  await expect(shown.saveAs(`${PROJECT}/new/Copy`)).rejects.toEqual(code("EDOC-112"));
  expect(await two.open(no), "an open document is returned as it is").toBe(shown);

  await library.close();
  await shown.close();
  const now = await two.open(no);
  expect([now.isReadOnly, titles(now)]).toEqual([false, ["Waits", "B"]]);
  server.isOnline = false;
  await expect(one.open(yes)).rejects.toEqual(code("EDOC-601"));
});

test("WEB-09: Close lets go of the copy, and an Open at the same time waits for that", async () => {
  const page = await load();
  const close = Project.prototype.close;
  let opening: Promise<EmfStoreDocument> | undefined;
  vi.spyOn(Project.prototype, "close").mockImplementation(async function (this: Project) {
    opening ??= page.open(); // the copy is already on its way out
    await new Promise((resolve) => setTimeout(resolve, 5));
    await close.call(this);
  });
  for (let i = 0; i < 3; i++) {
    const library = await page.open();
    setTitle(library, 0, `Title ${i}`);
    opening = undefined;
    await library.close("save");
    const again = await opening!;
    expect([again.isReadOnly, titles(again)[0]]).toEqual([false, `Title ${i}`]);
    await again.close();
  }
  await (await (await load()).open()).close();
});

test("WEB-09: changes made with a model the app no longer has stay on the device (EDOC-201)", async () => {
  const library = await (await load()).open();
  setTitle(library, 0, "Mine");
  await library.close("save");
  storage.replace(NS, "http://example.com/shelf/old"); // as if this app had been built for a newer model
  const page = await load();
  await expect(page.open()).rejects.toMatchObject({ code: "EDOC-201", message: expect.stringContaining("shelf/old") });
  expect((await page.client.storedProjects())[0].hasEdits).toBe(true);
});

test("WEB-09: out-of-date notices go on after the session ended and the user signed in again", async () => {
  await (await (await load()).open()).close();
  const page = await load();
  server.sessions.clear();
  server.asked = [];
  const following = () => server.asked.filter((each) => each === "events").length;
  const library = await page.open();
  await vi.waitFor(() => expect(following()).toBe(1));
  await expect(library.update()).rejects.toEqual(code("EDOC-501"));
  await page.client.logIn("alice", "");
  await library.update();
  await vi.waitFor(() => expect(following()).toBe(2));
  await library.close();
});

test("WEB-09: notices also go on by themselves, without another action", async () => {
  await (await (await load()).open()).close();
  const page = await load();
  server.sessions.clear();
  vi.useFakeTimers();
  const library = await page.open();
  await vi.advanceTimersByTimeAsync(1_000);
  await page.client.logIn("alice", "");
  server.version++;
  expect(library.isOutOfDate).toBe(false);
  await vi.advanceTimersByTimeAsync(30_000);
  expect(library.isOutOfDate).toBe(true);
  await library.close();
  await vi.advanceTimersByTimeAsync(0);
  expect(vi.getTimerCount(), "nothing goes on after Close").toBe(0);
});

test("WEB-08: without a storage, changes wait in memory for the next Open", async () => {
  const client = new EmfStoreClient({ url: "https://server", fetch: server.fetch });
  await client.logIn("alice", "");
  const engine = new EmfStoreDocumentEngine({ client: () => client });
  const engines = new EDocumentEngines();
  engines.register(engine);
  let library = (await engines.open(LIBRARY)) as EmfStoreDocument;
  setTitle(library, 0, "Mine");
  await library.close("save");
  expect(await engine.hasPending()).toBe(true);
  library = (await engines.open(LIBRARY)) as EmfStoreDocument;
  expect([titles(library), library.hasPending]).toEqual([["Mine", "B"], true]);
  await library.commit("Mine");
  await library.close();
  expect(await engine.hasPending()).toBe(false);
});

test("WEB-09: Checkout replaces the local copy after asking, once the server has answered", async () => {
  const page = await load();
  let library = await page.open();
  setTitle(library, 0, "Mine");
  await expect(page.engine.checkout(LIBRARY)).rejects.toEqual(code("EDOC-105"));
  await library.close("save");
  server.elements.get("b")!.values.title = "Theirs";
  server.version = 2;

  await expect(page.engine.checkout(LIBRARY)).rejects.toEqual(code("EDOC-103"));
  await expect(page.engine.checkout(LIBRARY, answer(false))).rejects.toEqual(code("EDOC-103"));
  server.isOnline = false;
  await expect(page.engine.checkout(LIBRARY, answer(true))).rejects.toEqual(code("EDOC-601"));
  server.isOnline = true;
  await expect(page.engine.checkout(`${PROJECT}/Missing`, answer(true))).rejects.toEqual(code("EDOC-101"));
  library = await page.open();
  expect(titles(library), "nothing is lost until then").toEqual(["Mine", "B"]);
  await library.close();

  const given = answer(true);
  library = (await page.engine.checkout(LIBRARY, given)) as EmfStoreDocument;
  expect([given.asked, titles(library), library.hasPending]).toEqual([["EDOC-103"], ["A", "Theirs"], false]);
  await library.close();
  expect(titles(await (await reload()).open())).toEqual(["A", "Theirs"]);
});

test("WEB-09: Checkout without a local copy is an Open that needs the server", async () => {
  const page = await load();
  server.isOnline = false;
  await expect(page.engine.checkout(LIBRARY)).rejects.toEqual(code("EDOC-601"));
  server.isOnline = true;
  const library = (await page.engine.checkout(LIBRARY)) as EmfStoreDocument;
  expect(titles(library)).toEqual(["A", "B"]);
});

test("WEB-09: Checkout gets out of a local copy that can't be opened any more", async () => {
  const old = await (await load()).open();
  setTitle(old, 0, "Mine");
  await old.close("save");
  storage.replace(NS, "http://example.com/shelf/old");
  const page = await load();
  await expect(page.open()).rejects.toEqual(code("EDOC-201"));
  expect(titles(await page.engine.checkout(LIBRARY, answer(true)))).toEqual(["A", "B"]);
});

test("WEB-09: local copies are listed and removed without the server, after asking if changes are lost", async () => {
  let page = await load();
  expect(await page.engine.localCopies("models.example.com")).toEqual([]);
  const library = await page.open();
  const before = Date.now();
  setTitle(library, 0, "Mine");
  await library.save();
  await expect(page.engine.removeLocalCopy(PROJECT, answer(true))).rejects.toEqual(code("EDOC-105"));
  await library.close();

  page = await reload();
  const [copy, ...others] = await page.engine.localCopies("models.example.com");
  expect([copy, others]).toEqual([{ uri: PROJECT, name: "Library", hasPending: true, savedAt: expect.any(Date) }, []]);
  expect(copy.savedAt.getTime()).toBeGreaterThanOrEqual(before);
  await expect(page.engine.removeLocalCopy(LIBRARY)).rejects.toEqual(code("EDOC-103"));
  await expect(page.engine.removeLocalCopy(copy.uri, answer(false))).rejects.toEqual(code("EDOC-103"));
  expect(await page.engine.hasPending()).toBe(true);
  await page.engine.removeLocalCopy(copy.uri, answer(true));
  expect([await page.engine.localCopies("models.example.com"), await page.engine.hasPending()]).toEqual([[], false]);
  await page.engine.removeLocalCopy(copy.uri); // there is none any more
  await expect(page.open()).rejects.toEqual(code("EDOC-601"));

  server.isOnline = true;
  page = await load();
  await (await page.open()).close();
  const given = answer(true);
  await page.engine.removeLocalCopy(PROJECT, given);
  expect(given.asked, "nothing would be lost").toEqual([]);
});

test("WEB-09: a copy that another tab has isn't replaced or removed", async () => {
  const [one, two] = [await load(), await load()];
  const library = await one.open();
  setTitle(library, 0, "Mine");
  await library.save();
  await expect(two.engine.checkout(LIBRARY, answer(true))).rejects.toEqual(code("EDOC-112"));
  await expect(two.engine.removeLocalCopy(PROJECT, answer(true))).rejects.toEqual(code("EDOC-112"));
  const shown = await two.open(answer(true));
  await library.close();
  await expect(two.engine.checkout(LIBRARY, answer(true))).rejects.toEqual(code("EDOC-105"));
  await shown.close();
  expect(titles(await two.open())).toEqual(["Mine", "B"]);
});

test("WEB-09: changes that another tab saved while the user was asked are asked about again", async () => {
  const [one, two] = [await load(), await load()];
  await (await one.open()).close();
  const asked: string[] = [];
  const confirm = async ({ error }: EDocumentDiagnostic) => {
    asked.push(error.code);
    if (asked.length === 1) {
      await new Promise((resolve) => setTimeout(resolve, 5));
      const library = await one.open();
      setTitle(library, 0, "Mine");
      await library.close("save");
      return true;
    }
    return false;
  };
  await expect(two.engine.checkout(LIBRARY, { confirm })).rejects.toEqual(code("EDOC-103"));
  expect(asked.length).toBe(2);
  expect(titles(await two.open())).toEqual(["Mine", "B"]);
});

test("WEB-09: Open waits for a Checkout, and Checkout for an Open", async () => {
  const page = await load();
  const library = await page.open();
  setTitle(library, 0, "Mine");
  await library.close("save");
  const [replaced, opened] = await Promise.all([page.engine.checkout(LIBRARY, answer(true)), page.open()]);
  expect([opened === replaced, titles(opened)]).toEqual([true, ["A", "B"]]);
  await opened.close();
  const opening = page.open();
  await expect(Promise.all([page.engine.checkout(LIBRARY, answer(true)), opening])).rejects.toEqual(code("EDOC-105"));
  await (await opening).close();
});

test("WEB-09: a user's name is needed to tell whose copies are meant", async () => {
  const client = new EmfStoreClient({ url: "https://server", storage, fetch: server.fetch });
  const engine = new EmfStoreDocumentEngine({ client: () => client });
  await expect(engine.localCopies("models.example.com")).rejects.toEqual(code("EDOC-501"));
  await expect(engine.removeLocalCopy(PROJECT)).rejects.toEqual(code("EDOC-501"));
});

test("without a storage, Checkout and removing drop the changes in memory", async () => {
  const client = new EmfStoreClient({ url: "https://server", fetch: server.fetch });
  await client.logIn("alice", "");
  const engine = new EmfStoreDocumentEngine({ client: () => client });
  for (const drop of [() => engine.checkout(LIBRARY, answer(true)).then((each) => each.close()), () => engine.removeLocalCopy(PROJECT, answer(true))]) {
    const library = (await engine.open(LIBRARY)) as EmfStoreDocument;
    setTitle(library, 0, "Mine");
    await library.close("save");
    expect([await engine.hasPending(), await engine.localCopies("models.example.com")]).toEqual([true, []]);
    await expect(engine.checkout(LIBRARY)).rejects.toEqual(code("EDOC-103"));
    await expect(engine.removeLocalCopy(PROJECT)).rejects.toEqual(code("EDOC-103"));
    await drop();
    expect(await engine.hasPending()).toBe(false);
  }
  expect(server.titles).toEqual(["A", "B"]);
});

test("WEB-09: a copy on its way out is waited for, and Checkout leaves nothing open", async () => {
  const page = await load();
  const close = Project.prototype.close;
  let removing: Promise<void> | undefined;
  const closed = vi.spyOn(Project.prototype, "close").mockImplementation(async function (this: Project) {
    removing ??= page.engine.removeLocalCopy(PROJECT);
    await new Promise((resolve) => setTimeout(resolve, 5));
    await close.call(this);
  });
  await (await page.open()).close();
  await removing;
  expect(await page.engine.localCopies("models.example.com")).toEqual([]);

  await (await page.open()).close();
  closed.mockClear();
  await (await page.engine.checkout(LIBRARY, answer(true))).close();
  expect(closed, "what it looked at first, and the document's copy").toHaveBeenCalledTimes(2);
});

test.each([410, 422] as const)("EDOC-206: changes from before a model upgrade are kept, read-only (%i)", async (refuses) => {
  globalRegistry.register(newerResource.contents.get(0) as EPackage);
  let page = await load();
  let library = await page.open();
  setTitle(library, 0, "Mine");
  await library.save();
  server.upgrade(refuses);
  expect([library.isUpgradeNeeded, library.isReadOnly]).toEqual([false, false]);
  const notCarried = expect.objectContaining({ code: "EDOC-206", message: expect.stringContaining("version 2.0.0") });
  await expect(refuses === 410 ? library.update() : library.commit("Mine")).rejects.toEqual(notCarried);
  expect([library.isUpgradeNeeded, library.isReadOnly, library.isSaveNeeded, library.hasPending]).toEqual([true, true, false, true]);
  expect(library.editingDomain.isReadOnlyObject(library.root)).toBe(true);
  for (const action of [() => library.commit(""), () => library.update(), () => library.sync(""), () => library.resolve("KEEP_MINE")]) {
    await expect(action()).rejects.toEqual(notCarried);
  }
  await expect(library.save()).rejects.toEqual(code("EDOC-402"));
  await expect(library.saveAs(`${PROJECT}/Other`, answer(true))).rejects.toEqual(notCarried);
  await expect(page.engine.create(`${PROJECT}/Other`, shelf("X"))).rejects.toEqual(notCarried);

  // the changes can go into a document of another engine
  const kept = new XmiDocumentEngine();
  const file = await library.saveOn("mem:/Library.xmi", {}, kept);
  expect(titles(file)).toEqual(["Mine", "B"]);
  await library.close();

  library = await (await reload()).open();
  expect(titles(library), "the copy is still there").toEqual(["Mine", "B"]);
  await library.close();
  server.isOnline = true;
  page = await load();
  server.refuses = 0;
  library = (await page.engine.checkout(LIBRARY, answer(true))) as EmfStoreDocument;
  expect([titles(library), library.isReadOnly, library.root.eClass().ePackage?.nsURI]).toEqual([["A", "B"], false, NEWER]);
});

test("EDOC-206: the older version is enough for the app, and edits made meanwhile are kept", async () => {
  globalRegistry.register(model);
  const page = await load();
  const library = await page.open();
  setTitle(library, 0, "Mine");
  server.upgrade(422);
  server.elements.forEach((each) => (each.class = each.class.replace("2.0.0", "3.0.0")));
  server.namespace = NEWER.replace("2.0.0", "3.0.0"); // not registered
  server.before = () => setTitle(library, 1, "Later");
  await expect(library.commit("Mine")).rejects.toMatchObject({ code: "EDOC-206", message: expect.stringContaining("3.0.0") });
  expect([library.isSaveNeeded, library.commandStack.canUndo()]).toEqual([false, false]);
  await library.close();
  expect(titles(await (await reload()).open())).toEqual(["Mine", "Later"]);
});

test("another history without another model is still EDOC-705, and an unreachable server EDOC-601", async () => {
  const library = await (await load()).open();
  setTitle(library, 0, "Mine");
  server.refuses = 410; // an administrator restored a backup
  await expect(library.commit("Mine")).rejects.toEqual(code("EDOC-705"));
  expect(library.isReadOnly).toBe(false);
  server.refuses = 422;
  server.before = () => (server.isOnline = false);
  await expect(library.commit("Mine")).rejects.toEqual(code("EDOC-601"));
  expect(library.isReadOnly, "the next Commit finds out").toBe(false);
});

test("SPI-05: without waiting changes, Update brings the upgraded model", async () => {
  globalRegistry.register(newerResource.contents.get(0) as EPackage);
  const page = await load();
  await (await page.open()).close();
  const library = await page.open(); // from the device
  server.upgrade(410);
  await library.update();
  expect([library.isReadOnly, library.root.eClass().ePackage?.nsURI]).toEqual([false, NEWER]);
});

test("EDOC-201: without waiting changes, Update to a model that the app lacks leaves the copy as it was", async () => {
  const page = await load();
  const library = await page.open();
  server.upgrade(410);
  server.namespace = NEWER.replace("2.0.0", "4.0.0"); // not registered
  server.elements.forEach((each) => (each.class = each.class.replace("2.0.0", "4.0.0")));
  await expect(library.update()).rejects.toMatchObject({ code: "EDOC-201", message: expect.stringContaining("4.0.0") });
  expect([titles(library), library.isReadOnly, library.isUpgradeNeeded]).toEqual([["A", "B"], false, false]);
  await library.close();
  expect(titles(await (await reload()).open())).toEqual(["A", "B"]);
});
