// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Addresses of EMFStore documents (02-engines.md, EMFStore engine, URIs), as the desktop writes them.

/** The port EMFStore's server listens on by default, which an address leaves out. */
const DEFAULT_PORT = 8080;

/** What an address names: a project on a server, and a document in it. The path is empty for the project itself. */
export interface EmfStoreAddress {
  /** The host, and the port if it isn't 8080. */
  readonly server: string;
  readonly project: string;
  /** The folders and the name of the document. */
  readonly path: readonly string[];
}

/**
 * Reads an address, or returns null if it names no project on a server. `new/` and `local/` addresses are the
 * desktop's: a browser can't create projects, and has no project that isn't shared.
 */
export function parseAddress(uri: string): EmfStoreAddress | null {
  const match = /^emfstore:\/\/([^/?#@:]+)(?::(\d+))?\/([^?#]+)$/i.exec(uri);
  if (match === null) {
    return null;
  }
  const port = match[2] === undefined ? DEFAULT_PORT : Number(match[2]);
  if (port <= 0 || port > 65535) {
    return null;
  }
  let segments: string[];
  try {
    segments = match[3].split("/").map(decodeURIComponent);
  } catch {
    return null;
  }
  const [project, ...path] = segments;
  if (project === "" || (path.length > 0 && (project === "new" || project === "local")) || !path.every(isName)) {
    return null;
  }
  return { server: port === DEFAULT_PORT ? match[1] : `${match[1]}:${port}`, project, path };
}

export function formatAddress({ server, project, path }: EmfStoreAddress): string {
  return `emfstore://${server}/${[project, ...path].map(encodeURIComponent).join("/")}`;
}

/** Whether a folder or document can have this name (09-model-folders.md, Addresses). */
export function isName(name: string): boolean {
  return name !== "" && name !== "." && name !== ".." && !name.includes("/");
}
