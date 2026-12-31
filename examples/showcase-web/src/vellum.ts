// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// Bindery's Vellum engine for the browser (05-browser.md, Vellum engine) wired to real Vellum servers with
// @emf-vellum/client: a session per server, signed in once; a workspace per project, with Vellum's offline engine in a
// Web Worker; the server's version events, so open documents show Out of date; and its blob store, for covers.
import {
  connectMergeCoreWorker,
  transportBlobs,
  VellumClient,
  VersionEventStream,
  workspaceFacade,
} from "@emf-vellum/client";
import {
  MemoryContentStore,
  VellumDocumentEngine,
  type VellumContent,
  type VellumWorkspace,
} from "@humanfactor/bindery-web-vellum";

/** The desktop showcase's Vellum demo server (DemoServer.VELLUM), as a vellum: URI's server segment. */
export const DEMO_SERVER = "localhost:47801";

/** Asks the user to sign in to a server; resolves to null if they cancel. */
export type SignIn = (server: string) => Promise<{ user: string; password: string } | null>;

const ENGINE_BUNDLES = ["engine/bootstrap.bundle.js", "engine/jre.bundle.js", "engine/app.bundle.js"];

export class VellumSessions {
  readonly #signIn: SignIn;
  readonly #clients = new Map<string, Promise<VellumClient>>();
  readonly #content = new Map<string, VellumContent>();

  constructor(signIn: SignIn) {
    this.#signIn = signIn;
  }

  static baseUrl(server: string): string {
    return `http://${server}`;
  }

  /** The signed-in client for a server, asking the user to sign in the first time. */
  client(server: string): Promise<VellumClient> {
    let client = this.#clients.get(server);
    if (client === undefined) {
      client = (async () => {
        const credentials = await this.#signIn(server);
        if (credentials === null) throw Object.assign(new Error(`Signing in to ${server} was canceled.`), { name: "AbortError" });
        const opened = VellumClient.open(VellumSessions.baseUrl(server));
        await opened.login(credentials.user, credentials.password);
        return opened;
      })();
      this.#clients.set(server, client);
      client.catch(() => this.#clients.delete(server));
    }
    return client;
  }

  /** Whether the user has signed in to a server in this page. */
  isSignedIn(server: string): boolean {
    return this.#clients.has(server);
  }

  /** The projects on a server. */
  async projects(server: string): Promise<string[]> {
    return (await this.client(server)).projects.listProjects();
  }

  engine(): VellumDocumentEngine {
    return new VellumDocumentEngine({
      workspace: (server, project, branch) => this.#workspace(server, project, branch),
      metamodel: async (server, project) => (await (await this.client(server)).projects.details(project)).metamodel,
      copyMetamodels: {
        get: (server, project) => localStorage.getItem(`bindery.metamodel:${server}/${project}`),
        set: (server, project, nsUri) => {
          const key = `bindery.metamodel:${server}/${project}`;
          if (nsUri === null) localStorage.removeItem(key);
          else localStorage.setItem(key, nsUri);
        },
      },
      branchCopies: {
        get: (server, project) => JSON.parse(localStorage.getItem(`bindery.branches:${server}/${project}`) ?? "null"),
        set: (server, project, copies) =>
          localStorage.setItem(`bindery.branches:${server}/${project}`, JSON.stringify(copies)),
      },
      watch: (server, project, onVersion) => {
        let stream: { close(): void } | null = null;
        let closed = false;
        void this.client(server).then(async (client) => {
          const opened = await VersionEventStream.open(client.realtime, project, {
            onEvent: (event) => onVersion({ branch: event.branch, version: event.version }),
          });
          if (closed) opened.close();
          else stream = opened;
        });
        return { close: () => { closed = true; stream?.close(); } };
      },
      blobs: (server) => {
        const client = this.client(server);
        return {
          putBlob: async (bytes) => transportBlobs((await client).transport).putBlob(bytes),
          getBlob: async (hash) => transportBlobs((await client).transport).getBlob(hash),
        };
      },
      // Content saved but not committed lives as long as the page; an app would keep it in IndexedDB
      // (@emf-vellum/client's IndexedDbBlobCache).
      content: (server, project, branch) => {
        const key = `${server}/${project}@${branch}`;
        let content = this.#content.get(key);
        if (content === undefined) {
          content = { pending: new MemoryContentStore(), cache: new MemoryContentStore() };
          this.#content.set(key, content);
        }
        return content;
      },
    });
  }

  async #workspace(server: string, project: string, branch: string): Promise<VellumWorkspace> {
    const client = await this.client(server);
    const worker = new Worker(new URL(`${import.meta.env.BASE_URL}engine/worker.js`, location.href));
    const rpc = await connectMergeCoreWorker(worker, {
      bundleScripts: ENGINE_BUNDLES.map((path) => new URL(import.meta.env.BASE_URL + path, location.href).href),
      projectId: project,
      branch,
      baseUrl: client.baseUrl(),
      sessionId: client.session(),
      author: "demo",
    });
    // The worker holds the branch's local copy until it ends, so the engine ends it once no document uses it.
    return Object.assign(workspaceFacade(rpc), { close: () => worker.terminate() }) as unknown as VellumWorkspace;
  }
}
