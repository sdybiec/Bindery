// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Bindery's EMFStore engine for browser apps (05-browser.md, EMFStore engine): the EDocument API of
// @humanfactor/bindery-web over a project of an EMFStore server, through the fork's browser client.
import type { EObject } from "@emf-sapwood/core";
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
import { CopyInUseError, type EmfStoreClient, type Project, ServerError } from "emfstore-web-client";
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
   * another port. Called for each project that is loaded, so the app should return the same client for the same server.
   *
   * With a storage in the client's options, such as `IndexedDbStorage`, saved changes outlive the page, and documents
   * open and save without a connection.
   */
  client(server: string): EmfStoreClient | Promise<EmfStoreClient>;
}

/** A project that has a copy in the browser's storage. */
export interface EmfStoreLocalProject {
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
   * address opens its document if it has one only (EDOC-102). EDOC-105 if another tab has the local copy, unless the
   * document is opened read-only.
   */
  async open(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    const project = await this.projectAt(address, options.readOnly);
    try {
      return await project.oneAtATime(async () => {
        const { folders } = project;
        const [only, another] = address.path.length === 0 ? folders.documents() : [folders.find(address.path) ?? undefined];
        if (another !== undefined) {
          throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: this.name });
        }
        if (only === undefined || only.root === null) {
          throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
        }
        return [...project.documents].find((each) => each.root === only.root) ??
          new EmfStoreDocument(this, project, { ...address, path: only.path }, only.root, options.readOnly ?? false);
      });
    } finally {
      project.releaseIfUnused();
    }
  }

  /** The addresses of the documents in a project, whose own address is `emfstore://<server>/<project ID>`. */
  async documents(uri: string): Promise<string[]> {
    const address = this.address(uri);
    const project = await this.projectAt(address, true);
    try {
      return project.folders.documents().map(({ path }) => formatAddress({ ...address, path }));
    } finally {
      project.releaseIfUnused();
    }
  }

  /**
   * Whether any project in use has saved changes that the server hasn't received. Without a storage, which keeps them,
   * those of closed documents count too, and an app should warn before its page closes.
   */
  async hasPending(): Promise<boolean> {
    const projects = await Promise.allSettled(this.#projects.values());
    return projects.some((each) => each.status === "fulfilled" && each.value.hasPending);
  }

  /** The projects with a local copy in the browser's storage. This needs no server. */
  async localProjects(server: string): Promise<EmfStoreLocalProject[]> {
    const client = await this.#options.client(server);
    return (await client.storedProjects()).map(({ id, name, hasEdits, savedAt }) => ({
      uri: formatAddress({ server, project: id, path: [] }),
      name,
      hasPending: hasEdits,
      savedAt: new Date(savedAt),
    }));
  }

  /**
   * Deletes the local copy of a project with its saved changes, which are lost unless they were committed, so an app
   * should ask first. The next Open loads the newest version. EDOC-105 while a document of the project is open, here
   * or in another tab.
   */
  async deleteLocal(uri: string): Promise<void> {
    const address = this.address(uri);
    const client = await this.#options.client(address.server);
    await this.#closing.get(`${address.server}/${address.project}`);
    try {
      await client.deleteStored(address.project);
    } catch (e) {
      throw failure(e, uri, address.server, "write");
    }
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
   * @param readOnly whether one that is only read will do, while another tab has the local copy
   */
  async projectAt(address: EmfStoreAddress, readOnly = false): Promise<EmfStoreProject> {
    const own = `${address.server}/${address.project}`;
    for (;;) {
      let key = own;
      let loading = this.#projects.get(key);
      if (loading === undefined) {
        loading = this.#load(address, key, true);
        this.#projects.set(key, loading);
      }
      if (readOnly) {
        const error = await loading.then(() => null, (e: unknown) => e);
        if (error instanceof CopyInUseError) {
          this.#forget(key, loading);
          key = `${own}?readOnly`;
          loading = this.#projects.get(key) ?? this.#load(address, key, false);
          this.#projects.set(key, loading);
        }
      }
      let project: EmfStoreProject;
      try {
        project = await loading;
      } catch (e) {
        this.#forget(key, loading);
        throw failure(e, formatAddress(address), address.server, "read", EDocumentError.UNREADABLE);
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

  async #load(address: EmfStoreAddress, key: string, stored: boolean): Promise<EmfStoreProject> {
    await this.#closing.get(key);
    const client = await this.#options.client(address.server);
    if (client.user === null) {
      throw new ServerError(401, "No user is logged in");
    }
    const copy: Project = await client.open(address.project, { packages: [directoryPackage()], revertible: true, stored });
    try {
      const isIt = (each: { readonly id: string }): boolean => each.id === address.project;
      // without a connection, only the local copies can say
      const info = (await client.storedProjects()).find(isIt) ?? (await client.projects()).find(isIt);
      return new EmfStoreProject(address.server, copy, info?.name ?? "", (closing) => {
        this.#projects.delete(key);
        const closed = closing.finally(() => {
          if (this.#closing.get(key) === closed) {
            this.#closing.delete(key);
          }
        });
        this.#closing.set(key, closed);
      });
    } catch (e) {
      await copy.close();
      throw e;
    }
  }
}
