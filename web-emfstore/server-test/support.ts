// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// What the tests against a real EMFStore server share. EmfStoreBrowserTest, in
// com.humanfactor.emf.bindery.engine.emfstore.tests, starts the server, fills projects from the desktop and runs them, in
// Node.js and in a browser. vitest.config.mjs reads what it says about the server.
import { files, setup as given } from "virtual:server-setup";
import { create, type EClass, type EList, type EObject, type EPackage, globalRegistry, ResourceSet } from "@emf-sapwood/core";
import { AddCommand, SetCommand } from "@emf-sapwood/edit";
import { loadXmi } from "@emf-sapwood/xmi";
import type { EDocument, EDocumentDiagnostic } from "@humanfactor/bindery-web";
import { type CopyStorage, EmfStoreClient, IndexedDbStorage } from "emfstore-web-client";
import { type EmfStoreDocument, EmfStoreDocumentEngine } from "../src/index.ts";

interface Setup {
  /** The interface for web clients. */
  readonly url: string;
  /** The server as addresses name it. */
  readonly server: string;
  readonly user: string;
  readonly password: string;
  /** Projects that each hold sales/Orders, with Order 1 and Order 2, and shared/Products, with Product 1. */
  readonly projects: string[];
  /** A project with one document, named Old, and no folders. */
  readonly old: string;
}

export const setup = given as Setup;

function fail(message: string): never {
  throw new Error(message);
}

let model: EPackage | null = null;
let used = 0;

export async function registerModel(): Promise<EPackage> {
  if (model === null) {
    register(files.types); // Bindery's types
    model = register(files.model); // the desktop tests' ContractModel
  }
  return model;
}

function register(ecore: string): EPackage {
  const resource = new ResourceSet().createResource("file:/model.ecore");
  loadXmi(resource, ecore);
  const loaded = resource.contents.get(0) as EPackage;
  for (const each of loaded.eAllContents()) {
    const feature = each.eClass().getEStructuralFeature("eType");
    const type = feature === null ? null : each.eGet(feature) as EObject | null;
    if (type?.eIsProxy()) {
      each.eSet(feature!, globalRegistry.getEObject(String(type.eProxyURI())) ?? fail(`No ${type.eProxyURI()}`));
    }
  }
  globalRegistry.register(loaded);
  return loaded;
}

const opened = new Set<EDocument>();

let browsers = 0;

/** What the pages of one browser share: its storage, and whether there is a connection. */
export class Browser {
  readonly #kept: CopyStorage = "indexedDB" in globalThis ? new IndexedDbStorage(`test-${browsers++}`) : new MapStorage();
  isOnline = true;
  isFull = false;
  /** Whether the server refuses edits because the project's model was upgraded since. */
  isUpgraded = false;
  beforeSending: () => void = () => undefined;
  readonly storage: CopyStorage = {
    get: (key) => this.#kept.get(key),
    keys: (prefix) => this.#kept.keys(prefix),
    put: (values) => this.isFull ? Promise.reject(new DOMException("No space", "QuotaExceededError")) : this.#kept.put(values),
    lock: (name) => this.#kept.lock(name),
  };
  /** The client of the page that was opened last. */
  client!: EmfStoreClient;
}

/** Stands in for the browser's database in Node.js. */
class MapStorage implements CopyStorage {
  readonly #values = new Map<string, unknown>();
  readonly #locks = new Set<string>();

