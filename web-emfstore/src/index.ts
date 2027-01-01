// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Bindery's EMFStore engine for browser apps (05-browser.md, EMFStore engine): the EDocument API of
// @humanfactor/bindery-web over a project of an EMFStore server, through the fork's browser client.
import type { EList, EObject, EReference } from "@emf-sapwood/core";
import {
  attachmentValues,
  displayName,
  type EDocument,
  type EDocumentEngine,
  EDocumentError,
  type EDocumentErrorInfo,
  EDocumentException,
  type EDocumentOptions,
  scheme,
} from "@humanfactor/bindery-web";
import { type EmfStoreClient, type Project, ServerError, type StoredProject } from "emfstore-web-client";
import { type EmfStoreAddress, formatAddress, parseAddress } from "./address.ts";
import { EmfStoreDocument } from "./document.ts";
import { failure } from "./errors.ts";
import { directoryPackage } from "./folders.ts";
import { EmfStoreProject } from "./project.ts";

export { EmfStoreDocument, type EmfStoreConflict, type EmfStoreConflictFeature, type Resolution } from "./document.ts";

/** What a browser app gives the engine. */
export interface EmfStoreDocumentEngineOptions {
  /**
   * The client for a server, with a user logged in. An address names the server as the desktop does, by its host and
   * the port if it isn't 8080; the client's own URL is that of the server's interface for web clients, which has
   * another port. Called often, so the app should return the same client for the same server.
   *
   * With a `storage` in the client, the engine keeps local copies of the projects on the device (WEB-09): their
   * documents open without the server and keep saved changes when the page closes. Without a connection nobody can log
   * in, so the app then names the user with the client's `workAs`.
   */
  client(server: string): EmfStoreClient | Promise<EmfStoreClient>;
  /**
   * Called when the device couldn't keep what came from the server, for example because its disk is full. The action
   * succeeded, and the open documents have it. Without this, the browser's console says so. Save fails by itself.
   */
  onStorageError?(error: Error): void;
}

/** A project that has a local copy on the device. */
export interface EmfStoreLocalCopy {
  /** The project's own address, `emfstore://<server>/<project ID>`. */
  readonly uri: string;
  readonly name: string;
  /** Whether it has saved changes that the server hasn't received. */
  readonly hasPending: boolean;
  /** When something was last stored in it: the user's changes, or a version from the server. */
  readonly savedAt: Date;
}

export class EmfStoreDocumentEngine implements EDocumentEngine {
  readonly id = "emfstore";
  readonly name = "EMFStore";
  readonly schemes: readonly string[] = ["emfstore"];
  readonly #options: EmfStoreDocumentEngineOptions;
  /** The copies in use, or with changes the server hasn't received. */
  readonly #projects = new Map<string, Promise<EmfStoreProject>>();
  /** The copies that are being let go, which have to be before they can be opened again. */
  readonly #closing = new Map<string, Promise<void>>();
  /** The copies that Checkout or `removeLocalCopy` is about to drop. Who wants one waits for the end. */
  readonly #reserved = new Map<string, Promise<unknown>>();
  /** What read-only documents show whose project's copy is open in another tab. Each has its own. */
  readonly #views = new Set<EmfStoreProject>();
  /** The client the app gave last for each server. */
  readonly #clients = new Map<string, EmfStoreClient>();

  constructor(options: EmfStoreDocumentEngineOptions) {
    this.#options = options;
  }

  canHandle(uri: string): boolean {
    return scheme(uri) === "emfstore";
  }

