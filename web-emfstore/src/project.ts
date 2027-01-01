// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The local copy of a project, which its open documents share (09-model-folders.md, DIR-04).
import { EDocumentError, EDocumentException, type EDocumentOptions } from "@humanfactor/bindery-web";
import { type Change, type Conflict, type KeptEdits, ModelChangedError, type Project, ServerError, UnknownModelError } from "emfstore-web-client";
import type { EmfStoreDocument } from "./document.ts";
import { failure, notCarried } from "./errors.ts";
import { EmfStoreFolders } from "./folders.ts";

/** How often Sync starts again because another user committed between its Update and its Commit. */
const MAX_SYNCS = 5;

/** What the user chose for the conflicts, as element IDs. */
export interface Decided {
  readonly theirs: readonly string[];
  readonly mine: readonly string[];
}

/** What the engine gives a copy it loaded. */
export interface EmfStoreProjectOptions {
  readonly server: string;
  readonly copy: Project;
  readonly name: string;
  /** Whether it can only be read, because another window has the local copy. */
  readonly isReadOnly: boolean;
  /** Whether the user who opened it is still the one who is logged in. */
  isSameUser(): boolean;
  /** The version the model of a document has on the server now, as text. */
  newestVersion(document: EmfStoreDocument | undefined): Promise<string>;
  release(closing: Promise<void>): void;
}

/** @internal */
export class EmfStoreProject {
  readonly server: string;
  readonly copy: Project;
  readonly name: string;
  readonly isReadOnly: boolean;
  readonly documents = new Set<EmfStoreDocument>();
  /** The edits as last saved, which the next Commit sends. */
  #saved: KeptEdits;
  #conflicts: readonly Conflict[] = [];
  #decided: Decided = { theirs: [], mine: [] };
  #outOfDate = false;
  #stopFollowing: (() => void) | null = null;
  /** What the pending edits say about each element, until the next edit. */
  #states: Map<string, "NEW" | "CHANGED"> | null = null;
  #busy: Promise<unknown> = Promise.resolve();
  readonly #options: EmfStoreProjectOptions;
  /** The version the server's model has, once it refused the changes because they were made with an older one. */
  #upgradedTo: string | null = null;
  isReleased = false;

  constructor(options: EmfStoreProjectOptions) {
    const { server, copy, name, isReadOnly } = options;
    this.server = server;
    this.copy = copy;
    this.name = name;
    this.isReadOnly = isReadOnly;
    this.#options = options;
    this.#saved = copy.keptEdits();
    copy.onEdit(() => {
      this.#states = null;
    });
  }

  get folders(): EmfStoreFolders {
    return new EmfStoreFolders(this.copy, this.name);
  }

  get isOutOfDate(): boolean {
    return this.#outOfDate;
  }

  get conflicts(): readonly Conflict[] {
    return this.#conflicts;
  }

  /** Whether there are saved changes that the server hasn't received. */
  get hasPending(): boolean {
    return this.#saved.elements.length + this.#saved.deleted.length > 0;
  }

  /** Whether its changes were made with an older model than the project has now, so that they can't be sent. */
  get isUpgraded(): boolean {
    return this.#upgradedTo !== null;
  }

  /** EDOC-206 if the project's model was upgraded and the changes can't be sent. */
  mustTakeChanges(uri: string): void {
    if (this.#upgradedTo !== null) {
      throw notCarried(uri, this.#upgradedTo);
    }
  }

  /** What an exchange with the server failed with. */
  async #failure(e: unknown, uri: string, permission: "read" | "write"): Promise<EDocumentException> {
    if (!(e instanceof ModelChangedError) || e.cause instanceof UnknownModelError) {
      return failure(e, uri, this.server, permission);
    }
    this.#upgradedTo = await this.#options.newestVersion([...this.documents][0]);
    this.documents.forEach((each) => each.becameReadOnly());
    this.#statesChanged();
    return notCarried(uri, this.#upgradedTo, e);
  }

  /** EDOC-501 if another user logged in, who must not send this user's changes. */
  #mustBeSameUser(uri: string): void {
    if (!this.#options.isSameUser()) {
      throw failure(new ServerError(401, "Another user is logged in"), uri, this.server, "write");
    }
  }

  /** Runs one action after the other, so that none sees the copy while another changes it. */
  oneAtATime<T>(action: () => Promise<T>): Promise<T> {
    const result = this.#busy.then(action);
    this.#busy = result.catch(() => undefined);
    return result;
  }

  add(document: EmfStoreDocument): void {
    this.documents.add(document);
    this.#follow();
  }