  async get(key: string): Promise<unknown> {
    return structuredClone(this.#values.get(key));
  }

  async keys(prefix: string): Promise<string[]> {
    return [...this.#values.keys()].filter((each) => each.startsWith(prefix));
  }

  async put(values: ReadonlyMap<string, unknown>): Promise<void> {
    for (const [key, value] of values) {
      if (value === undefined) {
        this.#values.delete(key);
      } else {
        this.#values.set(key, structuredClone(value));
      }
    }
  }

  async lock(name: string): Promise<(() => void) | null> {
    if (this.#locks.has(name)) {
      return null;
    }
    this.#locks.add(name);
    return () => this.#locks.delete(name);
  }
}

/** An engine as another user's page has it, or as a page of a browser has it that keeps local copies. */
export async function newPage(browser?: Browser, onStorageError?: (project: string) => void): Promise<EmfStoreDocumentEngine> {
  await registerModel();
  const client = new EmfStoreClient(browser === undefined ? { url: setup.url } : {
    url: setup.url,
    storage: browser.storage,
    fetch: async (input, init) => {
      if (!browser.isOnline) {
        throw new TypeError("No connection");
      }
      const isSending = /\/(commits|merges)$/.test(String(input));
      if (isSending) {
        browser.beforeSending();
      }
      return browser.isUpgraded && isSending ? new Response("{}", { status: 422 }) : fetch(input, init);
    },
  });
  if (browser === undefined || browser.isOnline) {
    await client.logIn(setup.user, setup.password);
  } else {
    client.workAs(setup.user);
  }
  if (browser !== undefined) {
    browser.client = client;
  }
  const engine = new EmfStoreDocumentEngine({
    client: () => client,
    ...(onStorageError === undefined ? {} : { onStorageError }),
  });
  for (const method of ["open", "create"] as const) {
    const original = (engine[method] as (...given: unknown[]) => Promise<EDocument>).bind(engine);
    Object.assign(engine, {
      [method]: async (...given: unknown[]) => {
        const document = await original(...given);
        opened.add(document);
        return document;
      },
    });
  }
  return engine;
}

/** Ends what a test left open, and with it the connections for what other users commit. */
export async function closeAll(): Promise<void> {
  for (const document of opened) {
    await document.close("discard", answering(true));
  }
  opened.clear();
}

/** The address of a project no other test uses. */
export function newProject(): string {
  return `emfstore://${setup.server}/${setup.projects[used++] ?? fail("EmfStoreBrowserTest has to make more projects")}`;
}

/** Takes projects from the end, because each test file counts for itself. */
export function useLastProjects(count: number): void {
  used = setup.projects.length - count;
}

export async function open(engine: EmfStoreDocumentEngine, uri: string, options = {}): Promise<EmfStoreDocument> {
  return (await engine.open(uri, options)) as EmfStoreDocument;
}

export function issue(title: string): EObject {
  const created = create(model!.getEClassifier("Issue") as EClass);
  created.eSet("title", title);
  return created;
}

export function tracker(...titles: string[]): EObject {
  const created = create(model!.getEClassifier("Tracker") as EClass);
  (created.eGet("issues") as EList<EObject>).addAll(titles.map(issue));
  return created;
}

export function issues(document: EDocument): EObject[] {
  return (document.root.eGet("issues") as EList<EObject>).toArray();
}

export function titles(document: EDocument): unknown[] {
  return issues(document).map((each) => each.eGet("title"));
}

export function add(document: EDocument, owner: EObject, feature: string, value: EObject): void {
  const domain = document.editingDomain;
  domain.execute(new AddCommand(domain, owner, owner.eClass().getEStructuralFeature(feature)!, [value]));
}

export function set(document: EDocument, object: EObject, feature: string, value: unknown): void {
  const domain = document.editingDomain;
  domain.execute(new SetCommand(domain, object, object.eClass().getEStructuralFeature(feature)!, value));
}

/** Answers every question the same way, and notes what was asked. */
export function answering(yes: boolean): { confirm: (asked: EDocumentDiagnostic) => Promise<boolean>; asked: string[] } {
  const asked: string[] = [];
  return {
    asked,
    confirm: async ({ message }) => {
      asked.push(message);
      return yes;
    },
  };
}

export async function until(isTrue: () => boolean): Promise<void> {
  for (let i = 0; i < 500 && !isTrue(); i++) {
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
  if (!isTrue()) {
    fail("It didn't happen in 10 seconds");
  }
}
