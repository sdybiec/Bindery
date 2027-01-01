// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// The local copy of a project, which its open documents share (09-model-folders.md, DIR-04).
import { type EPackage, formatVersion, versionOf } from "@emf-sapwood/core";
import {
  displayName,
  EDocumentError,
  type EDocumentErrorInfo,
  EDocumentException,
  type EDocumentOptions,
} from "@humanfactor/bindery-web";
import {
  type Change,
  type Conflict,
  type EmfStoreClient,
  type KeptEdits,
  ModelChangedError,
  type Project,
  ServerError,
  UnknownModelError,
} from "emfstore-web-client";
import type { EmfStoreDocument } from "./document.ts";
import { failure } from "./errors.ts";
import { directoryPackage, EmfStoreFolders } from "./folders.ts";

/** How often Sync starts again because another user committed between its Update and its Commit. */
const MAX_SYNCS = 5;

/** How long after the session ended to ask the server again whether the user has signed in, in milliseconds. */
const SIGN_IN_WAIT = 30_000;

/** What the user chose for the conflicts, as element IDs. */
export interface Decided {
  readonly theirs: readonly string[];
  readonly mine: readonly string[];
}

/** @internal */
export class EmfStoreProject {
  readonly server: string;
  readonly copy: Project;
  name: string;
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
  readonly #client: EmfStoreClient;
  /** Whose copy it is: the client may have another user by now. */
  readonly #user: string | null;
  readonly #release: (closed: Promise<void>) => void;
  /** The actions that need the copy though no document may use it yet. */
  #users = 0;
  /** What waits for the last of them to end. */
  readonly #whenLeft: (() => void)[] = [];
  /** Ends once the copy is let go, so that it can be opened again, also by another tab. Null before. */
  closed: Promise<void> | null = null;
  /** Whether the device may have unsaved edits: a Commit that failed stored what it sent, with edits made meanwhile. */
  #mayHaveStoredMore = false;
  /** Whether out-of-date notices wait for the user to sign in again. */
  #waitsForSignIn = false;

  /** The version of its model that the project has on the server now, which the copy's edits can't move to, or null. */
  #upgradedTo: string | null = null;

  /** @param release called when nothing uses the copy any more, with the end of letting it go */
  constructor(
    server: string,
    client: EmfStoreClient,
    copy: Project,
    name: string,
    release: (closed: Promise<void>) => void,
  ) {
    this.server = server;
    this.#client = client;
    this.#user = client.user;
    this.copy = copy;
    this.name = name;
    this.#saved = copy.keptEdits();
    this.#release = release;
    copy.onEdit(() => {
      this.#states = null;
    });
  }

  get folders(): EmfStoreFolders {
    return new EmfStoreFolders(this.copy, this.name);
  }

  /** Whether the project's model was upgraded on the server while the copy has edits made with the older version. */
  get isUpgradeNeeded(): boolean {
    return this.#upgradedTo !== null;
  }

  /** Fails with EDOC-206 once the server can't take the copy's edits any more. */
  checkCurrent(uri: string): void {
    if (this.#upgradedTo !== null) {
      throw this.#notCarried(uri, this.#upgradedTo);
    }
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

  /** Best effort: when it fails, the next action that reaches the server says what is wrong. */
  #follow(): void {
    if (this.#stopFollowing !== null) {
      return;
    }
    let again: ReturnType<typeof setTimeout> | undefined;
    const stop = this.copy.follow({
      hold: true,
      onWaiting: () => this.setOutOfDate(true),
      onError: (e, goesOn) => {
        if (!goesOn && e instanceof ServerError && e.sessionEnded) {
          this.#waitsForSignIn = true;
          again = setTimeout(() => this.#followAgain(), SIGN_IN_WAIT);
        }
      },
    });
    this.#stopFollowing = () => {
      clearTimeout(again);
      stop();
      this.#stopFollowing = null;
      this.#waitsForSignIn = false;
    };
  }