  #follow(): void {
    if (this.#stopFollowing !== null || this.documents.size === 0) {
      return;
    }
    const stop = this.copy.follow({
      hold: true,
      onWaiting: () => this.setOutOfDate(true),
      // best effort: the next action that reaches the server says what is wrong, or follows again
      onError: (_error, goesOn) => {
        if (!goesOn && this.#stopFollowing === stop) {
          this.#stopFollowing = null;
        }
      },
    });
    this.#stopFollowing = stop;
  }

  /**
   * The last document's end lets go of the copy, unless it is only in memory and has changes that the server hasn't
   * received.
   */
  remove(document: EmfStoreDocument): void {
    this.documents.delete(document);
    this.releaseIfUnused();
  }

  releaseIfUnused(): void {
    if (this.documents.size > 0) {
      return;
    }
    this.#stopFollowing?.();
    this.#stopFollowing = null;
    if ((!this.copy.hasEdits || this.copy.isStored) && !this.isReleased) {
      this.isReleased = true;
      this.#options.release(this.copy.close());
    }
  }

  setOutOfDate(outOfDate: boolean): void {
    if (outOfDate !== this.#outOfDate) {
      this.#outOfDate = outOfDate;
      this.documents.forEach((each) => each.fire("serverChanged"));
    }
  }

  /** The element's state from the pending edits, saved or not. */
  stateOf(id: string): "NEW" | "CHANGED" | "CLEAN" {
    if (this.#states === null) {
      try {
        this.#states = new Map(
          this.copy.keptEdits().elements.map((each) => [each.id, each.isNew === true ? "NEW" : "CHANGED"]),
        );
      } catch {
        return "CHANGED"; // an edit can't be sent as it is, such as a link to an element outside the project; Save says so
      }
    }
    return this.#states.get(id) ?? "CLEAN";
  }

  hasConflict(id: string): boolean {
    return this.#conflicts.some((each) => each.ids.includes(id));
  }

  /** The other open documents with unsaved changes. */
  othersUnsaved(document: EmfStoreDocument | null): EmfStoreDocument[] {
    return [...this.documents].filter((each) => each !== document && each.isSaveNeeded);
  }

  /** EDOC-407 unless the user agrees that the other documents' unsaved changes go the same way. */
  async confirmOthers(document: EmfStoreDocument | null, action: "saved" | "discarded", options: EDocumentOptions): Promise<void> {
    const names = this.othersUnsaved(document).map((each) => each.displayName);
    if (names.length === 0) {
      return;
    }
    const documents = names.length === 1 ? names[0] : `${names.slice(0, -1).join(", ")} and ${names.at(-1)}`;
    const warning = new EDocumentException(EDocumentError.OTHER_UNSAVED_CHANGES, { documents, count: names.length, action });
    if (options.confirm === undefined || !(await options.confirm(warning.diagnostic))) {
      throw warning;
    }
  }

  /** Keeps every edit as saved, in the browser's storage if the app gave one. Sends nothing. */
  async save(uri: string): Promise<void> {
    try {
      const saved = this.copy.keptEdits();
      if (this.copy.isStored) {
        await this.copy.save();
      }
      this.#saved = saved;
    } catch (e) {
      throw failure(e, uri, this.server, "write");
    }
    this.documents.forEach((each) => each.wasSaved());
    this.#statesChanged();
  }

  /** Takes back every edit since the last save. */
  discard(): void {
    this.copy.revertTo(this.#saved);
    this.#states = null;
    this.documents.forEach((each) => each.showAgain(false));
    this.#statesChanged();
  }

  async commit(message: string, uri: string): Promise<void> {
    if (!this.copy.hasEdits) {
      return;
    }
    this.#mustBeSameUser(uri);
    let change: Change | null;
    try {
      ({ change } = await this.copy.commit(message, { onlyNewest: true }));
    } catch (e) {
      if (e instanceof ServerError && e.status === 409) {
        this.setOutOfDate(true);
      }
      throw await this.#failure(e, uri, "write");
    }
    this.#follow();
    // with edits made meanwhile, the copy stays at its version, and what was saved stays what to go back to
    if (change !== null) {
      this.#arrived(change);
    }
  }

  /** Brings in newer versions, or fails with EDOC-702 and changes nothing if there is something to decide. */
  async update(document: EmfStoreDocument, decided?: Decided): Promise<void> {
    this.#mustBeSameUser(document.uri);
    this.#decided = {
      theirs: [...(decided === undefined ? [] : this.#decided.theirs), ...(decided?.theirs ?? [])],
      mine: [...(decided === undefined ? [] : this.#decided.mine), ...(decided?.mine ?? [])],
    };
    let change: Change | null;
    let conflicts: readonly Conflict[];
    try {
      ({ change, conflicts } = await this.copy.update({ ask: true, ...this.#decided }));
    } catch (e) {
      throw await this.#failure(e, document.uri, "read");
    }
    if (change === null && conflicts.length > 0) {
      this.#conflicts = conflicts;
      this.#statesChanged();
      const count = Math.max(1, conflicts.reduce((sum, each) => sum + each.elements.length, 0));
      throw new EDocumentException(EDocumentError.MERGE_NEEDED, { uri: document.displayName, count });
    }
    this.#arrived(change);
  }

  /** Brings a copy that has no edits up to date. */
  async refresh(uri: string): Promise<void> {
    this.#mustBeSameUser(uri);
    try {
      this.#arrived(await this.copy.refresh());
    } catch (e) {
      throw await this.#failure(e, uri, "read");
    }
  }

  async sync(document: EmfStoreDocument, message: string): Promise<void> {
    for (let attempt = 1; ; attempt++) {
      await this.update(document);
      try {
        await this.commit(message, document.uri);
        return;
      } catch (e) {
        if (attempt === MAX_SYNCS || !(e instanceof EDocumentException) || e.code !== EDocumentError.OUT_OF_DATE.code) {
          throw e;
        }
      }
    }
  }

  /** After the copy has the newest version. */
  #arrived(change: Change | null): void {
    this.#saved = this.copy.keptEdits();
    this.#states = null;
    this.#conflicts = [];
    this.#decided = { theirs: [], mine: [] };
    if (change !== null) {
      const { folders } = this;
      for (const document of [...this.documents]) {
        document.showAgain(change.reloaded);
        document.relocate(folders);
      }
    }
    this.setOutOfDate(false);
    this.#follow();
    this.#statesChanged();
  }

  #statesChanged(): void {
    this.documents.forEach((each) => each.fire("statesChanged"));
  }
}
