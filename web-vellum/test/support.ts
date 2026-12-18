// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Test support for the browser Vellum engine: EMFStore-NG's real engine, transpiled to JavaScript, behind both the
// workspaces and an in-memory Vellum server (@vellum/testkit), with the workspaces built from @vellum/client's own
// parts, as a browser app builds them. Only the network and the worker are replaced: a loopback channel stands for
// the worker, and the in-memory server for the HTTP one.
import { readdirSync } from "node:fs";
import { fileURLToPath } from "node:url";
import {
  createWorkspaceHostEngine,
  DEFAULT_BRANCH,
  loopback,
  MemoryPendingLogStore,
  MemoryWorkspaceStore,
  Realtime,
  serveEngine,
  VellumTransport,
  VersionEventStream,
  WORKSPACE_HOST_MUTATING_METHODS,
  WorkspaceClient,
  workspaceFacade,
  WorkspaceHost,
} from "@vellum/client";
import { type EngineBundle, MemoryRealtimeServer, MemoryVellumServer } from "@vellum/testkit";
import { loadEngineBundle } from "@vellum/testkit/engine";
import { EDocumentEngines, XmiDocumentEngine } from "@humanfactor/bindery-web";
import {
  MemoryContentStore,
  type VellumBlobs,
  type VellumContent,
  VellumDocumentEngine,
  type VellumDocumentEngineOptions,
  type VellumWorkspace,
} from "../src/index.ts";
import { LIBRARY, library, memoryWith } from "../../web/test/fixtures.ts";

export { fixture, LIBRARY, registerLibrary } from "../../web/test/fixtures.ts";

const MERGECORE = fileURLToPath(new URL("../../.emfstore-ng/vellum-engine-mergecore/target/", import.meta.url));

let bundle: EngineBundle | null = null;

/** EMFStore-NG's engine as releng/emfstore-ng-web.sh built it. */
export function engineBundle(): EngineBundle {
  if (bundle === null) {
    const dir = readdirSync(MERGECORE).find((name) => /^vellum-engine-mergecore-[0-9.]+$/.test(name));
    if (dir === undefined) {
      throw new Error(`No engine bundle in ${MERGECORE}: run releng/emfstore-ng-web.sh first`);
    }
    bundle = loadEngineBundle(MERGECORE + dir) as EngineBundle;
  }
  return bundle;
}

/** An in-memory Vellum server on the real engine. */
export function newServer(): MemoryVellumServer {
  return new MemoryVellumServer({ engine: engineBundle(), conformance: "record" });
}

let tokens = 0;

/**
 * One user's browser: its durable workspace storage, kept per server and project, so a workspace opened again finds
 * what the last one saved, as a browser's IndexedDB does across reloads.
 */
export class Browser {
  readonly #storage = new Map<string, { store: MemoryWorkspaceStore; pendingLog: MemoryPendingLogStore }>();
  /** Attachment content kept per server and project, as a browser's IndexedDB keeps it across reloads. */
  readonly #content = new Map<string, VellumContent>();
  readonly servers: ReadonlyMap<string, MemoryVellumServer>;
  readonly author: string;

  constructor(servers: ReadonlyMap<string, MemoryVellumServer>, author = "ana") {
    this.servers = servers;
    this.author = author;
  }

  workspace(server: string, project: string): VellumWorkspace {
    const backend = this.servers.get(server);
    if (backend === undefined) {
      throw Object.assign(new Error(`${server} can't be reached`), { name: "NetworkError" });
    }
    const key = `${server}/${project}`;
    let durable = this.#storage.get(key);
    if (durable === undefined) {
      durable = { store: new MemoryWorkspaceStore(), pendingLog: new MemoryPendingLogStore() };
      this.#storage.set(key, durable);
    }
    const host = new WorkspaceHost({
      bundle: engineBundle(),
      store: durable.store,
      pendingLog: durable.pendingLog,
      endpoint: backend,
      projectId: project,
      branch: DEFAULT_BRANCH,
      author: this.author,
      newCommitToken: () => `token-${++tokens}`,
    } as never);
    const [main, worker] = loopback();
    serveEngine(worker, createWorkspaceHostEngine(host), {
      mutatingMethods: WORKSPACE_HOST_MUTATING_METHODS,
      workspaceId: project,
    });
    return workspaceFacade(new WorkspaceClient(main)) as unknown as VellumWorkspace;
  }

  /**
   * Version events for a server's projects, through @vellum/client's own Realtime and VersionEventStream, over the
   * testkit's in-memory realtime server: only the stream ticket's HTTP call is answered here.
   */
  watch(realtime: MemoryRealtimeServer, project: string, onVersion: (event: { branch: string; version: string }) => void) {
    const transport = new VellumTransport({
      baseUrl: "https://vellum.example",
      fetch: async () => new Response(JSON.stringify({ ticket: `ticket-${++tokens}`, expiresInSeconds: 60 }), {
        status: 200,
        headers: { "content-type": "application/json" },
      }),
    });
    const client = new Realtime(transport, realtime.factoriesFor(this.author));
    return VersionEventStream.open(client, project, { onEvent: onVersion });
  }

  /** This browser's durable attachment content for a project. */
  content(server: string, project: string): VellumContent {
    const key = `${server}/${project}`;
    let content = this.#content.get(key);
    if (content === undefined) {
      content = { pending: new MemoryContentStore(), cache: new MemoryContentStore() };
      this.#content.set(key, content);
    }
    return content;
  }

  /**
   * The engines this browser's app registers: XMI in memory, with the library fixture and its attachment content, and
   * Vellum. With `blobs`, Vellum documents have attachment content: `true` for the servers' own blob stores, or a
   * function giving a server's.
   */
  async engines(
    options: {
      metamodel?: string | null;
      realtime?: MemoryRealtimeServer;
      blobs?: boolean | ((server: string) => VellumBlobs);
      vellum?: Partial<VellumDocumentEngineOptions>;
    } = {},
  ) {
    const memory = await memoryWith(library());
    const blobs = options.blobs === true
      ? (server: string) => this.servers.get(server)!.blobs
      : options.blobs === false || options.blobs === undefined
      ? undefined
      : options.blobs;
    const xmi = new XmiDocumentEngine({ memory });
    const vellum = new VellumDocumentEngine({
      workspace: (server, project) => this.workspace(server, project),
      metamodel: () => (options.metamodel === undefined ? LIBRARY : options.metamodel),
      watch: options.realtime === undefined ? undefined : (_server, project, onVersion) => this.watch(options.realtime!, project, onVersion),
      blobs,
      content: blobs === undefined ? undefined : (server, project) => this.content(server, project),
      ...options.vellum,
    });
    const engines = new EDocumentEngines();
    engines.register(xmi);
    engines.register(vellum);
    return { memory, xmi, vellum, engines };
  }
}

/** What the server does after a commit: announces the project's new head on its version-event stream. */
export function announce(realtime: MemoryRealtimeServer, server: MemoryVellumServer, project: string): void {
  realtime.publishVersion({ projectId: project, branch: DEFAULT_BRANCH, version: server.head(project) });
}

/** Lets the stream mint its ticket and connect, and the document look at its base version. */
export async function settle(): Promise<void> {
  for (let i = 0; i < 10; i++) {
    await new Promise((resolve) => setTimeout(resolve, 0));
  }
}
