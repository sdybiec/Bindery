// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The EDocument API for browser apps (05-browser.md, WEB-01 and WEB-02): the same actions, names and EDOC codes as the
// Java API, as asynchronous calls.
import type { CommandStack, EditingDomain } from "@emf-sapwood/edit";
import type { EObject, Resource } from "@emf-sapwood/core";
import type { EDocumentAttachments } from "./attachments.ts";
import { EDocumentError, type EDocumentErrorInfo } from "./errors.ts";
import { message } from "./messages.ts";

/** What Close does with unsaved changes (02-engines.md, Closing with unsaved changes). */
export type UnsavedChanges = "save" | "discard";

/** A problem the user is asked about before an action goes ahead (SPI-10), such as EDOC-103. */
export interface EDocumentDiagnostic {
  readonly error: EDocumentErrorInfo;
  readonly values: Readonly<Record<string, unknown>>;
  /** The message from the catalog, filled in. */
  readonly message: string;
}

/** Options every action takes. */
export interface EDocumentOptions {
  /**
   * Asks the user whether to go ahead despite a warning, such as EDOC-103 before replacing a document. Without it the
   * action doesn't go ahead and fails with the warning's code (05-browser.md, Asking the user).
   */
  readonly confirm?: (diagnostic: EDocumentDiagnostic) => Promise<boolean>;
  /** Opens the document read-only: Save fails with EDOC-402. */
  readonly readOnly?: boolean;
  /**
   * For New: the attachments that hold the content of the attachment values in the new model, which New stores with
   * the document (FS-04, API). Save On... sets it to the original document's.
   */
  readonly contentSource?: EDocumentAttachments;
}

/** A failed action (SPI-07): its EDOC code, its values and the catalog's message, filled in. */
export class EDocumentException extends Error {
  readonly error: EDocumentErrorInfo;
  readonly values: Readonly<Record<string, unknown>>;

  constructor(error: EDocumentErrorInfo, values: Readonly<Record<string, unknown>>, options?: { cause?: unknown }) {
    super(message(error, values), options);
    this.name = "EDocumentException";
    this.error = error;
    this.values = values;
  }

  /** The code, such as `EDOC-101`. */
  get code(): string {
    return this.error.code;
  }

  /** The diagnostic the exception carries, as `confirm` is given it. */
  get diagnostic(): EDocumentDiagnostic {
    return { error: this.error, values: this.values, message: this.message };
  }
}

/**
 * An element's sharing state (SH-08), as Java's `EDocumentObjectState`: added since the last commit, unchanged,
 * changed since the last commit, left to resolve by an Update, or not fetched.
 */
export type EDocumentObjectState = "NEW" | "CLEAN" | "CHANGED" | "CONFLICT" | "NOT_LOADED";

/** What a document's listeners hear (SPI-11). */
export interface EDocumentListener {
  saved?(document: EDocument): void;
  /** Unsaved changes appeared, or went away through Save or Undo. */
  dirtyChanged?(document: EDocument): void;
  closed?(document: EDocument): void;
  /** A shared document's server announced a version the document isn't based on, or it caught up again. */
  serverChanged?(document: EDocument): void;
  /**
   * A shared document's element states (SH-08) changed other than by an edit: after Save, Commit, Update, Sync or
   * resolving conflicts. An edit's own change is known from the command stack.
   */
  statesChanged?(document: EDocument): void;
}

/**
 * What a document can hold beyond its model and attachments, which Save On... leaves behind (EDOC-801), as Java's
 * `EDocumentFeature`: so far a shared document's version history.
 */
export type EDocumentFeature = "version history";

/** An open document (SPI-02). */
export interface EDocument {
  readonly uri: string;
  /** The name to show the user: the last segment of the URI without its extension. */
  readonly displayName: string;
  readonly engine: EDocumentEngine;
  readonly rootResource: Resource;
  readonly root: EObject;
  readonly editingDomain: EditingDomain;
  readonly commandStack: CommandStack;
  readonly isOpen: boolean;
  readonly isSaveNeeded: boolean;
  readonly isReadOnly: boolean;
  /** The document's attachment content (FS-04); undefined where the engine doesn't keep content in the browser yet. */
  readonly attachments?: EDocumentAttachments;
  /** What Save On... would leave behind and asks about first (EDOC-801); none when undefined. */
  readonly features?: readonly EDocumentFeature[];
  /**
   * The element's sharing state (SH-08), or null for engines that don't share, such as XMI, and for an object that isn't
   * in the open document.
   */
  objectState(object: EObject): EDocumentObjectState | null;
  save(options?: EDocumentOptions): Promise<void>;
  saveAs(uri: string, options?: EDocumentOptions): Promise<void>;
  /** Save On... onto `target`, this document's engine unless another is given; {@link EDocumentEngines.saveOn} finds it. */
  saveOn(uri: string, options?: EDocumentOptions, target?: EDocumentEngine): Promise<EDocument>;
  close(unsavedChanges?: UnsavedChanges, options?: EDocumentOptions): Promise<void>;
  addListener(listener: EDocumentListener): void;
  removeListener(listener: EDocumentListener): void;
}

