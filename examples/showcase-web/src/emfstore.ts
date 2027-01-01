// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Connects the EMFStore engine (@humanfactor/bindery-web-emfstore) to the desktop showcase's EMFStore server. Its client
// keeps local copies of the projects in IndexedDB, so libraries opened before open without the server, and saved changes
// wait there for Commit (05-browser.md, Working offline).
import { type EDocument, type EDocumentOptions, EDocumentException } from "@humanfactor/bindery-web";
import { EmfStoreDocumentEngine } from "@humanfactor/bindery-web-emfstore";
import { EmfStoreClient, IndexedDbStorage, ServerError } from "emfstore-web-client";
import type { SignIn } from "./vellum.ts";

/** The desktop showcase's EMFStore demo server (DemoServer.EMFSTORE), as an emfstore: URI's server segment. */
export const EMFSTORE_SERVER = "localhost:47803";

/** The server's interface for browsers (DemoServer.EMFSTORE_WEB_PORT). */
export const EMFSTORE_URL = "https://localhost:47805";

/** Who signed in last. Without a connection, this chooses whose local copies to show, and proves nothing. */
const USER_KEY = `bindery.user:${EMFSTORE_SERVER}`;

/** A project in the list: on the server, on this device, or both. */
export interface EmfStoreProjectEntry {
  readonly uri: string;
  readonly name: string;
  readonly isOnDevice: boolean;
  /** Whether saved changes wait on the device for Commit. */
  readonly hasPending: boolean;
}

export class EmfStoreSession {
  readonly engine: EmfStoreDocumentEngine;
  readonly #client = new EmfStoreClient({ url: EMFSTORE_URL, storage: new IndexedDbStorage() });
  readonly #signIn: SignIn;
  #isSignedIn = false;
  /** The server's projects as last listed, for the user who is signed in. */
  #onServer: readonly { readonly id: string; readonly name: string }[] = [];

  constructor(signIn: SignIn) {
    this.#signIn = signIn;
    this.engine = new EmfStoreDocumentEngine({ client: () => this.#client });
    const known = localStorage.getItem(USER_KEY);
    if (known !== null) this.#client.workAs(known);
  }

  /** Whether the user signed in since the page was loaded, and the session hasn't ended as far as is known. */
  get isSignedIn(): boolean {
    return this.#isSignedIn;
  }

  /** Runs what needs the server, asking the user to sign in first if they haven't, or if their session has ended. */
  async online<T>(action: () => Promise<T>): Promise<T> {
    if (this.#isSignedIn) {
      try {
        return await action();
      } catch (error) {
        const ended = error instanceof EDocumentException ? error.code === "EDOC-501"
          : error instanceof ServerError && error.sessionEnded;
        if (!ended) throw error;
        this.#isSignedIn = false;
      }
    }
    const credentials = await this.#signIn(EMFSTORE_SERVER);
    if (credentials === null) {
      throw Object.assign(new Error(`Signing in to ${EMFSTORE_SERVER} was canceled.`), { name: "AbortError" });
    }
    localStorage.setItem(USER_KEY, await this.#client.logIn(credentials.user, credentials.password));
    this.#isSignedIn = true;
    this.#onServer = [];
    // Otherwise the browser may delete the local copies when the disk is nearly full.
    await navigator.storage?.persist?.();
    return action();
  }

  /** Lists the server's projects again. Unlike `projects`, fails if the server can't be reached. */
  async connect(): Promise<void> {
    await this.online(async () => {
      this.#onServer = await this.#client.projects();
    });
  }

  /** The projects with a local copy, and the server's as it has them now, or had them when it last answered. */
  async projects(): Promise<EmfStoreProjectEntry[]> {
    const found = new Map<string, EmfStoreProjectEntry>();
    if (this.#isSignedIn) {
      try {
        this.#onServer = await this.#client.projects();
      } catch (error) {
        // The action that needs the server next says what is wrong, and asks to sign in again if that is it.
        if (error instanceof ServerError && error.sessionEnded) this.#isSignedIn = false;
      }
    }
    if (this.#client.user !== null) {
      for (const { id, name } of this.#onServer) {
        const uri = `emfstore://${EMFSTORE_SERVER}/${encodeURIComponent(id)}`;
        found.set(uri, { uri, name, isOnDevice: false, hasPending: false });
      }
      for (const { uri, name, hasPending } of await this.engine.localCopies(EMFSTORE_SERVER)) {
        found.set(uri, { uri, name, isOnDevice: true, hasPending });
      }
    }
    return [...found.values()].sort((a, b) => a.name.localeCompare(b.name));
  }

  /** The libraries in a project, from its local copy if there is one. Otherwise this makes one. */
  documents(project: EmfStoreProjectEntry): Promise<string[]> {
    const find = () => this.engine.documents(project.uri);
    return project.isOnDevice ? find() : this.online(find);
  }

  /** Replaces a project's local copy with the server's newest version, and opens a library in it. */
  checkout(uri: string, options: EDocumentOptions): Promise<EDocument> {
    return this.online(() => this.engine.checkout(uri, options));
  }
}