  #followAgain(): void {
    this.#stopFollowing?.();
    this.#follow();
  }

  /** After the server answered: notices that ended with the session go on. */
  #isSignedIn(): void {
    if (this.#waitsForSignIn) {
      this.#followAgain();
    }
  }

  /** Keeps the copy until as many calls of `leave`, though no document uses it. */
  enter(): void {
    this.#users++;
  }

  leave(): void {
    this.#users--;
    this.#releaseIfUnused();
    if (this.#users === 0) {
      this.#whenLeft.splice(0).forEach((each) => each());
    }
  }

  /** Waits until no action needs the copy. Documents may still be open. */
  async left(): Promise<void> {
    while (this.#users > 0) {
      await new Promise<void>((resolve) => this.#whenLeft.push(resolve));
    }
  }

  /** Lets go of the copy, with its edits. Only while nothing uses it. */
  drop(): void {
    if (this.closed === null) {
      this.closed = this.copy.close();
      this.#release(this.closed);
    }
  }

  remove(document: EmfStoreDocument): void {
    this.documents.delete(document);
    this.#releaseIfUnused();
  }

  /** Lets go of the copy, unless it is only in memory and has changes that the server hasn't received. */
  #releaseIfUnused(): void {
    if (this.documents.size > 0) {
      return;
    }
    this.#stopFollowing?.();
    if (this.#users === 0 && (this.copy.isStored || !this.copy.hasEdits)) {
      this.drop();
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

  /**
   * Keeps every edit as saved, on the device if the client has a storage. Sends nothing. If it fails, the documents
   * still have unsaved changes (EDOC-401), as they do with edits made meanwhile.
   */
  async save(uri: string): Promise<void> {
    const edits = this.#edits(uri);
    const documents = [...this.documents];
    documents.forEach((each) => each.isBeingSaved());
    await this.#store(uri);
    this.#saved = edits;
    documents.forEach((each) => each.wasSaved());
    this.#statesChanged();
  }

  #edits(uri: string): KeptEdits {
    try {
      return this.copy.keptEdits();
    } catch (e) {
      throw failure(e, uri, this.server, "write");
    }
  }

  /** Stores the edits as they are at this moment. */
  async #store(uri: string): Promise<void> {
    if (this.copy.isStored) {
      try {
        await this.copy.save();
      } catch (e) {
        throw failure(e, uri, this.server, "write");
      }
    }
  }

  /** Makes a change and saves it with all others. If that fails, everything is as before, except the undo histories. */
  async change(uri: string, edit: () => void): Promise<void> {
    const before = this.#edits(uri);
    const unsaved = new Set(this.othersUnsaved(null));
    try {
      edit();
      await this.save(uri);
    } catch (e) {
      this.#revertTo(before, unsaved);
      this.#statesChanged();
      throw e;
    }
  }

  /** Takes back every edit since the last save, in memory. */
  takeBack(): void {
    this.#revertTo(this.#saved);
  }

  #revertTo(edits: KeptEdits, unsaved: ReadonlySet<EmfStoreDocument> = new Set()): void {
    this.copy.revertTo(edits);
    this.#states = null;
    [...this.documents].forEach((each) => each.showAgain(false, unsaved.has(each)));
  }

  /** Takes back every edit since the last save. */
  async discard(uri: string): Promise<void> {
    this.takeBack();
    this.#statesChanged();
    if (this.#mayHaveStoredMore) {
      await this.#store(uri);
      this.#mayHaveStoredMore = false;
    }
  }

  /** Brings a copy without edits up to date, as another user may have added a document or renamed the project. */
  async refresh(uri: string): Promise<void> {
    try {
      const change = await this.copy.refresh();
      this.name = (await this.#client.projects()).find((each) => each.id === this.copy.id)?.name ?? this.name;
      this.#arrived(change);
    } catch (e) {
      throw await this.#failure(e, uri, "read", EDocumentError.UNREADABLE);
    }
  }

  /** The exception for a failed exchange with the server. Another user can't send this one's changes (EDOC-501). */
  async #failure(
    e: unknown,
    uri: string,
    permission: "read" | "write",
    otherwise?: EDocumentErrorInfo,
  ): Promise<EDocumentException> {
    if (this.#client.user !== this.#user) {
      const values = { uri: displayName(uri), server: this.server };
      return new EDocumentException(EDocumentError.SIGN_IN_NEEDED, values, { cause: e });
    }
    // an upgraded project has new checksums too, which the server may notice first
    const isOtherModel = e instanceof ModelChangedError;
    if (this.copy.hasEdits && (isOtherModel || (e instanceof ServerError && e.status === 410))) {
      let upgradedTo: string | null;
      try {
        upgradedTo = await this.#newerModel(isOtherModel);
      } catch (why) {
        return failure(isOtherModel ? why : e, uri, this.server, "read", EDocumentError.UNREADABLE);
      }
      if (upgradedTo !== null) {
        await this.#upgraded(upgradedTo, uri);
        return this.#notCarried(uri, upgradedTo, e);
      }
    }
    return failure(e, uri, this.server, permission, otherwise);
  }

  #notCarried(uri: string, to: string, cause?: unknown): EDocumentException {
    const detail = "changes can't be moved to a new version in the browser";
    return new EDocumentException(EDocumentError.CHANGES_NOT_CARRIED, { uri: displayName(uri), to, detail }, { cause });
  }

  /**
   * The version of the model that the project has on the server, if it is another than the copy's, or null.
   *
   * @param isKnown whether the server said that it is another, which then needs no proof
   */
  async #newerModel(isKnown: boolean): Promise<string | null> {
    const mine = packagesOf(this.copy);
    let theirs: readonly string[];
    try {
      const now = await this.#client.open(this.copy.id, { packages: [directoryPackage()], stored: false });
      theirs = packagesOf(now);
      await now.close();
    } catch (e) {
      if (!(e instanceof UnknownModelError)) {
        throw e;
      }
      theirs = e.packages;
    }
    const left = new Set(mine.filter((each) => !theirs.includes(each)).map((each) => versionOf(each)?.family));
    const added = theirs.filter((each) => !mine.includes(each));
    for (const each of added) {
      const version = versionOf(each);
      if (version !== null && left.has(version.family)) {
        return formatVersion(version.version);
      }
    }
    return isKnown ? added[0] ?? "the server's" : null;
  }

  /** From now on the documents are read-only. What was edited while the server answered is saved with the rest. */
  async #upgraded(to: string, uri: string): Promise<void> {
    this.#upgradedTo = to;
    this.documents.forEach((each) => each.becomesReadOnly());
    try {
      await this.save(uri);
    } catch {
      return; // the changes stay unsaved, and Close asks about them
    }
    this.documents.forEach((each) => each.showAgain(false));
  }

  async commit(message: string, uri: string): Promise<void> {
    let change: Change | null;
    try {
      ({ change } = await this.copy.commit(message, { onlyNewest: true }));
    } catch (e) {
      this.#mayHaveStoredMore = this.copy.isStored;
      if (e instanceof ServerError && e.status === 409) {
        this.setOutOfDate(true);
      }
      throw await this.#failure(e, uri, "write");
    }
    this.#isSignedIn();
    // with edits made meanwhile, the copy stays at its version, and what was saved stays what to go back to
    if (change !== null) {
      this.#arrived(change);
    }
  }

  /** Brings in newer versions, or fails with EDOC-702 and changes nothing if there is something to decide. */
  async update(document: EmfStoreDocument, decided?: Decided): Promise<void> {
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
    this.#isSignedIn();
    if (change === null && conflicts.length > 0) {
      this.#conflicts = conflicts;
      this.#statesChanged();
      const count = Math.max(1, conflicts.reduce((sum, each) => sum + each.elements.length, 0));
      throw new EDocumentException(EDocumentError.MERGE_NEEDED, { uri: document.displayName, count });
    }
    this.#arrived(change);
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
    this.#mayHaveStoredMore = false;
    if (change !== null) {
      const { folders } = this;
      for (const document of [...this.documents]) {
        document.showAgain(change.reloaded);
        document.relocate(folders);
      }
    }
    this.setOutOfDate(false);
    this.#statesChanged();
  }

  #statesChanged(): void {
    this.documents.forEach((each) => each.fire("statesChanged"));
  }
}

/** The namespace URIs of the outermost packages whose classes a project uses. */
function packagesOf({ resource }: Project): string[] {
  const found = new Set<string>();
  for (const root of resource.contents.toArray()) {
    for (const element of [root, ...root.eAllContents()]) {
      let ePackage = element.eClass().ePackage;
      for (let outer = ePackage?.eContainer(); outer != null; outer = ePackage.eContainer()) {
        ePackage = outer as EPackage;
      }
      if (ePackage?.nsURI != null) {
        found.add(ePackage.nsURI);
      }
    }
  }
  return [...found];
}
