// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Bindery's EMFStore engine for browser apps (05-browser.md, EMFStore engine): the EDocument API of
// @humanfactor/bindery-web over a project of an EMFStore server, through the fork's browser client.
import { type EObject, versionOf } from "@emf-sapwood/core";
import {
  attachmentValues,
  displayName,
  type EDocument,
  type EDocumentEngine,
  EDocumentError,
  EDocumentException,
  type EDocumentOptions,
  scheme,
} from "@humanfactor/bindery-web";
import { CopyInUseError, type EmfStoreClient, type Project, ServerError, UnknownModelError } from "emfstore-web-client";
import { type EmfStoreAddress, formatAddress, parseAddress } from "./address.ts";
import { EmfStoreDocument } from "./document.ts";
import { failure } from "./errors.ts";
import { directoryPackage, EmfStoreFolders } from "./folders.ts";
import { EmfStoreProject } from "./project.ts";

export { EmfStoreDocument, type EmfStoreConflict, type EmfStoreConflictFeature, type Resolution } from "./document.ts";

/** What a browser app gives the engine. */
export interface EmfStoreDocumentEngineOptions {
  /**
   * The client for a server, with a user logged in. An address names the server as the desktop does, by its host and
   * the port if it isn't 8080; the client's own URL is that of the server's interface for web clients, which has
   * another port. Called for each project that is loaded, so the app should return the same client for the same server.
   *
   * With a storage in the client's options, such as `IndexedDbStorage`, saved changes outlive the page, and documents
   * open and save without a connection.
   */
  client(server: string): EmfStoreClient | Promise<EmfStoreClient>;
  /**
   * Called when something that came from the server couldn't be kept in the browser's storage, because the disk is full,
   * say. The action that brought it succeeded, and the document goes on without that. Without it, the browser's
   * console says so. A Save that fails says so itself (EDOC-401).
   */
  onStorageError?(project: string, error: Error): void;
}

/** A project that has a local copy in the browser's storage. */
export interface EmfStoreLocalCopy {
  /** The project's address, for `documents`. */
  readonly uri: string;
  readonly name: string;
  /** Whether it has saved changes that the server hasn't received. */
  readonly hasPending: boolean;
  /** When the copy changed last. */
  readonly savedAt: Date;
}

