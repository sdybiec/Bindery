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
import type { EmfStoreClient } from "emfstore-web-client";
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
   */
  client(server: string): EmfStoreClient | Promise<EmfStoreClient>;
}

export class EmfStoreDocumentEngine implements EDocumentEngine {
  readonly id = "emfstore";
  readonly name = "EMFStore";
  readonly schemes: readonly string[] = ["emfstore"];
  readonly #options: EmfStoreDocumentEngineOptions;
  /** The copies in use, or with changes the server hasn't received. */
  readonly #projects = new Map<string, Promise<EmfStoreProject>>();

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
        project.save(uri);
        return new EmfStoreDocument(this, project, address, root, options.readOnly ?? false);
      });
    } finally {
      project.releaseIfUnused();
    }
  }

  /**
   * Open: shows a document of the newest version, or of the copy that other documents of the project, or changes the
   * server hasn't received, already use. A project's own address opens its document if it has one only (EDOC-102).
   */
  async open(uri: string, options: EDocumentOptions = {}): Promise<EDocument> {
    const address = this.address(uri);
    const project = await this.projectAt(address);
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
    const project = await this.projectAt(address);
    try {
      return project.folders.documents().map(({ path }) => formatAddress({ ...address, path }));
    } finally {
      project.releaseIfUnused();
    }
  }

  /**
   * Whether any project has saved changes that the server hasn't received, open or not. They are kept in memory only,
   * so an app should warn before its page closes.
   */
  async hasPending(): Promise<boolean> {
    const projects = await Promise.allSettled(this.#projects.values());
    return projects.some((each) => each.status === "fulfilled" && each.value.hasPending);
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

  /** @internal The project's copy, loaded unless it is in use. */
  async projectAt(address: EmfStoreAddress): Promise<EmfStoreProject> {
    const key = `${address.server}/${address.project}`;
    for (;;) {
      let loading = this.#projects.get(key);
      if (loading === undefined) {
        loading = this.#load(address, () => this.#projects.delete(key));
        this.#projects.set(key, loading);
      }
      let project: EmfStoreProject;
      try {
        project = await loading;
      } catch (e) {
        if (this.#projects.get(key) === loading) {
          this.#projects.delete(key);
        }
        throw failure(e, formatAddress(address), address.server, "read", EDocumentError.UNREADABLE);
      }
      if (!project.isReleased) {
        return project;
      }
    }
  }

  async #load(address: EmfStoreAddress, release: () => void): Promise<EmfStoreProject> {
    const client = await this.#options.client(address.server);
    const copy = await client.open(address.project, { packages: [directoryPackage()], revertible: true });
    const name = (await client.projects()).find((each) => each.id === address.project)?.name ?? "";
    return new EmfStoreProject(address.server, copy, name, release);
  }
}