  /** @internal What a URI names (EDOC-102). */
  address(uri: string): EmfStoreAddress {
    const address = parseAddress(uri);
    if (address === null) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: this.name });
    }
    return address;
  }

  /**
   * New: adds the document to an existing project, saved and sent by the next Commit. Asks before it replaces a
   * document that is there (EDOC-103).
   */
  async create(uri: string, root: EObject, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    if (attachmentValues([root]).length > 0) {
      const warning = new EDocumentException(EDocumentError.FEATURE_NOT_CARRIED, {
        target: this.name,
        feature: "attachments",
        uri: displayName(uri),
      });
      if (options.confirm === undefined || !(await options.confirm(warning.diagnostic))) {
        throw warning;
      }
    }
    const project = await this.projectAt(address);
    try {
      return await project.oneAtATime(async () => {
        await this.confirmPlace(project, address, options);
        await project.confirmOthers(null, "saved", options);
        const putBack = contents(root);
        try {
          await project.change(uri, () => project.folders.store(address.path, root));
        } catch (e) {
          putBack(); // so that the app can try again with it
          throw e;
        }
        return new EmfStoreDocument(this, project, address, root, options.readOnly ?? false);
      });
    } finally {
      project.leave();
    }
  }

  /**
   * Open: shows a document of the project's local copy, if there is one, with the changes saved in it, and otherwise of
   * the newest version. A project's own address opens its document if it has one only (EDOC-102). If another tab has the
   * copy, asks (EDOC-112), and then opens the document read-only as the server has it.
   */
  async open(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    for (const view of this.#views) {
      const shown = view.server === address.server && view.copy.id === address.project ? this.#documentAt(view, address, uri) : null;
      const open = [...view.documents].find((each) => each.root === shown?.root);
      if (open !== undefined) {
        return open;
      }
    }
    let project: EmfStoreProject;
    let { readOnly = false } = options;
    try {
      project = await this.projectAt(address);
    } catch (e) {
      if (!isInAnotherWindow(e) || options.confirm === undefined || !(await options.confirm(e.diagnostic))) {
        throw e;
      }
      project = await this.#view(address);
      readOnly = true;
    }
    try {
      return await project.oneAtATime(async () => {
        let found = this.#documentAt(project, address, uri);
        if (found === null && project.documents.size === 0 && !project.copy.hasEdits) {
          await project.refresh(uri); // another user may have added it
          found = this.#documentAt(project, address, uri);
        }
        if (found === null) {
          throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
        }
        const { path, root } = found;
        return [...project.documents].find((each) => each.root === root) ??
          new EmfStoreDocument(this, project, { ...address, path }, root, readOnly);
      });
    } finally {
      project.leave();
    }
  }

  /**
   * Checkout: loads the project's newest version from the server as its local copy, and opens the document. A local copy
   * already there is replaced after asking (EDOC-103), losing the saved changes of every document in it. Until the
   * server has answered with the document, nothing is lost. Fails with EDOC-105 while a document of the project is open.
   */
  async checkout(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    await this.#alone(address, uri, (client, kept) =>
      this.#dropCopy(client, address, kept, options, { asked: () => displayName(uri), always: true }, async () => {
        const view = await this.#view(address);
        try {
          if (this.#documentAt(view, address, uri) === null) {
            throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
          }
        } finally {
          view.leave();
        }
      }));
    return this.open(uri, options);
  }

  /** The projects of a server that have a local copy of the client's user on the device. Needs no connection. */
  async localCopies(server: string): Promise<EmfStoreLocalCopy[]> {
    const address = this.address(`emfstore://${server}/_`);
    const client = await this.#clientOf(address);
    return (await this.#storedProjects(client, address)).map(({ id, name, hasEdits, savedAt }) => ({
      uri: formatAddress({ ...address, project: id, path: [] }),
      name,
      hasPending: hasEdits,
      savedAt: new Date(savedAt),
    }));
  }

  /**
   * Deletes a project's local copy, which `uri` or the address of any document in it names. Asks if it has changes that
   * the server hasn't received, as they are lost (EDOC-103). Fails with EDOC-105 while a document of the project is
   * open, and with EDOC-112 if it is in another tab. Does nothing if there is no copy, and nothing on the server.
   */
  async removeLocalCopy(uri: string, options: EDocumentOptions = {}): Promise<void> {
    const address = this.address(uri);
    await this.#alone(address, uri, (client, kept) =>
      this.#dropCopy(client, address, kept, options, { asked: (name) => name, always: false }, () => Promise.resolve()));
  }

  /**
   * Runs an action while nothing else can use the project's copy (EDOC-105 if a document does).
   *
   * @param action gets the copy if it is only in memory and has changes that the server hasn't received
   */
  async #alone(
    address: EmfStoreAddress,
    uri: string,
    action: (client: EmfStoreClient, kept: EmfStoreProject | null) => Promise<void>,
  ): Promise<void> {
    const client = await this.#clientOf(address);
    const key = keyOf(address, client);
    while (this.#reserved.has(key)) {
      await this.#reserved.get(key);
    }
    let end = () => {};
    this.#reserved.set(key, new Promise<void>((resolve) => (end = resolve)));
    try {
      const project = (await this.#projects.get(key)?.catch(() => null)) ?? null;
      const checkUnused = () => {
        const views = [...this.#views].filter((each) => each.server === address.server && each.copy.id === address.project);
        if ([...views, project].some((each) => each !== null && each.documents.size > 0)) {
          throw new EDocumentException(EDocumentError.ALREADY_OPEN, { uri: displayName(uri) });
        }
      };
      checkUnused();
      await project?.left(); // an Open that had begun may end with a document
      checkUnused();
      await this.#closing.get(key);
      await action(client, project?.closed === null ? project : null);
    } finally {
      this.#reserved.delete(key);
      end();
    }
  }

  /**
   * Deletes the project's copy from the device and from memory, if there is one.
   *
   * @param ask    what the question names, given the project's name, and whether to ask though nothing would be lost
   * @param before what has to succeed first
   */
  async #dropCopy(
    client: EmfStoreClient,
    address: EmfStoreAddress,
    kept: EmfStoreProject | null,
    options: EDocumentOptions,
    { asked, always }: { asked: (name: string) => string; always: boolean },
    before: () => Promise<void>,
  ): Promise<void> {
    const find = async () => (await this.#storedProjects(client, address)).find((each) => each.id === address.project);
    for (;;) {
      const stored = await find();
      if (stored === undefined && kept === null) {
        return;
      }
      if (always || kept !== null || stored?.hasEdits) {
        const name = stored?.name ?? kept?.name ?? "";
        const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: asked(name) });
        if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
          throw exists;
        }
      }
      await before();
      if ((await find())?.savedAt !== stored?.savedAt) {
        continue; // another tab has changed it since the user was asked
      }
      try {
        await client.deleteStored(address.project);
      } catch (e) {
        throw this.#copyFailure(e, client, address, "write");
      }
      kept?.drop();
      await kept?.closed;
      return;
    }
  }

  async #storedProjects(client: EmfStoreClient, address: EmfStoreAddress): Promise<StoredProject[]> {
    try {
      return await client.storedProjects();
    } catch (e) {
      throw this.#copyFailure(e, client, address, "read", EDocumentError.UNREADABLE);
    }
  }

  /** The document at an address, which may be the project's own if it has one document only (EDOC-102), or null. */
  #documentAt({ folders }: EmfStoreProject, { path }: EmfStoreAddress, uri: string): { path: readonly string[]; root: EObject } | null {
    const [only, another] = path.length === 0 ? folders.documents() : [folders.find(path) ?? undefined];
    if (another !== undefined) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: this.name });
    }
    return only === undefined || only.root === null ? null : { path: only.path, root: only.root };
  }

  /**
   * The addresses of the documents in a project, whose own address is `emfstore://<server>/<project ID>`. They are those
   * of its local copy, if there is one.
   */
  async documents(uri: string): Promise<string[]> {
    const address = this.address(uri);
    const project = await this.projectAt(address).catch((e: unknown) => {
      if (isInAnotherWindow(e)) {
        return this.#view(address);
      }
      throw e;
    });
    try {
      return project.folders.documents().map(({ path }) => formatAddress({ ...address, path }));
    } finally {
      project.leave();
    }
  }

  /**
   * Whether any project has saved changes that the server hasn't received, open or not. Without a storage they are kept
   * in memory only, so an app should warn before its page closes. With one, this includes the local copies of the users
   * and servers that this engine has worked with since the page was loaded.
   */
  async hasPending(): Promise<boolean> {
    const projects = await Promise.allSettled(this.#projects.values());
    if (projects.some((each) => each.status === "fulfilled" && each.value.hasPending)) {
      return true;
    }
    const clients = [...new Set(this.#clients.values())].filter((each) => each.user !== null);
    const stored = await Promise.all(clients.map((each) => each.storedProjects()));
    return stored.flat().some((each) => each.hasEdits);
  }

  /** @internal Fails unless a document can be stored at the address, after asking if there is one (EDOC-103). */
  async confirmPlace(project: EmfStoreProject, address: EmfStoreAddress, options: EDocumentOptions): Promise<void> {
    const uri = formatAddress(address);
    project.checkCurrent(uri);
    const { folders } = project;
    if (!folders.canStore(address.path)) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: this.name });
    }
    const there = folders.find(address.path);
    if (there === null) {
      return;
    }
    if ([...project.documents].some((each) => each.root === there.root)) {
      throw new EDocumentException(EDocumentError.ALREADY_OPEN, { uri: displayName(uri) });
    }
    const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: displayName(uri) });
    if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
      throw exists;
    }
  }

  /**
   * @internal The project's copy, loaded unless it is in use. The caller has to `leave` it. EDOC-112 if another tab has
   * it.
   */
  async projectAt(address: EmfStoreAddress): Promise<EmfStoreProject> {
    for (;;) {
      const client = await this.#clientOf(address);
      const key = keyOf(address, client);
      const reserved = this.#reserved.get(key);
      if (reserved !== undefined) {
        await reserved;
        continue;
      }
      let loading = this.#projects.get(key);
      if (loading === undefined) {
        const mine = (this.#closing.get(key) ?? Promise.resolve()).then(() =>
          this.#load(client, address, true, (closed) => {
            this.#projects.delete(key);
            this.#closing.set(key, closed);
            void closed.finally(() => this.#closing.get(key) === closed && this.#closing.delete(key));
          }),
        );
        loading = mine;
        this.#projects.set(key, mine);
      }
      let project: EmfStoreProject;
      try {
        project = await loading;
      } catch (e) {
        if (this.#projects.get(key) === loading) {
          this.#projects.delete(key);
        }
        throw e;
      }
      if (project.closed === null) {
        project.enter();
        return project;
      }
    }
  }

  /** The project as the server has it, for reading. The caller has to `leave` it. */
  async #view(address: EmfStoreAddress): Promise<EmfStoreProject> {
    const view = await this.#load(await this.#clientOf(address), address, false, () => this.#views.delete(view));
    this.#views.add(view);
    view.enter();
    return view;
  }

  async #clientOf(address: EmfStoreAddress): Promise<EmfStoreClient> {
    try {
      const client = await this.#options.client(address.server);
      this.#clients.set(address.server, client);
      return client;
    } catch (e) {
      throw failure(e, formatAddress(address), address.server, "read", EDocumentError.UNREADABLE);
    }
  }

  async #load(
    client: EmfStoreClient,
    address: EmfStoreAddress,
    stored: boolean,
    release: (closed: Promise<void>) => void,
  ): Promise<EmfStoreProject> {
    const id = address.project;
    const { onStorageError } = this.#options;
    let copy: Project | undefined;
    try {
      copy = await client.open(id, {
        packages: [directoryPackage()],
        revertible: true,
        stored,
        ...(onStorageError === undefined ? {} : { onStorageError: (error: Error) => this.#options.onStorageError?.(error) }),
      });
      // a local copy knows its project's name without the server
      const known = copy.isStored ? (await client.storedProjects()).find((each) => each.id === id) : undefined;
      const { name = "" } = known ?? (await client.projects()).find((each) => each.id === id) ?? {};
      return new EmfStoreProject(address.server, client, copy, name, release);
    } catch (e) {
      await copy?.close();
      throw this.#copyFailure(e, client, address, "read", EDocumentError.UNREADABLE);
    }
  }

  #copyFailure(
    e: unknown,
    client: EmfStoreClient,
    address: EmfStoreAddress,
    permission: "read" | "write",
    otherwise?: EDocumentErrorInfo,
  ): unknown {
    const uri = formatAddress(address);
    if (client.user === null && !(e instanceof ServerError)) {
      // the client can't tell whose local copy is meant
      return new EDocumentException(EDocumentError.SIGN_IN_NEEDED, { uri: displayName(uri), server: address.server }, { cause: e });
    }
    if (globalThis.isSecureContext === false && e instanceof Error && e.message.includes("HTTPS")) {
      return e; // the app's mistake: browsers keep local copies for pages loaded over HTTPS only
    }
    return failure(e, uri, address.server, permission, otherwise);
  }
}

/** Names a project's copy. Each user has one of their own. */
function keyOf({ server, project }: EmfStoreAddress, { user }: EmfStoreClient): string {
  return JSON.stringify([server, project, user]);
}

/** Remembers what an element contains, as taking it back out of a project takes it apart. @returns what restores it */
function contents(root: EObject): () => void {
  const places: [EObject, EReference, EObject[]][] = [];
  for (const owner of [root, ...root.eAllContents()]) {
    for (const feature of owner.eClass().eAllReferences) {
      if (feature.containment && !feature.derived && owner.eIsSet(feature)) {
        const value = owner.eGet(feature);
        places.push([owner, feature, feature.many ? (value as EList<EObject>).toArray() : [value as EObject]]);
      }
    }
  }
  return () => {
    for (const [owner, feature, children] of places) {
      if (feature.many) {
        const list = owner.eGet(feature) as EList<EObject>;
        list.clear();
        list.addAll(children);
      } else {
        owner.eSet(feature, children[0]);
      }
    }
  };
}

/** Whether another tab has the project's copy (EDOC-112). */
function isInAnotherWindow(e: unknown): e is EDocumentException {
  return e instanceof EDocumentException && e.code === EDocumentError.OPEN_IN_ANOTHER_WINDOW.code;
}