/** A storage engine (SPI-01). */
export interface EDocumentEngine {
  /** The short ID, such as `xmi`. */
  readonly id: string;
  /** The name messages use, such as `XMI`. */
  readonly name: string;
  /** The schemes it serves, such as `opfs`. */
  readonly schemes: readonly string[];
  canHandle(uri: string): boolean;
  create(uri: string, root: EObject, options?: EDocumentOptions): Promise<EDocument>;
  open(uri: string, options?: EDocumentOptions): Promise<EDocument>;
}

/** The engines an app uses, found by a URI's scheme (WEB-02), and the documents open through them. */
export class EDocumentEngines {
  readonly #engines: EDocumentEngine[] = [];
  readonly #open = new Map<string, EDocument>();

  register(engine: EDocumentEngine): void {
    this.#engines.push(engine);
  }

  /** The engine that serves `uri`. @throws EDocumentException EDOC-104 when none does */
  engineFor(uri: string): EDocumentEngine {
    const engine = this.#engines.find((each) => each.canHandle(uri));
    if (engine === undefined) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    return engine;
  }

  /** New: stores `root` as a new document at `uri` and opens it. */
  async create(uri: string, root: EObject, options?: EDocumentOptions): Promise<EDocument> {
    this.#notOpen(uri);
    return this.#track(await this.engineFor(uri).create(uri, root, options));
  }

  /** Open. @throws EDocumentException EDOC-105 if this set already has the document open */
  async open(uri: string, options?: EDocumentOptions): Promise<EDocument> {
    this.#notOpen(uri);
    return this.#track(await this.engineFor(uri).open(uri, options));
  }

  /**
   * Save On... (SPI-09): writes a copy of `document` to `uri`, on whichever engine serves it, and opens the copy as its
   * own document. `document` stays open, unchanged.
   */
  async saveOn(document: EDocument, uri: string, options?: EDocumentOptions): Promise<EDocument> {
    this.#notOpen(uri);
    return this.#track(await document.saveOn(uri, options, this.engineFor(uri)));
  }

  /** The open document at `uri`, if any. */
  getOpen(uri: string): EDocument | undefined {
    return this.#open.get(uri);
  }

  #notOpen(uri: string): void {
    if (this.#open.has(uri)) {
      throw new EDocumentException(EDocumentError.ALREADY_OPEN, { uri: displayName(uri) });
    }
  }

  #track(document: EDocument): EDocument {
    let at = document.uri;
    this.#open.set(at, document);
    document.addListener({
      saved: (saved) => {
        if (saved.uri !== at) {
          this.#open.delete(at); // Save As... moved it
          at = saved.uri;
          this.#open.set(at, saved);
        }
      },
      closed: () => this.#open.delete(at),
    });
    return document;
  }
}

/** The scheme of `uri`, without its colon, in lower case. */
/**
 * Asks, through `options.confirm`, before Save On... leaves each of `document`'s features behind on `target`
 * (EDOC-801); without a yes, fails with that warning and nothing is copied.
 */
export async function confirmFeaturesLeftBehind(
  document: EDocument,
  target: EDocumentEngine,
  options: EDocumentOptions,
): Promise<void> {
  for (const feature of document.features ?? []) {
    const warning = new EDocumentException(EDocumentError.FEATURE_NOT_CARRIED, {
      target: target.name,
      feature,
      uri: document.displayName,
    });
    if (options.confirm === undefined || !(await options.confirm(warning.diagnostic))) {
      throw warning;
    }
  }
}

export function scheme(uri: string): string {
  const colon = uri.indexOf(":");
  return colon > 0 ? uri.slice(0, colon).toLowerCase() : "";
}

/** The last segment of `uri`, decoded, without its extension, as Java's `EDocumentNames.displayName`. */
export function displayName(uri: string): string {
  const path = uri.split(/[?#]/, 1)[0];
  const segment = path.slice(path.lastIndexOf("/") + 1);
  if (segment === "" || segment.endsWith(":")) {
    return uri;
  }
  let name = segment;
  try {
    name = decodeURIComponent(segment);
  } catch {
    // keep it as written
  }
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(0, dot) : name;
}
