// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0
// The showcase's engines: XMI for the browser's private storage, folders and files the user picks, and Vellum and
// EMFStore for the desktop showcase's demo servers (05-browser.md).
import { URI } from "@emf-sapwood/core";
import { OPFSURIHandler } from "@emf-sapwood/storage";
import {
  EDocumentEngines,
  XmiDocumentEngine,
  type EDocument,
  type EDocumentDiagnostic,
} from "@humanfactor/bindery-web";
import { EmfStoreSession } from "./emfstore.ts";
import { registerLibrary } from "./model.ts";
import { VellumSessions, type SignIn } from "./vellum.ts";

/** Where the showcase keeps libraries in the browser's private storage. */
export const BROWSER_FOLDER = "opfs:/Showcase/";

/** Asks the user to go ahead despite a warning, such as EDOC-103 before replacing a document. */
export type Confirm = (diagnostic: EDocumentDiagnostic) => Promise<boolean>;

export class Showcase {
  readonly engines = new EDocumentEngines();
  readonly xmi = new XmiDocumentEngine();
  readonly sessions: VellumSessions;
  readonly emfstore: EmfStoreSession;
  readonly #opfs = new OPFSURIHandler();

  private constructor(signIn: SignIn) {
    this.sessions = new VellumSessions(signIn);
    this.engines.register(this.xmi);
    this.engines.register(this.sessions.engine());
    this.emfstore = new EmfStoreSession(signIn);
    this.engines.register(this.emfstore.engine);
  }

  static async start(signIn: SignIn): Promise<Showcase> {
    await registerLibrary();
    return new Showcase(signIn);
  }

  /** The libraries in the browser's private storage. */
  async browserLibraries(): Promise<string[]> {
    const files = await this.#opfs.list(URI.createURI(BROWSER_FOLDER));
    return files.map((uri) => uri.toString()).filter((uri) => uri.endsWith(".library"));
  }

  /** The libraries in a folder the user picked, registered with the XMI engine. */
  async pickedLibraries(folder: FileSystemDirectoryHandle): Promise<string[]> {
    const base = this.xmi.pickFolder(folder);
    const names: string[] = [];
    for await (const [name, handle] of (folder as any).entries() as AsyncIterable<[string, FileSystemHandle]>) {
      if (handle.kind === "file" && name.endsWith(".library")) names.push(name);
    }
    return names.sort().map((name) => base + encodeURIComponent(name));
  }

  /**
   * Opens a document. A partitioned document, such as the desktop's large library, opens with an eviction budget, so
   * it loads its books as they're shown (FS-03), and read-only, since the browser doesn't write partitioned documents
   * yet (05-browser.md); the budget changes nothing for any other document.
   */
  async open(uri: string, confirm: Confirm): Promise<EDocument> {
    return this.engines.getOpen(uri) ?? this.engines.open(uri, { confirm, evictionBudget: 40 });
  }
}