export class EmfStoreDocumentEngine implements EDocumentEngine {
  readonly id = "emfstore";
  readonly name = "EMFStore";
  readonly schemes: readonly string[] = ["emfstore"];
  readonly #options: EmfStoreDocumentEngineOptions;
  /** The copies in use, or with changes the server hasn't received. */
  readonly #projects = new Map<string, Promise<EmfStoreProject>>();
  /** The copies that are being closed, which can only be opened again afterwards. */
  readonly #closing = new Map<string, Promise<void>>();
  /** The clients of the servers that were used. */
  readonly #clients = new Set<EmfStoreClient>();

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
        project.mustTakeChanges(uri);
        await this.confirmPlace(project, address, options);
        await project.confirmOthers(null, "saved", options);
        project.folders.store(address.path, root);
        await project.save(uri);
        return new EmfStoreDocument(this, project, address, root, options.readOnly ?? false);
      });
    } finally {
      project.releaseIfUnused();
    }
  }

  /**
   * Open: shows a document of the project's local copy, or of the newest version if there is none. A project's own
   * address opens its document if it has one only (EDOC-102). If another window has the local copy, it asks whether to
   * open the document read-only from the server (EDOC-112).
   */
  async open(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    const project = await this.projectAt(address, async (inUse) => await options.confirm?.(inUse.diagnostic) ?? false);
    try {
      return await project.oneAtATime(async () => {
        let only = this.#documentAt(project.folders, address);
        if (only === null && project.documents.size === 0 && !project.hasPending && project.copy.isStored) {
          await project.refresh(uri); // another user may have added it
          only = this.#documentAt(project.folders, address);
        }
        if (only === null) {
          throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
        }
        return [...project.documents].find((each) => each.root === only.root) ??
          new EmfStoreDocument(this, project, { ...address, path: only.path }, only.root, options.readOnly ?? false);
      });
    } finally {
      project.releaseIfUnused();
    }
  }

  /** The document that an address names, or null. */
  #documentAt(folders: EmfStoreFolders, address: EmfStoreAddress): { path: string[]; root: EObject } | null {
    const [only, another] = address.path.length === 0 ? folders.documents() : [folders.find(address.path) ?? undefined];
    if (another !== undefined) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri: formatAddress(address), engine: this.name });
    }
    return only === undefined || only.root === null ? null : { path: [...only.path], root: only.root };
  }

  /**
   * Checkout: replaces the project's local copy with the newest version, and opens the document. Asks before it replaces
   * one, whose saved changes are lost (EDOC-103). EDOC-105 while a document of the project is open.
   */
  async checkout(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    const client = await this.#clientOf(address.server);
    await this.#mustNotBeOpen(client, address, uri);
    if (await this.#hasLocalCopy(client, address)) {
      // the copy is only given up for a document that is there
      const newest = await this.#fromServer(client, address);
      try {
        if (this.#documentAt(new EmfStoreFolders(newest, ""), address) === null) {
          throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
        }
      } finally {
        await newest.close();
      }
      await askToReplace(uri, options);
      await this.#delete(client, address, uri);
    }
    return this.open(uri, options);
  }

  /** The addresses of the documents in a project, whose own address is `emfstore://<server>/<project ID>`. */
  async documents(uri: string): Promise<string[]> {
    const address = this.address(uri);
    const project = await this.projectAt(address, async () => true);
    try {
      return project.folders.documents().map(({ path }) => formatAddress({ ...address, path }));
    } finally {
      project.releaseIfUnused();
    }
  }

  /**
   * Whether any project has saved changes that the server hasn't received, open or not, on the servers that this engine
   * was used for since the page was loaded. Without a storage they are lost when the page closes, so an app should warn
   * before.
   */
  async hasPending(): Promise<boolean> {
    const projects = await Promise.allSettled(this.#projects.values());
    if (projects.some((each) => each.status === "fulfilled" && each.value.hasPending)) {
      return true;
    }
    for (const client of this.#clients) {
      if (client.user !== null && (await client.storedProjects()).some((each) => each.hasEdits)) {
        return true;
      }
    }
    return false;
  }

  /** The projects of a server that have a local copy in the browser's storage. This needs no connection. */
  async localCopies(server: string): Promise<EmfStoreLocalCopy[]> {
    const client = await this.#clientOf(server);
    return (await client.storedProjects()).map(({ id, name, hasEdits, savedAt }) => ({
      uri: formatAddress({ server, project: id, path: [] }),
      name,
      hasPending: hasEdits,
      savedAt: new Date(savedAt),
    }));
  }

  /**
   * Deletes the local copy of a project. Asks first if it has changes that the server hasn't received (EDOC-103).
   * EDOC-105 while a document of the project is open, here or in another window.
   */
  async removeLocalCopy(uri: string, options: EDocumentOptions = {}): Promise<void> {
    const address = this.address(uri);
    const client = await this.#clientOf(address.server);
    await this.#mustNotBeOpen(client, address, uri);
    if ((await client.storedProjects()).some((each) => each.id === address.project && each.hasEdits)) {
      await askToReplace(uri, options);
    }
    try {
      await this.#delete(client, address, uri);
    } catch (e) {
      throw (e as EDocumentException).cause instanceof CopyInUseError ? alreadyOpen(uri) : e;
    }
  }

  async #delete(client: EmfStoreClient, address: EmfStoreAddress, uri: string): Promise<void> {
    const key = keyOf(client, address);
    this.#projects.delete(key); // without a storage, one may be kept for its changes
    await this.#closing.get(key);
    try {
      await client.deleteStored(address.project);
    } catch (e) {
      throw failure(e, uri, address.server, "write");
    }
  }

  async #mustNotBeOpen(client: EmfStoreClient, address: EmfStoreAddress, uri: string): Promise<void> {
    const project = await this.#projects.get(keyOf(client, address))?.catch(() => undefined);
    if (project !== undefined && project.documents.size > 0) {
      throw alreadyOpen(uri);
    }
  }

  async #hasLocalCopy(client: EmfStoreClient, address: EmfStoreAddress): Promise<boolean> {
    return this.#projects.has(keyOf(client, address)) ||
      (await client.storedProjects()).some((each) => each.id === address.project);
  }

  /** @internal Fails unless a document can be stored at the address, after asking if there is one (EDOC-103). */
  async confirmPlace(project: EmfStoreProject, address: EmfStoreAddress, options: EDocumentOptions): Promise<void> {
    const uri = formatAddress(address);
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
   * @internal The project's copy, loaded unless it is in use.
   * @param mayOnlyRead whether one from the server will do that can only be read, when another window has the local copy
   */
  async projectAt(
    address: EmfStoreAddress,
    mayOnlyRead: (inUse: EDocumentException) => Promise<boolean> = async () => false,
  ): Promise<EmfStoreProject> {
    const uri = formatAddress(address);
    const client = await this.#clientOf(address.server);
    const own = keyOf(client, address);
    for (let key = own; ;) {
      let loading = this.#projects.get(key);
      if (loading === undefined) {
        loading = this.#load(client, address, key, key !== own);
        this.#projects.set(key, loading);
      }
      let project: EmfStoreProject;
      try {
        project = await loading;
      } catch (e) {
        this.#forget(key, loading);
        const known = failure(e, uri, address.server, "read", EDocumentError.UNREADABLE);
        if (e instanceof CopyInUseError && await mayOnlyRead(known)) {
          key = `${own}?readOnly`;
          continue;
        }
        if (known.code === EDocumentError.UNREADABLE.code && globalThis.isSecureContext === false) {
          throw e; // the app's mistake: browsers keep copies only for pages loaded with HTTPS
        }
        throw known;
      }
      if (!project.isReleased) {
        return project;
      }
    }
  }

  #forget(key: string, loading: Promise<EmfStoreProject>): void {
    if (this.#projects.get(key) === loading) {
      this.#projects.delete(key);
    }
  }

  async #clientOf(server: string): Promise<EmfStoreClient> {
    try {
      const client = await this.#options.client(server);
      if (client.user === null) {
        throw new ServerError(401, "No user is logged in");
      }
      this.#clients.add(client);
      return client;
    } catch (e) {
      throw failure(e, server, server, "read", EDocumentError.UNREADABLE);
    }
  }

  async #load(client: EmfStoreClient, address: EmfStoreAddress, key: string, isReadOnly: boolean): Promise<EmfStoreProject> {
    await this.#closing.get(key);
    const { user } = client;
    const onStorageError = this.#options.onStorageError?.bind(this.#options, formatAddress({ ...address, path: [] }));
    const copy = await client.open(address.project, {
      packages: [directoryPackage()],
      revertible: true,
      stored: !isReadOnly,
      ...(onStorageError === undefined ? {} : { onStorageError }),
    });
    try {
      const isIt = (each: { readonly id: string }): boolean => each.id === address.project;
      // without a connection, only the local copies can say
      const info = (await client.storedProjects()).find(isIt) ?? (await client.projects()).find(isIt);
      return new EmfStoreProject({
        server: address.server,
        copy,
        name: info?.name ?? "",
        isReadOnly,
        isSameUser: () => client.user === user,
        newestVersion: (document) => this.#newestVersion(client, address, document),
        release: (closing) => {
          this.#projects.delete(key);
          const closed = closing.finally(() => {
            if (this.#closing.get(key) === closed) {
              this.#closing.delete(key);
            }
          });
          this.#closing.set(key, closed);
        },
      });
    } catch (e) {
      await copy.close();
      throw e;
    }
  }

  /** The newest version of a project, which isn't kept. */
  async #fromServer(client: EmfStoreClient, address: EmfStoreAddress): Promise<Project> {
    try {
      return await client.open(address.project, { packages: [directoryPackage()], stored: false });
    } catch (e) {
      throw failure(e, formatAddress(address), address.server, "read", EDocumentError.UNREADABLE);
    }
  }

  async #newestVersion(client: EmfStoreClient, address: EmfStoreAddress, document?: EmfStoreDocument): Promise<string> {
    let packages: readonly string[] = [];
    try {
      const newest = await client.open(address.project, { packages: [directoryPackage()], stored: false });
      packages = new EmfStoreFolders(newest, "").documents().flatMap(({ root }) => root?.eClass().ePackage?.nsURI ?? []);
      await newest.close();
    } catch (e) {
      if (e instanceof UnknownModelError) {
        ({ packages } = e);
      } // else the server can't say now, and the message goes without the version
    }
    const own = document?.root.eClass().ePackage?.nsURI;
    const family = own == null ? undefined : versionOf(own)?.family;
    const found = packages.find((each) => family !== undefined && versionOf(each)?.family === family) ?? packages[0];
    const version = found === undefined ? undefined : versionOf(found)?.version;
    return version === undefined ? found ?? "unknown" : `${version.major}.${version.minor}.${version.patch}`;
  }
}

/** Each user has copies of their own. */
function keyOf(client: EmfStoreClient, { server, project }: EmfStoreAddress): string {
  return `${server}/${encodeURIComponent(client.user!)}/${project}`;
}

function alreadyOpen(uri: string): EDocumentException {
  return new EDocumentException(EDocumentError.ALREADY_OPEN, { uri: displayName(uri) });
}

/** Asks before a local copy is given up (EDOC-103); without a yes, fails with it. */
async function askToReplace(uri: string, options: EDocumentOptions): Promise<void> {
  const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: displayName(uri) });
  if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
    throw exists;
  }
}
