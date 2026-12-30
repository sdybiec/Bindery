// Copyright (c) 2026 Bindery contributors.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// https://www.eclipse.org/legal/epl-2.0/
//
// SPDX-License-Identifier: EPL-2.0

// Bindery's Vellum engine for browser apps (05-browser.md, Vellum engine): the EDocument API of
// @humanfactor/bindery-web over a Vellum workspace, through @emf-vellum/sapwood's binding (Vellum ADR 0022).
import { create, type EObject, type EPackage, globalRegistry, type Resource, ResourceSet, versionOf } from "@emf-sapwood/core";
import { type CommandStack, EditingDomain } from "@emf-sapwood/edit";
import {
  confirmFeaturesLeftBehind,
  displayName,
  type EDocument,
  type EDocumentAttachments,
  type EDocumentAttachmentsRemoved,
  type EDocumentBranches,
  type EDocumentCommit,
  type EDocumentEngine,
  EDocumentError,
  type EDocumentErrorInfo,
  type EDocumentFeature,
  EDocumentException,
  type EDocumentHistory,
  type EDocumentKeyDifference, type EDocumentKeySettingsProvider,
  type EDocumentListener,
  type EDocumentObjectState,
  type EDocumentOptions,
  scheme,
  type UnsavedChanges,
} from "@humanfactor/bindery-web";
import { type BindableWorkspace, idOf, projectOf, SapwoodBinding } from "@emf-vellum/sapwood";
import {
  type AttachmentsHost,
  MemoryContentStore,
  namedDigests,
  VellumAttachments,
  type VellumBlobs,
  type VellumContent,
} from "./attachments.ts";

import { conflictFeatures, type VellumConflictFeature } from "./conflict-values.ts";
import { type KeyResolution, type KeyValues, type VellumKeyConflict, VellumKeys } from "./keys.ts";
import { onModel, VellumHistory, type VellumHistorySource } from "./history.ts";
export type { VellumConflictFeature } from "./conflict-values.ts";
export { type KeyResolution, type KeyValues, type VellumKeyConflict, withoutKeys } from "./keys.ts";
export { type VellumHistorySource, type VellumVersionRow, VellumPastDocument } from "./history.ts";
export { MemoryContentStore, VellumAttachments, type VellumBlobs, type VellumContent, type VellumContentStore } from "./attachments.ts";

/**
 * The Vellum workspace a document works through: `WorkspaceFacade` from `@emf-vellum/client` has these. Kept structural, as
 * `@emf-vellum/sapwood`'s `BindableWorkspace` is, so this package doesn't load the client itself.
 */
export interface VellumWorkspace extends BindableWorkspace {
  /**
   * Resumes the local copy, or, when there is none, starts a local-only one from `initialBase` (as `version`); with no
   * `initialBase` and no local copy it fails.
   */
  open(initialBase?: unknown, initialVersion?: string): Promise<void>;
  checkout(): Promise<void>;
  /** Drops the local copy and its pending operations. */
  forget(): Promise<void>;
  baseVersion(): Promise<string>;
  /** What an Update would do, without doing it. Open asks it whether a local copy is from before a model upgrade. */
  previewUpdate?(policy: string): Promise<{ status: string; reloaded?: boolean }>;
  /** The operations the server hasn't received, in Vellum's wire form. */
  pending(): Promise<unknown[]>;
  /**
   * Shares `initial` as the project's first version. `options.metamodel` records the namespace URI of the project's
   * metamodel, which a later Open reads the project against (EDOC-201).
   */
  share(initial: unknown, message?: string, options?: { metamodel?: string }): Promise<{ version: string }>;
  conflicts(): Promise<readonly Conflicting[]>;
  resolve(policy: string, options: { withChanges: true }): Promise<{ status: string; changes?: unknown }>;
  /**
   * Resolves the conflicts element by element: the server's side of each conflict whose local edits write one of
   * `theirs` (element IDs), the local side of the rest.
   */
  resolveKeepingTheirs(theirs: readonly string[], options: { withChanges: true }): Promise<{ status: string; changes?: unknown }>;
  /** The project's branches (ON-06). A workspace without this and the next three has documents without `branches`. */
  branches?(): Promise<readonly { name: string }[]>;
  /** Creates a branch that starts at version `from`, or at the workspace's base version. */
  createBranch?(name: string, from?: string): Promise<unknown>;
  /**
   * Merges what `branch` did since the two last met into the pending operations, and commits nothing. `ABORTED`, with
   * the conflicts, has changed nothing. `keepingTheirs` names the elements of conflicts to settle for `branch`.
   */
  mergeBranch?(branch: string, options?: { policy?: string; keepingTheirs?: readonly string[] }): Promise<{
    status: string;
    conflicts?: readonly Conflicting[];
  }>;
  /** The version of another branch that the pending operations merge, or null. */
  mergedFrom?(): Promise<string | null>;
  /**
   * Lets go of the workspace, by ending its worker, say. `WorkspaceFacade` has no such method, so the app adds one. The
   * engine calls it once no document uses the workspace: a worker holds its project's branch until it ends, and a
   * document that comes back to the branch needs another.
   */
  close?(): void | Promise<void>;
}

/** Operations of the two sides that conflict. */
interface Conflicting {
  readonly local: readonly unknown[];
  readonly incoming: readonly unknown[];
}

/** What a browser app gives the engine (05-browser.md, Vellum engine). */
export interface VellumDocumentEngineOptions {
  /**
   * A new, unopened workspace for a project on a server, as the app builds one with `@emf-vellum/client`: its durable
   * store (IndexedDB in a browser), its connection to the server, and its engine worker. The engine checks it out or
   * shares it. Called once for each document it opens or creates, and each time a document switches to another branch.
   * `branch` is the branch to work on (its `branch`), which matters when the app gives `branchCopies`.
   */
  workspace(server: string, project: string, branch: string): VellumWorkspace | Promise<VellumWorkspace>;
  /**
   * The namespace URI of the metamodel the server records for a project, as `@emf-vellum/client`'s
   * `projects.details(project).metamodel` gives it, or null when it records none. Open reads the project against the
   * package registered under it in Sapwood's global registry (EDOC-201).
   */
  metamodel(server: string, project: string): string | null | Promise<string | null>;
  /** The merge policy Update and Sync use: `AbortOnHardConflict` by default, so a conflict is the user's (SH-09). */
  readonly policy?: string;
  /**
   * Watches a project's version events, as `@emf-vellum/client`'s `VersionEventStream` delivers them, calling `onVersion`
   * for each, until the returned watch is closed. Without it, documents aren't told of other users' commits.
   */
  watch?(server: string, project: string, onVersion: (event: VersionAnnouncement) => void): VellumWatch;
  /** The branch documents open on, unless `branch` in the options of one says another: `trunk` unless set. */
  readonly branch?: string;
  /**
   * Gives documents `branches` (ON-06). The app then builds each workspace on the branch `workspace` is given, so that
   * each branch has a local copy of its own, and keeps here, as long as its workspaces, what the engine records of them.
   */
  readonly branchCopies?: VellumBranchCopies;
  /**
   * A server's version history (ON-06), as an app builds it from `@emf-vellum/client`'s `HistoryGateway` and repository
   * endpoint. With it, shared documents have a `history`; without it, theirs is undefined.
   */
  history?(server: string): VellumHistorySource;
  /**
   * A server's blob store, as `@emf-vellum/client`'s `transportBlobs` gives it. With it, documents have attachment content
   * (SH-05); without it, attachment values travel without their content and `attachments` is undefined.
   */
  blobs?(server: string): VellumBlobs;
  /**
   * Where a project's attachment content waits on the device, as `@emf-vellum/client`'s `IndexedDbBlobCache` keeps it:
   * `pending` for content the server hasn't received, `cache` for content it has. Without it the engine keeps content
   * in memory, and content saved but not committed is lost when the page goes. With `branchCopies`, each `branch` needs a
   * `pending` of its own, as its uncommitted changes are its own; one `cache` does for the project.
   */
  content?(server: string, project: string, branch: string): VellumContent | Promise<VellumContent>;
  /**
   * Whether Open checks a model out when there is no local copy: `true` unless set. With it off, Open of a model with
   * no local copy fails with EDOC-108, and `checkout` checks it out. {@link VellumOptions} sets it for one call.
   */
  readonly checkoutOnOpen?: boolean;
  /**
   * Whether New shares the new project: `true` unless set. With it off, New makes a project that exists only in the
   * local workspace, and `share` publishes it. {@link VellumOptions} sets it for one call.
   */
  readonly shareOnNew?: boolean;
  /**
   * Where the engine keeps the metamodel of each project that exists only locally, so Open finds it without the
   * server. In memory unless given, so a local-only project then reopens only until the page is reloaded.
   */
  readonly localMetamodels?: VellumLocalMetamodels;
  /**
   * Where the engine records the metamodel each local copy of a shared project was made with, so Open notices that the
   * project was upgraded on the server since, reads a copy with uncommitted changes with its own metamodel, and opens
   * copies without the server. An app keeps it as long as its workspaces (in IndexedDB or `localStorage`, say), in
   * another place than `localMetamodels`. In memory unless given.
   */
  readonly copyMetamodels?: VellumLocalMetamodels;
  /**
   * Makes key policies stricter than the models say, or gives keys to a reference that has none (SH-10), for every
   * document; `keySettings` in the options of one Open or New replaces it.
   */
  readonly keySettings?: EDocumentKeySettingsProvider;
}

/** Metamodel namespace URIs, by server and project. */
export interface VellumLocalMetamodels {
  get(server: string, project: string): string | null | undefined | Promise<string | null | undefined>;
  set(server: string, project: string, nsUri: string | null): void | Promise<void>;
}

/** What the engine records of the local copy of one branch. It is plain data, which `JSON.stringify` keeps. */
export interface VellumBranchCopy {
  /** The namespace URI of the metamodel the copy was made with, or null when that isn't known. */
  readonly metamodel: string | null;
  /**
   * The last merge of another branch: the version merged, and what it wrote, for telling whose the elements of a
   * duplicate key are (SH-10) until it is committed.
   */
  readonly merge?: { readonly version: string; readonly wrote: readonly string[] };
}

/** What the engine records of a project's local copies, by branch, for the app to keep. */
export interface VellumBranchCopies {
  get(server: string, project: string): Copies | null | undefined | Promise<Copies | null | undefined>;
  set(server: string, project: string, copies: Copies): void | Promise<void>;
}

type Copies = Readonly<Record<string, VellumBranchCopy>>;

/**
 * Options for one Vellum Open or New, as the desktop's `OPTION_CHECKOUT_ON_OPEN`, `OPTION_SHARE_ON_NEW` and
 * `OPTION_KEY_SETTINGS`.
 */
export interface VellumOptions extends EDocumentOptions {
  readonly checkoutOnOpen?: boolean;
  readonly shareOnNew?: boolean;
  readonly keySettings?: EDocumentKeySettingsProvider;
}

/** The branch every project starts with. */
const TRUNK = "trunk";

/** The version a local-only project's copy is based on until it's shared. */
const LOCAL_VERSION = "local";

class MemoryLocalMetamodels implements VellumLocalMetamodels {
  readonly #map = new Map<string, string>();
  get(server: string, project: string): string | undefined {
    return this.#map.get(`${server}\u0000${project}`);
  }
  set(server: string, project: string, nsUri: string | null): void {
    if (nsUri === null) this.#map.delete(`${server}\u0000${project}`);
    else this.#map.set(`${server}\u0000${project}`, nsUri);
  }
}

/** A version a server announced for a project's branch. */
export interface VersionAnnouncement {
  readonly branch: string;
  readonly version: string;
}

/** A watch on a project's version events. */
export interface VellumWatch {
  close(): void;
}

/** How Resolve settles a conflict of the last Update or Sync (SH-09): keep mine, or keep theirs. */
export type Resolution = "KEEP_MINE" | "KEEP_THEIRS";

/**
 * An element the last Update or Sync conflicted over (SH-09), as the desktop's `EDocumentConflict`: whether another
 * user deleted it, so that only theirs can be kept, and the elements decided together with it, for which keeping
 * theirs for one keeps theirs for all, and each feature both sides changed, with the value the model has and the
 * server's (empty when another user deleted the element).
 */
export interface VellumConflict {
  readonly element: EObject;
  readonly deleted: boolean;
  readonly linked: readonly EObject[];
  readonly features: readonly VellumConflictFeature[];
}

/** A `vellum://<server>/<project>/<model>` URI's parts (02-engines.md, Vellum engine, URIs). */
export interface VellumAddress {
  readonly server: string;
  readonly project: string;
}

/** Where a document works: its project, and the branch of it. */
export interface VellumPlace extends VellumAddress {
  readonly branch: string;
}

/** @internal What Open found, for a document to show. */
export interface VellumOpened {
  readonly place: VellumPlace;
  readonly workspace: VellumWorkspace;
  readonly binding: SapwoodBinding;
  readonly pkg: EPackage;
  /** Whether it is a copy from before a model upgrade, for reading only. */
  readonly isUpgradeNeeded: boolean;
}

/** The engine for `vellum:` URIs (05-browser.md, Vellum engine). */
export class VellumDocumentEngine implements EDocumentEngine {
  readonly id = "vellum";
  readonly name = "Vellum";
  readonly schemes: readonly string[] = ["vellum"];
  readonly #options: VellumDocumentEngineOptions;
  readonly #local: VellumLocalMetamodels;
  readonly #copies: VellumLocalMetamodels;
  /** Content kept in memory for each project, when the app gives no stores. */
  readonly #memory = new Map<string, VellumContent>();

  constructor(options: VellumDocumentEngineOptions) {
    this.#options = options;
    this.#local = options.localMetamodels ?? new MemoryLocalMetamodels();
    this.#copies = options.copyMetamodels ?? new MemoryLocalMetamodels();
  }

  canHandle(uri: string): boolean {
    return scheme(uri) === "vellum";
  }

  /** The server and project a URI names. The model segment must be the project ID for now (EDOC-101, EDOC-102). */
  address(uri: string): VellumAddress {
    const match = /^vellum:\/\/([^/?#]+)\/([^/?#]+)\/([^/?#]+)\/?$/i.exec(uri);
    if (match === null) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: "Vellum" });
    }
    const [, server, project, model] = match.map((each) => decode(each));
    if (model !== project) {
      throw new EDocumentException(EDocumentError.NOT_FOUND, { uri: displayName(uri) });
    }
    return { server, project };
  }

  /**
   * New: shares a new project seeded with `root` (EDOC-103 when the server already has the project). With sharing on
   * New off, makes a project that exists only in the local workspace, without the server, asking first (EDOC-103) if
   * a local copy is already there; `share` publishes it.
   */
  async create(uri: string, root: EObject, options: VellumOptions = {}): Promise<EDocument> {
    const place = { ...this.address(uri), branch: this.firstBranch };
    if (options.branch !== undefined && options.branch !== place.branch) {
      throw noBranch(uri, options.branch);
    }
    const { server, project } = place;
    const workspace = await this.workspaceFor(place);
    return closingOnFailure(workspace, async () => {
      const seeded = newResource(uri);
      seeded.contents.add(root);
      const pkg = root.eClass().ePackage!;
      const attachments = await this.attachmentsFor(
        { displayName: displayName(uri), isReadOnly: false, roots: () => [root] },
        place,
        options.contentSource,
      );
      let files: unknown[] = [];
      if (options.shareOnNew ?? this.#options.shareOnNew ?? true) {
        if (attachments !== undefined) {
          try {
            files = await attachments.shareContent([root], options.contentSource === undefined, displayName(uri));
          } catch (e) {
            throw failure(e, uri, server);
          }
        }
        await shareAs(workspace, seeded, uri, server, pkg, files);
        await this.recordCopy(place, pkg);
        return this.#documentOf(uri, await this.#bind(uri, place, workspace, pkg), options);
      }
      if (await hasLocalCopy(workspace)) {
        await askToReplace(uri, options);
        await workspace.forget();
        await this.#forgetCopy(place);
      }
      if (attachments !== undefined) {
        files = await attachments.keepLocally([root], options.contentSource === undefined, displayName(uri));
      }
      try {
        await workspace.open({ elements: [...projectOf(seeded).elements, ...files] }, LOCAL_VERSION);
      } catch (e) {
        throw failure(e, uri, server);
      }
      await this.#local.set(server, project, pkg.nsURI);
      return this.#documentOf(uri, await this.#bind(uri, place, workspace, pkg), options);
    });
  }

  /**
   * Open: resumes the workspace's local copy with its saved changes pending, or checks the project out. With
   * checking out on Open off, a model with no local copy fails with EDOC-108. A local-only project opens without the
   * server.
   *
   * A local copy from before the project's model was upgraded on the server is never read with the new metamodel
   * (05-browser.md, Model upgrades). Without uncommitted changes it is checked out again; with them, Open asks
   * (EDOC-206), then opens it read-only with its own metamodel.
   *
   * With `branch` in the options, all of this is about that branch and its local copy; EDOC-106 if the project has no
   * such branch (05-browser.md, Branches).
   */
  async open(uri: string, options: VellumOptions = {}): Promise<EDocument> {
    const place = this.#placeOf(uri, options);
    return this.#documentOf(uri, await this.load(uri, place, options), options);
  }

  /** @internal Opens the local copy of a branch, or checks it out, for Open or for a document that switches to it. */
  async load(uri: string, place: VellumPlace, options: VellumOptions): Promise<VellumOpened> {
    const localOnly = await this.isLocalOnly(place.server, place.project);
    if (localOnly && place.branch !== this.firstBranch) {
      throw noBranch(uri, place.branch);
    }
    const workspace = await this.workspaceFor(place);
    return closingOnFailure(workspace, async () => {
      const hasCopy = await hasLocalCopy(workspace);
      if (!hasCopy && !(options.checkoutOnOpen ?? this.#options.checkoutOnOpen ?? true)) {
        throw new EDocumentException(EDocumentError.NO_LOCAL_COPY, { uri: displayName(uri), server: place.server });
      }
      return hasCopy && !localOnly
        ? this.#openCopy(uri, place, workspace, options)
        : this.#checkOut(uri, place, workspace);
    });
  }

  /** The place a URI and the options of a call name. */
  #placeOf(uri: string, options: VellumOptions): VellumPlace {
    const branch = options.branch ?? this.branch;
    if (branch !== this.branch && !this.hasBranches) {
      throw new Error("Opening a branch needs the engine option branchCopies");
    }
    return { ...this.address(uri), branch };
  }

  /** Checks the project out, or resumes a local-only one, and opens it. */
  async #checkOut(uri: string, place: VellumPlace, workspace: VellumWorkspace): Promise<VellumOpened> {
    const { server, project } = place;
    let nsUri = (await this.#local.get(server, project)) ?? null; // a local-only project's, as kept
    if (nsUri === null) {
      try {
        nsUri = await this.#metamodelOf(place);
      } catch (e) {
        throw await branchFailure(e, uri, place, workspace);
      }
    }
    if (nsUri === null && !(await this.#exists(place, workspace))) {
      throw noBranch(uri, place.branch);
    }
    const pkg = installed(uri, nsUri);
    try {
      await workspace.checkout();
    } catch (e) {
      throw await branchFailure(e, uri, place, workspace);
    }
    if (!(await this.isLocalOnly(server, project))) {
      await this.recordCopy(place, pkg);
    }
    return this.#bind(uri, place, workspace, pkg);
  }

  /** Opens the local copy of a shared project, which `workspace` has open. */
  async #openCopy(
    uri: string,
    place: VellumPlace,
    workspace: VellumWorkspace,
    options: VellumOptions,
  ): Promise<VellumOpened> {
    const { server } = place;
    const recorded = await this.#recordedOf(place);
    let current: string | null;
    try {
      current = await this.#metamodelOf(place);
    } catch (e) {
      const failed = failure(e, uri, server);
      if (recorded === null || failed.code !== EDocumentError.SERVER_UNREACHABLE.code) {
        throw failed;
      }
      current = recorded; // the copy opens without the server
    }
    if (current === null) {
      throw notInstalled(uri, null);
    }
    let upgraded: boolean;
    let pending: boolean;
    try {
      upgraded = recorded === null ? await upgradedSince(workspace, this.policy) : recorded !== current;
      pending = await workspace.hasPending();
    } catch (e) {
      throw failure(e, uri, server);
    }
    if (!upgraded) {
      const pkg = installed(uri, current);
      await this.recordCopy(place, pkg);
      return this.#bind(uri, place, workspace, pkg);
    }
    if (!pending) {
      installed(uri, current); // before the copy goes
      try {
        await workspace.forget();
      } catch (e) {
        throw failure(e, uri, server);
      }
      await this.#forgetCopy(place);
      return this.#checkOut(uri, place, workspace);
    }
    if (recorded === null) {
      throw new EDocumentException(EDocumentError.UNREADABLE, {
        uri: displayName(uri),
        detail: "its metamodel was upgraded on the server since your local copy was made, and which version the copy uses" +
          " wasn't recorded; the copy and your changes are kept",
      });
    }
    const pkg = installed(uri, recorded);
    if (options.readOnly !== true) {
      const notCarried = new EDocumentException(EDocumentError.CHANGES_NOT_CARRIED, {
        uri: displayName(uri),
        to: versionText(current),
        detail: "changes can't be moved to a new version in the browser",
      });
      if (options.confirm === undefined || !(await options.confirm(notCarried.diagnostic))) {
        throw notCarried;
      }
    }
    return { ...await this.#bind(uri, place, workspace, pkg), isUpgradeNeeded: true };
  }

  /**
   * The metamodel the server records for a project. Only an upgrade changes it, one branch at a time, so a branch other
   * than the first is asked about by its latest version, where the server and the app say what that is.
   */
  async #metamodelOf({ server, project, branch }: VellumPlace): Promise<string | null> {
    if (branch !== TRUNK && this.hasBranches) {
      const recorded = (await this.historyFor(server)?.history(project, branch))?.at(-1)?.metamodel;
      if (recorded) {
        return recorded;
      }
    }
    return this.#options.metamodel(server, project);
  }

  /** Whether the project has the branch, or nothing says that it hasn't. */
  async #exists({ branch }: VellumPlace, workspace: VellumWorkspace): Promise<boolean> {
    return branch === TRUNK || await hasBranch(branch, workspace) !== false;
  }

  /** The metamodel recorded for a branch's local copy, or null. */
  async #recordedOf({ server, project, branch }: VellumPlace): Promise<string | null> {
    return (await this.copiesOf(server, project))[branch]?.metamodel ??
      (branch === this.branch ? await this.#copies.get(server, project) : null) ?? null;
  }

  /** @internal What is recorded of a project's local copies, by branch. */
  async copiesOf(server: string, project: string): Promise<Copies> {
    return (await this.#options.branchCopies?.get(server, project)) ?? {};
  }

  /** @internal Records the metamodel a shared project's local copy was made with, or that it isn't known. */
  async recordCopy(place: VellumPlace, pkg: EPackage | null): Promise<void> {
    const { server, project, branch } = place;
    const metamodel = pkg?.nsURI ?? null;
    if (branch === this.branch) {
      await this.#copies.set(server, project, metamodel);
    }
    await this.#changeCopy(place, (copy) => ({ ...copy, metamodel }));
  }

  /** Records that a branch's local copy is gone. */
  async #forgetCopy(place: VellumPlace): Promise<void> {
    if (place.branch === this.branch) {
      await this.#copies.set(place.server, place.project, null);
    }
    await this.#changeCopy(place, () => undefined);
  }

  /** @internal Records what the merge that a local copy waits to commit wrote; null once it has none. */
  async recordMerge(place: VellumPlace, merge: VellumBranchCopy["merge"] | null): Promise<void> {
    await this.#changeCopy(place, ({ metamodel }) => merge == null ? { metamodel } : { metamodel, merge });
  }

  async #changeCopy(
    { server, project, branch }: VellumPlace,
    change: (copy: VellumBranchCopy) => VellumBranchCopy | undefined,
  ): Promise<void> {
    if (this.#options.branchCopies === undefined) {
      return;
    }
    const { [branch]: copy, ...others } = await this.copiesOf(server, project);
    const changed = change(copy ?? { metamodel: null });
    await this.#options.branchCopies.set(server, project, changed === undefined ? others : { ...others, [branch]: changed });
  }

  /**
   * Checkout: checks the model out from the server into the local workspace and opens it. A local copy already
   * there is replaced, with its saved changes, after asking (EDOC-103). With `branch` in the options, that is the
   * branch's local copy.
   */
  async checkout(uri: string, options: VellumOptions = {}): Promise<EDocument> {
    const place = this.#placeOf(uri, options);
    const { server, project, branch } = place;
    if (branch !== this.firstBranch && await this.isLocalOnly(server, project)) {
      throw noBranch(uri, branch);
    }
    const workspace = await this.workspaceFor(place);
    return closingOnFailure(workspace, async () => {
      if (await hasLocalCopy(workspace)) {
        await askToReplace(uri, options);
        await workspace.forget();
        await this.#local.set(server, project, null);
        await this.#forgetCopy(place);
      }
      return this.#documentOf(uri, await this.#checkOut(uri, place, workspace), options);
    });
  }

  /** @internal Whether a project exists only in the local workspace, not yet shared. */
  async isLocalOnly(server: string, project: string): Promise<boolean> {
    return (await this.#local.get(server, project)) != null;
  }

  /** @internal Forgets that a project is local-only, once it's shared. */
  async shared(server: string, project: string): Promise<void> {
    await this.#local.set(server, project, null);
  }

  /** A workspace for a branch of a project. */
  async workspaceFor({ server, project, branch }: VellumPlace): Promise<VellumWorkspace> {
    try {
      return await this.#options.workspace(server, project, branch);
    } catch (e) {
      throw failure(e, `vellum://${server}/${project}/${project}`, server);
    }
  }

  /** A document's attachments, when the app gave the engine a blob store (SH-05). */
  async attachmentsFor(
    host: AttachmentsHost,
    place: VellumPlace,
    source?: EDocumentAttachments,
  ): Promise<VellumAttachments | undefined> {
    if (this.#options.blobs === undefined) {
      return undefined;
    }
    return new VellumAttachments(host, this.#options.blobs(place.server), await this.contentFor(place), source);
  }

  /** Where the content of a project's branch waits on the device. */
  async contentFor({ server, project, branch }: VellumPlace): Promise<VellumContent> {
    if (this.#options.content !== undefined) {
      return this.#options.content(server, project, branch);
    }
    const key = `${server}/${project}/${branch}`;
    let content = this.#memory.get(key);
    if (content === undefined) {
      content = { pending: new MemoryContentStore(), cache: new MemoryContentStore() };
      this.#memory.set(key, content);
    }
    return content;
  }

  /** @internal The branch documents open on. */
  get branch(): string {
    return this.#options.branch ?? TRUNK;
  }

  /** @internal The branch a new project is on. */
  get firstBranch(): string {
    return this.hasBranches ? TRUNK : this.branch;
  }

  /** @internal Whether the app keeps a local copy of each branch. */
  get hasBranches(): boolean {
    return this.#options.branchCopies !== undefined;
  }

  /** @internal The history source for `server`, if the app gave one. */
  historyFor(server: string): VellumHistorySource | undefined {
    return this.#options.history?.(server);
  }

  get policy(): string {
    return this.#options.policy ?? "AbortOnHardConflict";
  }

  /** Watches a branch for its document, if the app gave the engine a way to (05-browser.md, Change notification). */
  watch({ server, project, branch }: VellumPlace, onVersion: (version: string) => void): VellumWatch | null {
    if (this.#options.watch === undefined) {
      return null;
    }
    return this.#options.watch(server, project, (event) => {
      if (event.branch === branch) {
        onVersion(event.version);
      }
    });
  }

  /** Fills a resource from what `workspace` holds. */
  async #bind(uri: string, place: VellumPlace, workspace: VellumWorkspace, pkg: EPackage): Promise<VellumOpened> {
    const resource = newResource(uri);
    let binding: SapwoodBinding;
    try {
      binding = await SapwoodBinding.open(resource, pkg, workspace);
    } catch (e) {
      throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail: detailOf(e) }, { cause: e });
    }
    if (resource.contents.size === 0) {
      binding.dispose();
      throw new EDocumentException(EDocumentError.MISSING_ROOT, { uri: displayName(uri) });
    }
    return { place, workspace, binding, pkg, isUpgradeNeeded: false };
  }

  /** The document that shows what was opened. */
  async #documentOf(uri: string, opened: VellumOpened, options: VellumOptions): Promise<VellumDocument> {
    const { server, project } = opened.place;
    const document = new VellumDocument(this, uri, opened, options.readOnly === true || opened.isUpgradeNeeded,
      new VellumKeys(options.keySettings ?? this.#options.keySettings ?? null));
    document.localOnly = await this.isLocalOnly(server, project);
    document.attachments = await this.attachmentsFor(document.attachmentsHost, opened.place, options.contentSource);
    await document.recallMerge();
    await document.loadStates();
    return document;
  }
}

/** A document a Vellum workspace keeps (05-browser.md, Vellum engine). */
export class VellumDocument implements EDocument {
  readonly engine: VellumDocumentEngine;
  #readOnly: boolean;
  /**
   * Whether this is a local copy from before the project's model was upgraded on the server, opened read-only for its
   * uncommitted changes (05-browser.md, Model upgrades).
   */
  isUpgradeNeeded = false;
  /** Whether the project's model was upgraded on the server while the document was open. */
  #upgraded = false;
  #domain: EditingDomain;
  readonly #listeners: EDocumentListener[] = [];
  #pkg: EPackage;
  #uri: string;
  #place: VellumPlace;
  #workspace: VellumWorkspace;
  #binding: SapwoodBinding;
  #open = true;
  #dirty = false;
  #conflicts = 0;
  /** Element states from the workspace's pending operations, by element ID (SH-08). */
  #pendingStates = new Map<string, EDocumentObjectState>();
  /** The elements the last Update or Sync conflicted over, until resolved (SH-09). */
  #conflictIds = new Set<string>();
  /** The branch whose merge the conflicts are of, and what they are; null when they are the last Update's (ON-06). */
  #merging: { readonly branch: string; readonly conflicts: readonly Conflicting[] } | null = null;
  /** The operations the workspace held pending when the states were last read. */
  #pending: readonly unknown[] = [];
  /** The document's key policies and what the user chose to keep (SH-10). */
  readonly #keys: VellumKeys;
  /** Whether an action found duplicate keys, or looked for them, since the last Commit. */
  #keysToDecide = false;
  /** The duplicates to decide, while the model has the changes they were found with. */
  #keyConflicts: { readonly pending: readonly unknown[]; readonly unsaved: number; readonly found: ReturnType<VellumKeys["find"]> } | null = null;
  #watch: VellumWatch | null = null;
  /** The history of the project the document is, made when first asked for. */
  #history: VellumHistory | null = null;
  /** @internal Whether the project exists only in the local workspace, until `share` publishes it. */
  localOnly = false;
  #announced: string | null = null;
  #outOfDate = false;
  /** The document's attachment content (SH-05), when the engine has a blob store. */
  attachments: VellumAttachments | undefined;
  /** @internal What the attachments read of the document. */
  readonly attachmentsHost: AttachmentsHost = ((document: VellumDocument): AttachmentsHost => ({
    get displayName() {
      return document.displayName;
    },
    get isReadOnly() {
      return document.isReadOnly;
    },
    roots: () => (document.isOpen ? document.rootResource.contents.toArray() : []),
    removeUnused: () => document.removeUnusedAttachments(),
  }))(this);

  constructor(
    engine: VellumDocumentEngine,
    uri: string,
    { place, workspace, binding, pkg, isUpgradeNeeded }: VellumOpened,
    readOnly: boolean,
    keys: VellumKeys = new VellumKeys(null),
  ) {
    this.engine = engine;
    this.#uri = uri;
    this.#place = place;
    this.isUpgradeNeeded = isUpgradeNeeded;
    this.#workspace = workspace;
    this.#binding = binding;
    this.#pkg = pkg;
    this.#readOnly = readOnly;
    this.#keys = keys;
    keys.report(binding.resource, pkg);
    this.#domain = this.#domainFor(binding.resource);
    this.#startWatching();
  }

  /** The editing domain over the document's resource; Save As... gives the document a new one. */
  get editingDomain(): EditingDomain {
    return this.#domain;
  }

  get uri(): string {
    return this.#uri;
  }

  get displayName(): string {
    return displayName(this.#uri);
  }

  /** Whether it was opened read-only, or its project's model was upgraded on the server since. */
  get isReadOnly(): boolean {
    return this.#readOnly || this.#upgraded;
  }

  /** The server the document's project is on. */
  get server(): string {
    return this.#place.server;
  }

  /** The project the document is. */
  get project(): string {
    return this.#place.project;
  }

  get rootResource(): Resource {
    return this.#binding.resource;
  }

  get root(): EObject {
    return this.#binding.resource.contents.get(0);
  }

  get commandStack(): CommandStack {
    return this.editingDomain.commandStack;
  }

  get isOpen(): boolean {
    return this.#open;
  }

  get isSaveNeeded(): boolean {
    return this.#open && this.commandStack.isSaveNeeded;
  }

  /**
   * Whether the server announced a version of the project that the document isn't based on, such as another user's
   * commit, and Update or Sync hasn't brought it in yet (05-browser.md, Change notification).
   */
  get isOutOfDate(): boolean {
    return this.#outOfDate;
  }

  /**
   * The elements the last Update, Sync or merge of a branch conflicted over, until they're resolved (SH-09): each
   * element whose changes conflict, whether another user deleted it, and the elements decided together with it. Empty when nothing
   * is waiting to be resolved.
   */
  async conflicts(): Promise<VellumConflict[]> {
    this.#mustBeOpen();
    if (this.#conflicts === 0) {
      return [];
    }
    const clusters = this.#merging?.conflicts ?? await this.#workspace.conflicts();
    const resource = this.#binding.resource;
    const pending = [...await this.#workspace.pending(), ...this.#binding.recorder.peek()];
    // What a merge compares the other branch with was committed on this one, in part or whole: the conflict has it.
    const localOf = (cluster: Conflicting) => {
      const listed = new Set(cluster.local.map((each) => JSON.stringify(each)));
      return this.#merging === null ? pending
        : [...cluster.local, ...pending.filter((each) => !listed.has(JSON.stringify(each)))];
    };
    const find = (id: string) => resource.getEObject(id) ?? null;
    const result: VellumConflict[] = [];
    const seen = new Set<string>();
    for (const cluster of clusters) {
      const ids = [...new Set(elementsOf(cluster.local))].filter((id) => resource.getEObject(id) != null);
      const deleted = new Set(deletedBy(cluster.incoming));
      const objects = ids.map((id) => resource.getEObject(id)!);
      for (const [i, id] of ids.entries()) {
        if (seen.has(id)) {
          continue;
        }
        seen.add(id);
        const gone = deleted.has(id);
        result.push({
          element: objects[i],
          deleted: gone,
          linked: objects.filter((_, j) => j !== i),
          features: gone ? [] : conflictFeatures(objects[i], id, localOf(cluster), cluster.incoming, find),
        });
      }
    }
    return result;
  }

  /** The number of elements the last Update or Sync conflicted over, until they're resolved (SH-09). */
  get conflictCount(): number {
    return this.#conflicts;
  }

  /**
   * The elements that share a business key because of changes the server hasn't received (SH-10), which the user has to
   * decide before the next Commit: none until an Update, Sync, Commit or `resolve` finds some, and then as the model is
   * now, so giving one another key settles it. Empty for a closed or read-only document.
   */
  keyConflicts(): readonly VellumKeyConflict[] {
    return this.#findKeys().map((each) => each.conflict);
  }

  /**
   * What the elements of a duplicate differ in (SH-10), for the user to choose before they are combined: each with the
   * elements to choose from, or `readOnly` where the value of the one kept stays. Empty if they don't differ, can't be
   * combined, or don't share a key any more.
   */
  keyDifferences(conflict: VellumKeyConflict): readonly EDocumentKeyDifference[] {
    return this.#keys.differences(this.#findKeys(), conflict);
  }

  /**
   * Decides elements that share a key (SH-10), each as `choices` says; the rest stay to be decided. Keeping mine or
   * theirs, or combining them, is one command, which can be undone. A set of elements kept with `KEEP_ALL` isn't asked about again until it
   * is committed, unless another element gets the key; where the key policy rejects duplicates, it settles nothing.
   * @param values for each conflict to `COMBINE`, the element whose value to take for each of its `keyDifferences` that
   *     isn't read-only
   * @throws RangeError for `KEEP_MINE` or `KEEP_THEIRS` when all the elements are mine, for `COMBINE` when the list only
   *     refers to its elements or a difference isn't decided, and when the element to keep is inside one that would be
   *     deleted; nothing is changed
   */
  resolveKeys(choices: ReadonlyMap<VellumKeyConflict, KeyResolution>,
    values: ReadonlyMap<VellumKeyConflict, KeyValues> = new Map()): void {
    this.#mustBeOpen();
    this.#mustBeWritable();
    this.#keys.resolve(this.#findKeys(), choices, values, this.#binding.resource, this.#domain);
    this.#keyConflicts = null;
    this.#statesChanged();
  }

  /** The duplicates to decide as the model is now, if an action has looked for them. */
  #findKeys(): ReturnType<VellumKeys["find"]> {
    if (!this.#open || this.isReadOnly || !this.#keysToDecide) {
      return [];
    }
    const unsaved = this.#binding.recorder.peek();
    let last = this.#keyConflicts;
    if (last === null || last.pending !== this.#pending || last.unsaved !== unsaved.length) {
      const found = this.#keys.find(this.#binding.resource, [...this.#pending, ...unsaved]);
      last = this.#keyConflicts = { pending: this.#pending, unsaved: unsaved.length, found };
    }
    return last.found;
  }

  /** Looks for duplicates to decide, which `keyConflicts` then gives, and tells listeners if there are any. */
  #lookForKeys(): boolean {
    this.#keysToDecide = true;
    const any = this.#findKeys().length > 0;
    if (any) {
      this.#statesChanged();
    }
    return any;
  }

  /** Fails with EDOC-708 if there are duplicates to decide. Its count is of my elements in them. */
  #checkKeys(): void {
    if (this.#lookForKeys()) {
      const mine = new Set(this.keyConflicts().flatMap((each) => each.mine));
      throw new EDocumentException(EDocumentError.DUPLICATE_KEY, { uri: this.displayName, count: mine.size });
    }
  }

  /** Whether the project exists only in the local workspace: New with sharing off made it, and it isn't shared yet. */
  get isShared(): boolean {
    return !this.localOnly;
  }

  /** Whether the workspace holds changes the server hasn't received, saved or committed by Update. */
  async hasPending(): Promise<boolean> {
    this.#mustBeOpen();
    return this.#workspace.hasPending();
  }

  /** Save: hands the edits made since the last Save to the workspace, which keeps them pending; commits nothing. */
  async save(): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    if (!this.isSaveNeeded) {
      return;
    }
    await this.#record();
    this.#saved();
    await this.loadStates();
  }

  /**
   * Removing unused content (02-engines.md, Attachments; 05-browser.md, Vellum engine, Attachments): deletes the File
   * nodes naming digests no value of the model uses, as a change the next Commit sends, drops their content from this
   * device, and empties the command stack. Needs an open, writable document with nothing unsaved. Reached through
   * `attachments.removeUnused()`.
   */
  async removeUnusedAttachments(): Promise<EDocumentAttachmentsRemoved> {
    this.#mustBeOpen();
    if (this.isReadOnly) {
      throw new Error(`${this.displayName} is read-only: unused attachment content can't be removed`);
    }
    if (this.isSaveNeeded) {
      throw new Error(`${this.displayName} has unsaved changes: save it before removing unused attachment content`);
    }
    const attachments = this.attachments;
    if (attachments === undefined) {
      return { count: 0, bytes: 0 };
    }
    let found: ReturnType<VellumAttachments["unusedNodes"]>;
    try {
      found = attachments.unusedNodes(await this.#workspace.project());
      if (found.ops.length > 0) {
        await this.#workspace.edit(found.ops);
      }
      await attachments.dropUnused(found.used);
    } catch (e) {
      throw new EDocumentException(EDocumentError.SAVE_FAILED, { uri: this.displayName, detail: detailOf(e) }, { cause: e });
    }
    this.commandStack.flush();
    this.commandStack.saveIsDone();
    this.#checkDirty();
    await this.loadStates();
    return found.removed;
  }

  /**
   * Element state (SH-08), as the desktop's: an element an operation the server hasn't received created is `NEW`, one
   * such an operation changed is `CHANGED`, saved or not, and the rest are `CLEAN`. An element the last Update or Sync
   * conflicted over is `CONFLICT` until resolved. Never `NOT_LOADED`: the whole model is loaded.
   */
  objectState(object: EObject): EDocumentObjectState | null {
    if (!this.#open || object?.eResource() !== this.#binding.resource) {
      return null;
    }
    const id = idOf(object);
    if (this.#conflictIds.has(id)) {
      return "CONFLICT";
    }
    const states = new Map(this.#pendingStates);
    statesOf(this.#binding.recorder.peek(), states); // edits since the last Save
    if (this.#findKeys().some(({ duplicate }) => duplicate.elements.includes(object))) {
      return "CONFLICT";
    }
    return states.get(id) ?? "CLEAN";
  }

  /** @internal Reads the states of what the workspace holds pending, and tells listeners. */
  async loadStates(): Promise<void> {
    const states = new Map<string, EDocumentObjectState>();
    let pending: readonly unknown[];
    try {
      pending = await this.#workspace.pending();
      statesOf(pending, states);
    } catch {
      return; // the states stay as they were; the next action that reaches the workspace reads them again
    }
    this.#pending = pending;
    this.#pendingStates = states;
    this.#statesChanged();
  }

  #statesChanged(): void {
    for (const listener of [...this.#listeners]) {
      listener.statesChanged?.(this);
    }
  }

  /**
   * Save As...: shares the model as it is now, unsaved changes included, as a new project on the same server, and
   * the document then is that project, on its first branch. The original's workspace keeps its last save. Another server's URI fails
   * with EDOC-102 (that is Save On...); a project the server already has fails with EDOC-103. The document's root,
   * resource and editing domain are new objects afterwards, and its undo history is gone.
   */
  async saveAs(uri: string, options: EDocumentOptions = {}): Promise<void> {
    this.#mustBeOpen();
    if (!this.engine.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    const place = { ...this.engine.address(uri), branch: this.engine.firstBranch };
    const { server } = place;
    if (server !== this.#place.server) {
      throw new EDocumentException(EDocumentError.INVALID_URI, { uri, engine: "Vellum" });
    }
    void options;
    const pkg = this.#pkg;
    const workspace = await this.engine.workspaceFor(place);
    const binding = await closingOnFailure(workspace, async () => {
      let files: unknown[] = [];
      if (this.attachments !== undefined) {
        try {
          files = await this.attachments.shareContent(this.#binding.resource.contents.toArray(), false, displayName(uri));
        } catch (e) {
          throw failure(e, uri, server);
        }
      }
      await shareAs(workspace, this.#binding.resource, uri, server, pkg, files);
      await this.engine.recordCopy(place, pkg);
      try {
        return await SapwoodBinding.open(newResource(uri), pkg, workspace);
      } catch (e) {
        throw new EDocumentException(EDocumentError.UNREADABLE, { uri: displayName(uri), detail: detailOf(e) }, { cause: e });
      }
    });
    await this.#rebind({ binding, workspace, place, pkg, isUpgradeNeeded: false }, uri, this.attachments);
    if (this.isUpgradeNeeded || this.#upgraded) {
      // It was read-only because its old project moved on to another metamodel; the new project has this one.
      this.#readOnly = false;
      this.#upgraded = false;
      this.isUpgradeNeeded = false;
    }
  }

  /**
   * Share: publishes a document that exists only locally to the server as its project's first version, saving it
   * first. If the server already has the project, asks (EDOC-103), then commits the document as that project's next
   * version. A shared document has nothing to share. On failure the local copy keeps the document as saved.
   */
  async share(options: EDocumentOptions = {}): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    if (!this.localOnly) {
      return;
    }
    await this.#record();
    this.#saved();
    const workspace = this.#workspace;
    // The local copy as saved, with the File nodes naming its attachment content, which goes to the server first.
    const model = (await workspace.project()) as { elements: unknown[] };
    const named = namedDigests(model);
    try {
      await this.attachments?.upload(named);
    } catch (e) {
      throw failure(e, this.#uri, this.#place.server);
    }
    const message = `Shared ${this.displayName}`;
    const keepLocal = async (): Promise<void> => {
      await workspace.forget();
      await workspace.open(model, LOCAL_VERSION);
    };
    try {
      await workspace.forget();
      await workspace.share(model, message, shareOptions(this.#pkg));
    } catch (e) {
      await keepLocal();
      if (kindOf(e) !== "ConflictError") {
        throw failure(e, this.#uri, this.#place.server);
      }
      const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: this.displayName }, { cause: e });
      if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
        throw exists;
      }
      await this.#shareOnto(model, message, keepLocal);
      await this.attachments?.sent(named);
      return;
    }
    await this.attachments?.sent(named);
    await this.engine.shared(this.#place.server, this.#place.project);
    await this.engine.recordCopy(this.#place, this.#pkg);
    this.localOnly = false;
    await this.loadStates();
    this.#stopWatching();
    this.#startWatching();
  }

  /**
   * Commits `model` as the next version of the project the server already has: one batch that deletes what the
   * server's latest version holds and creates the document's elements, so the version is the document as it is.
   */
  async #shareOnto(model: { elements: unknown[] }, message: string, keepLocal: () => Promise<void>): Promise<void> {
    const workspace = this.#workspace;
    let binding: SapwoodBinding;
    try {
      await workspace.forget();
      await workspace.checkout();
      const theirs = (await workspace.project()) as { elements: unknown[] };
      await workspace.edit([
        { op: "createDelete", isDelete: true, elements: theirs.elements },
        { op: "createDelete", isDelete: false, elements: model.elements },
      ]);
      await workspace.commit(message, { withChanges: true });
      binding = await SapwoodBinding.open(newResource(this.#uri), this.#pkg, workspace);
    } catch (e) {
      await keepLocal();
      throw failure(e, this.#uri, this.#place.server);
    }
    await this.engine.shared(this.#place.server, this.#place.project);
    await this.engine.recordCopy(this.#place, this.#pkg);
    this.localOnly = false;
    await this.#rebind({ binding, workspace, place: this.#place, pkg: this.#pkg, isUpgradeNeeded: false }, this.#uri,
      this.attachments);
  }

  /** Shows what was opened in place of what the document showed. `source` has content the new model may name. */
  async #rebind(opened: VellumOpened, uri: string, source?: EDocumentAttachments): Promise<void> {
    const { binding, workspace, place, pkg } = opened;
    const old = this.#binding;
    const left = this.#workspace;
    this.#stopWatching();
    old.dispose();
    this.commandStack.flush();
    old.resource.unload();
    this.#binding = binding;
    this.#domain = this.#domainFor(binding.resource);
    this.#history = null;
    this.#workspace = workspace;
    this.#uri = uri;
    this.#place = place;
    this.#pkg = pkg;
    this.#conflicts = 0;
    this.#conflictIds = new Set();
    this.#merging = null;
    this.#keysToDecide = false;
    this.#keys.forget();
    this.#keys.report(binding.resource, pkg);
    if (this.attachments !== undefined) {
      this.attachments = await this.engine.attachmentsFor(this.attachmentsHost, place, source);
    }
    if (left !== workspace) {
      await letGo(left);
    }
    await this.recallMerge();
    this.#saved();
    this.#startWatching();
    await this.loadStates();
    await this.#checkOutOfDate();
  }

  /** @internal Remembers what the merge that the local copy waits to commit wrote, if there is one (ON-06, SH-10). */
  async recallMerge(): Promise<void> {
    if (!this.engine.hasBranches) {
      return;
    }
    const version = await this.#workspace.mergedFrom?.() ?? null;
    if (version !== null) {
      const { server, project, branch } = this.#place;
      const merge = (await this.engine.copiesOf(server, project))[branch]?.merge;
      this.#keys.setBrought(merge?.version === version ? merge.wrote : []);
    }
  }

  /** Save On...: a copy at `uri`, made by `target` (New there), opened as its own document. This one is unchanged. */
  async saveOn(uri: string, options: EDocumentOptions = {}, target: EDocumentEngine = this.engine): Promise<EDocument> {
    this.#mustBeOpen();
    if (!target.canHandle(uri)) {
      throw new EDocumentException(EDocumentError.NO_ENGINE_FOR_SCHEME, { scheme: scheme(uri) });
    }
    await confirmFeaturesLeftBehind(this, target, options);
    return target.create(uri, copyOf(this.root), { ...options, contentSource: this.attachments ?? options.contentSource });
  }

  /**
   * Commit (SH-04): saves, then sends what the workspace holds pending as a new version. A stale base fails with
   * EDOC-703; Update or Sync first. Does nothing when there's nothing to send. If the changes leave duplicate keys to
   * decide (SH-10), it fails with EDOC-708 before anything is saved or sent.
   */
  async commit(message: string): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    this.#mustBeShared();
    this.#checkKeys();
    await this.#record();
    this.#saved();
    if (!(await this.#workspace.hasPending())) {
      return;
    }
    let named = new Set<string>();
    let merges = false;
    try {
      merges = this.engine.hasBranches && (await this.#workspace.mergedFrom?.() ?? null) !== null;
      if (this.attachments !== undefined) {
        named = await this.#named();
        await this.attachments.upload(named);
      }
      await this.#binding.commit(message);
      await this.attachments?.sent(named);
    } catch (e) {
      await this.loadStates();
      throw failure(e, this.#uri, this.#place.server);
    }
    this.#keys.forget();
    this.#keysToDecide = false;
    if (merges) {
      await this.engine.recordMerge(this.#place, null);
    }
    if (this.#merging !== null) {
      this.#forgetConflicts();
    }
    this.#changedFromServer();
    await this.loadStates();
    await this.#checkOutOfDate();
  }

  /**
   * Update (SH-04): saves, then brings in the server's newer versions. A conflict leaves the model as it was and fails
   * with EDOC-702; `resolve` settles it (SH-09). When the merge leaves duplicate keys to decide (SH-10), it fails with
   * EDOC-702 too, with the newer versions already in the model; `resolveKeys` settles those.
   */
  async update(): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    this.#mustBeShared();
    await this.#record();
    this.#saved();
    this.#merging = null; // conflicts are the Update's from now on
    let status: string;
    try {
      status = await this.#binding.update(this.engine.policy);
    } catch (e) {
      if (isModelUpgrade(e)) {
        this.#upgraded = true;
        if (kindOf(e) === "MetamodelUpgradedError") {
          // The workspace had no uncommitted changes and holds the upgraded project now.
          await this.engine.recordCopy(this.#place, null);
        }
      }
      await this.loadStates();
      throw failure(e, this.#uri, this.#place.server);
    }
    this.#changedFromServer();
    await this.loadStates();
    await this.#checkOutOfDate();
    await this.#settled(status);
    if (status === "MERGED" && this.#lookForKeys()) {
      throw new EDocumentException(EDocumentError.MERGE_NEEDED, { uri: this.displayName, count: this.#findKeys().length });
    }
  }

  /** Sync (SH-04): Update, then Commit if the update didn't conflict or leave duplicate keys to decide. */
  async sync(message: string): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    this.#mustBeShared();
    this.#checkKeys();
    await this.update();
    await this.commit(message);
  }

  /**
   * Resolve (SH-09): merges the server's newer versions in, or the branch that `branches.merge` was given, keeping mine
   * or theirs for every conflict the last Update, Sync or merge found, after saving, or as chosen for each element, and empties the undo history. `keyConflicts` then lists the duplicate
   * keys the merge left, if any (SH-10).
   */
  async resolve(choices: Resolution | ReadonlyMap<EObject, Resolution>): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    let out: { status: string };
    let theirs: string[] | null = null;
    if (typeof choices !== "string") {
      theirs = [];
      for (const conflict of await this.conflicts()) {
        const choice = choices.get(conflict.element);
        if (conflict.deleted && choice === "KEEP_MINE") {
          throw new Error(`Another user deleted ${idOf(conflict.element)}; only theirs can be kept`);
        }
        if (conflict.deleted || choice === "KEEP_THEIRS") {
          theirs.push(idOf(conflict.element));
        }
      }
    }
    await this.#record(); // edits made while the user decided, which reading the model again would undo
    this.#saved();
    if (this.#merging !== null) {
      await this.#mergeBranch(this.#merging.branch,
        theirs !== null ? { keepingTheirs: theirs } : { policy: choices === "KEEP_THEIRS" ? "PreferIncoming" : "PreferLocal" });
      this.#lookForKeys();
      return;
    }
    try {
      out = theirs === null
        ? await this.#workspace.resolve(choices === "KEEP_THEIRS" ? "PreferIncoming" : "PreferLocal", { withChanges: true })
        : await this.#workspace.resolveKeepingTheirs(theirs, { withChanges: true });
    } catch (e) {
      throw failure(e, this.#uri, this.#place.server);
    }
    await this.#binding.reload();
    this.#changedFromServer();
    await this.loadStates();
    await this.#checkOutOfDate();
    await this.#settled(out.status);
    this.#lookForKeys();
  }

  /**
   * Close: with Discard, releases the document without handing its unsaved edits to the workspace, so the next Open
   * resumes the last save with its changes pending.
   */
  async close(unsavedChanges?: UnsavedChanges): Promise<void> {
    if (!this.#open) {
      return;
    }
    if (this.isSaveNeeded) {
      if (unsavedChanges === undefined) {
        throw new Error(`${this.displayName} has unsaved changes: close it with "save" or "discard"`);
      }
      if (unsavedChanges === "save") {
        await this.save();
      }
    }
    this.#open = false;
    this.#stopWatching();
    this.#binding.dispose();
    this.commandStack.flush();
    this.#binding.resource.unload();
    await letGo(this.#workspace);
    for (const listener of [...this.#listeners]) {
      listener.closed?.(this);
    }
  }

  addListener(listener: EDocumentListener): void {
    this.#listeners.push(listener);
  }

  removeListener(listener: EDocumentListener): void {
    const at = this.#listeners.indexOf(listener);
    if (at >= 0) {
      this.#listeners.splice(at, 1);
    }
  }

  #domainFor(resource: Resource): EditingDomain {
    const domain = new EditingDomain(resource.resourceSet!);
    domain.commandStack.addCommandStackListener(() => this.#checkDirty());
    return domain;
  }

  /**
   * Hands the edits made since the last Save to the workspace, after naming the content of new attachment values with
   * File nodes (SH-05). EDOC-404 for content the document doesn't have leaves the edits unsaved.
   */
  async #record(): Promise<void> {
    try {
      if (this.attachments !== undefined) {
        const files = await this.attachments.nameNew(namedDigests(await this.#workspace.project()));
        if (files.length > 0) {
          await this.#workspace.edit(files);
        }
      }
      await this.#binding.record();
    } catch (e) {
      if (e instanceof EDocumentException) {
        throw e;
      }
      throw new EDocumentException(EDocumentError.SAVE_FAILED, { uri: this.displayName, detail: detailOf(e) }, { cause: e });
    }
  }

  /** Commit and Sync: the digests the project's File nodes name. */
  async #named(): Promise<Set<string>> {
    return namedDigests(await this.#workspace.project());
  }

  /** After an update, commit or resolve changed the model from the server: earlier commands may no longer apply. */
  #changedFromServer(): void {
    this.commandStack.flush();
    this.commandStack.saveIsDone();
    this.#checkDirty();
  }

  #startWatching(): void {
    this.#announced = null;
    this.#watch = this.engine.watch(this.#place, (version) => {
      this.#announced = version;
      void this.#checkOutOfDate();
    });
  }

  #stopWatching(): void {
    this.#watch?.close();
    this.#watch = null;
  }

  /** Out of date while the last version announced isn't the one the workspace is based on. */
  async #checkOutOfDate(): Promise<void> {
    if (!this.#open) {
      return;
    }
    let outOfDate = false;
    if (this.#announced !== null) {
      try {
        outOfDate = this.#announced !== (await this.#workspace.baseVersion());
      } catch {
        return; // best effort: the next announcement, Update or Sync looks again
      }
    }
    if (outOfDate !== this.#outOfDate && this.#open) {
      this.#outOfDate = outOfDate;
      for (const listener of [...this.#listeners]) {
        listener.serverChanged?.(this);
      }
    }
  }

  #forgetConflicts(): void {
    this.#merging = null;
    this.#conflicts = 0;
    if (this.#conflictIds.size > 0) {
      this.#conflictIds = new Set();
      this.#statesChanged();
    }
  }

  /** Counts the conflicts an update or a merge stopped on, and fails with EDOC-702 if there are any. */
  async #settled(status: string): Promise<void> {
    if (status === "UP_TO_DATE" || status === "MERGED") {
      this.#forgetConflicts();
      return;
    }
    const conflicts = this.#merging?.conflicts ?? await this.#workspace.conflicts();
    const elements = new Set<string>();
    for (const conflict of conflicts) {
      for (const op of conflict.local) {
        const element = (op as { element?: unknown }).element;
        if (typeof element === "string") {
          elements.add(element);
        }
      }
    }
    this.#conflicts = Math.max(elements.size, conflicts.length > 0 ? 1 : 0);
    this.#conflictIds = elements;
    this.#statesChanged();
    throw new EDocumentException(EDocumentError.MERGE_NEEDED, { uri: this.displayName, count: this.#conflicts });
  }

  #saved(): void {
    this.commandStack.saveIsDone();
    for (const listener of [...this.#listeners]) {
      listener.saved?.(this);
    }
    this.#checkDirty();
  }

  #checkDirty(): void {
    const dirty = this.isSaveNeeded;
    if (dirty !== this.#dirty) {
      this.#dirty = dirty;
      for (const listener of [...this.#listeners]) {
        listener.dirtyChanged?.(this);
      }
    }
  }

  #mustBeOpen(): void {
    if (!this.#open) {
      throw new Error(`${this.displayName} is closed`);
    }
  }

  /**
   * History (ON-06): the server's versions of the project, from the one the local copy is based on back to the first
   * (05-browser.md, Vellum engine, History). Undefined when the engine has no history source; null for a closed
   * document and for one never shared.
   */
  get history(): EDocumentHistory | null | undefined {
    const source = this.engine.historyFor(this.#place.server);
    if (source === undefined) {
      return undefined;
    }
    if (!this.#open || this.localOnly) {
      return null;
    }
    if (this.#history === null) {
      const document = this;
      onModel(this, this.#place.server, this.#place.project);
      this.#history = new VellumHistory(
        {
          engine: this.engine,
          uri: this.#uri,
          displayName: this.displayName,
          ...this.#place,
          pkg: this.#pkg,
          installed: (nsUri) => installed(document.#uri, nsUri),
          resource: this.#binding.resource,
          base: () => document.#workspace.baseVersion(),
        },
        source,
        (e) => failure(e, document.#uri, document.#place.server, EDocumentError.UNREADABLE),
      );
    }
    return this.#history;
  }

  /**
   * Branches (ON-06; 05-browser.md, Vellum engine, Branches). Undefined when the app doesn't keep a copy of each branch
   * (`branchCopies`); null for a closed document, for one never shared, and while the model has to be upgraded.
   */
  get branches(): EDocumentBranches | null | undefined {
    if (!this.engine.hasBranches || this.#workspace.mergeBranch === undefined) {
      return undefined;
    }
    return !this.#open || this.localOnly || this.isUpgradeNeeded || this.#upgraded ? null : this.#branches;
  }

  readonly #branches: EDocumentBranches = ((document: VellumDocument): EDocumentBranches => ({
    get branch() {
      return document.#place.branch;
    },
    getBranches: () => document.#getBranches(),
    createBranch: (name, from) => document.#createBranch(name, from),
    switchTo: (branch) => document.#switchTo(branch),
    merge: (branch) => document.#merge(branch),
  }))(this);

  async #getBranches(): Promise<string[]> {
    this.#mustBeOpen();
    const { server, project, branch } = this.#place;
    let names: string[];
    try {
      names = (await this.#workspace.branches!()).map(({ name }) => name);
    } catch (e) {
      const failed = failure(e, this.#uri, server, EDocumentError.UNREADABLE);
      if (failed.code !== EDocumentError.SERVER_UNREACHABLE.code) {
        throw failed;
      }
      names = [...new Set([branch, ...Object.keys(await this.engine.copiesOf(server, project))])];
    }
    return names.sort((a, b) => Number(b === TRUNK) - Number(a === TRUNK) || (a < b ? -1 : a > b ? 1 : 0));
  }

  async #createBranch(name: string, from?: EDocumentCommit): Promise<string> {
    this.#mustBeOpen();
    if (name === "" || /\s/.test(name)) {
      throw new RangeError(`Not a branch name: '${name}'`);
    }
    let start: string | undefined;
    if (from !== undefined) {
      const { history } = this;
      if (!(history instanceof VellumHistory)) {
        throw new Error("Starting a branch at a past commit needs the engine option history");
      }
      start = await history.versionOf(from);
    }
    try {
      await this.#workspace.createBranch!(name, start);
    } catch (e) {
      const failed = failure(e, this.#uri, this.#place.server);
      // Vellum's server says so only in the message, and the browser's client has no error for it.
      if ((failed.error === EDocumentError.SAVE_FAILED || failed.error === EDocumentError.OUT_OF_DATE) &&
        await hasBranch(name, this.#workspace)) {
        throw new EDocumentException(EDocumentError.BRANCH_EXISTS, { uri: this.displayName, branch: name }, { cause: e });
      }
      throw failed;
    }
    return name;
  }

  async #switchTo(branch: string): Promise<void> {
    this.#mustBeOpen();
    if (branch === this.#place.branch) {
      return;
    }
    if (this.isSaveNeeded) {
      await this.save();
    }
    // Not asked about a branch of an older metamodel: the document can't become read-only, which is all a yes would do.
    const opened = await this.engine.load(this.#uri, { ...this.#place, branch }, { checkoutOnOpen: true });
    await closingOnFailure(opened.workspace, async () => {
      this.#mustBeOpen();
      if (this.isSaveNeeded) {
        await this.save(); // edited while the branch was fetched
      }
    });
    await this.#rebind(opened, this.#uri);
  }

  async #merge(branch: string): Promise<void> {
    this.#mustBeOpen();
    this.#mustBeWritable();
    if (branch === this.#place.branch) {
      return;
    }
    await this.#record();
    this.#saved();
    if (await this.#mergeBranch(branch, { policy: this.engine.policy }) && this.#lookForKeys()) {
      throw new EDocumentException(EDocumentError.MERGE_NEEDED, { uri: this.displayName, count: this.#findKeys().length });
    }
  }

  /** Merges a branch into the pending changes, whether or not there was anything to; fails with EDOC-702 on conflicts. */
  async #mergeBranch(branch: string, options: { policy?: string; keepingTheirs?: readonly string[] }): Promise<boolean> {
    const workspace = this.#workspace;
    const before = await workspace.pending();
    let out: Awaited<ReturnType<NonNullable<VellumWorkspace["mergeBranch"]>>>;
    try {
      out = await workspace.mergeBranch!(branch, options);
    } catch (e) {
      if (/waits to be committed/.test(detailOf(e)) && await workspace.mergedFrom!() !== null) {
        throw new EDocumentException(EDocumentError.MERGE_NOT_COMMITTED, { uri: this.displayName }, { cause: e });
      }
      throw await branchFailure(e, this.#uri, { ...this.#place, branch }, workspace, EDocumentError.UNREADABLE);
    }
    if (out.status === "UP_TO_DATE") {
      if (this.#merging !== null) {
        this.#forgetConflicts();
      }
      return false;
    }
    if (out.status === "MERGED") {
      const wrote = this.#keys.addBrought(before, await workspace.pending());
      await this.engine.recordMerge(this.#place, { version: (await workspace.mergedFrom!())!, wrote });
      await this.#binding.reload();
      this.#changedFromServer();
      await this.loadStates();
    } else {
      this.#merging = { branch, conflicts: out.conflicts ?? [] };
    }
    await this.#settled(out.status);
    return true;
  }

  /** The project's version history once it is shared, which Save On... leaves behind (EDOC-801). */
  get features(): readonly EDocumentFeature[] {
    return this.isOpen && !this.localOnly ? ["version history"] : [];
  }

  #mustBeShared(): void {
    if (this.localOnly) {
      throw new EDocumentException(EDocumentError.NOT_SHARED, { uri: this.displayName, server: this.#place.server });
    }
  }

  #mustBeWritable(): void {
    if (this.#upgraded) {
      throw upgradedWhileOpen(this.displayName);
    }
    if (this.isReadOnly) {
      throw new EDocumentException(EDocumentError.READ_ONLY, { uri: this.displayName });
    }
  }
}

/** A resource for a Vellum document: every object gets an ID as it joins, which Vellum's elements are keyed by. */
function newResource(uri: string): Resource {
  return new ResourceSet().createResource(uri, { useUUIDs: true });
}

/**
 * Shares `resource` as a project's first version, with the File nodes `files` naming its attachment content (EDOC-103
 * when the server already has the project).
 */
/** What a share records about the project: its metamodel, the namespace URI of the root's package (EDOC-201). */
function shareOptions(pkg: EPackage): { metamodel?: string } {
  return pkg.nsURI === null ? {} : { metamodel: pkg.nsURI };
}

async function shareAs(
  workspace: VellumWorkspace,
  resource: Resource,
  uri: string,
  server: string,
  metamodel: EPackage,
  files: unknown[] = [],
): Promise<void> {
  const project = projectOf(resource);
  try {
    await workspace.share({ elements: [...project.elements, ...files] }, `Shared ${displayName(uri)}`, shareOptions(metamodel));
  } catch (e) {
    if (kindOf(e) === "ConflictError") {
      throw new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: displayName(uri) }, { cause: e });
    }
    throw failure(e, uri, server);
  }
}

/** EDOC-106. */
function noBranch(uri: string, branch: string, cause?: unknown): EDocumentException {
  return new EDocumentException(EDocumentError.BRANCH_NOT_FOUND, { uri: displayName(uri), branch }, { cause });
}

/** Whether the server lists a branch among the project's; undefined when it can't be asked. */
async function hasBranch(branch: string, workspace: VellumWorkspace): Promise<boolean | undefined> {
  try {
    return (await workspace.branches?.())?.some(({ name }) => name === branch);
  } catch {
    return undefined;
  }
}

/** The failure of a call about a branch: EDOC-106 when the project has no such branch, which Vellum has no error for. */
async function branchFailure(
  e: unknown,
  uri: string,
  { server, branch }: VellumPlace,
  workspace: VellumWorkspace,
  otherwise?: EDocumentErrorInfo,
): Promise<EDocumentException> {
  const known = ["AuthError", "ForbiddenError", "UnavailableError", "NetworkError"].includes(kindOf(e));
  return !known && branch !== TRUNK && await hasBranch(branch, workspace) === false
    ? noBranch(uri, branch, e)
    : failure(e, uri, server, otherwise);
}

/** Does `action`, and lets go of `workspace` if it fails, as no document will. */
async function closingOnFailure<T>(workspace: VellumWorkspace, action: () => Promise<T>): Promise<T> {
  try {
    return await action();
  } catch (e) {
    await letGo(workspace);
    throw e;
  }
}

async function letGo(workspace: VellumWorkspace): Promise<void> {
  try {
    await workspace.close?.();
  } catch {
    // the app's own cleaning up; what the workspace held was saved before
  }
}

/** Whether the workspace has a local copy: opening it with no initial base fails when there is none. */
async function hasLocalCopy(workspace: VellumWorkspace): Promise<boolean> {
  try {
    await workspace.open();
    return true;
  } catch {
    return false;
  }
}

/** Whether the server refuses to update the copy `workspace` has open because its project's model was upgraded since. */
async function upgradedSince(workspace: VellumWorkspace, policy: string): Promise<boolean> {
  try {
    if ((await workspace.baseVersion()) === LOCAL_VERSION) {
      return false; // never shared, so there is nothing on the server to have been upgraded
    }
    return (await workspace.previewUpdate?.(policy))?.reloaded === true;
  } catch (e) {
    if (isModelUpgrade(e)) {
      return true;
    }
    throw e;
  }
}

/** The package registered under a namespace URI (EDOC-201). */
function installed(uri: string, nsUri: string | null): EPackage {
  const pkg = nsUri === null ? null : globalRegistry.getEPackage(nsUri);
  if (pkg === null || pkg === undefined) {
    throw notInstalled(uri, nsUri);
  }
  return pkg;
}

function notInstalled(uri: string, nsUri: string | null): EDocumentException {
  return new EDocumentException(EDocumentError.UNKNOWN_CONTENT_TYPE, {
    uri: displayName(uri),
    nsUri: nsUri ?? "(none recorded)",
  });
}

/** The version a namespace URI ends with, or all of it when it has none, as EDOC-206's `{to}`. */
function versionText(nsUri: string): string {
  const version = versionOf(nsUri)?.version;
  return version === undefined ? nsUri : `${version.major}.${version.minor}.${version.patch}`;
}

/** Whether Vellum refused because the project's model was upgraded, or reloaded the workspace because of it. */
function isModelUpgrade(e: unknown): boolean {
  return kindOf(e) === "MetamodelUpgradedError" ||
    (kindOf(e) === "ConflictError" && (e as { reason?: unknown }).reason === "model-upgraded");
}

/** EDOC-301 for a document open across a model upgrade, as the desktop's Update gives it. */
function upgradedWhileOpen(name: string, cause?: unknown): EDocumentException {
  const detail = "its metamodel was upgraded on the server since your local copy was made; your changes are kept, so" +
    " close it and open it again";
  return new EDocumentException(EDocumentError.UNREADABLE, { uri: name, detail }, { cause });
}

/** Asks before replacing a local copy (EDOC-103); without a yes, fails with it. */
async function askToReplace(uri: string, options: EDocumentOptions): Promise<void> {
  const exists = new EDocumentException(EDocumentError.ALREADY_EXISTS, { uri: displayName(uri) });
  if (options.confirm === undefined || !(await options.confirm(exists.diagnostic))) {
    throw exists;
  }
}

/** A copy of `root` and everything it contains, with references inside it pointing into the copy. */
export function copyOf(root: EObject): EObject {
  const copies = new Map<EObject, EObject>();
  const kept = (feature: { derived: boolean; transient: boolean; changeable: boolean }) =>
    !feature.derived && !feature.transient && feature.changeable;
  const copyTree = (object: EObject): EObject => {
    const copy = create(object.eClass());
    copies.set(object, copy);
    for (const attribute of object.eClass().eAllAttributes) {
      if (!kept(attribute) || !object.eIsSet(attribute)) continue;
      if (attribute.many) {
        const list = copy.eGet(attribute) as { add(value: unknown): void };
        for (const each of toArray(object.eGet(attribute))) list.add(each);
      } else {
        copy.eSet(attribute, object.eGet(attribute));
      }
    }
    for (const containment of object.eClass().eAllContainments) {
      if (!kept(containment) || !object.eIsSet(containment)) continue;
      if (containment.many) {
        const list = copy.eGet(containment) as { add(child: EObject): void };
        for (const child of toArray(object.eGet(containment))) list.add(copyTree(child as EObject));
      } else {
        copy.eSet(containment, copyTree(object.eGet(containment) as EObject));
      }
    }
    return copy;
  };
  const result = copyTree(root);
  for (const [original, copy] of copies) {
    for (const reference of original.eClass().eAllReferences) {
      if (reference.containment || reference.container || !kept(reference) || !original.eIsSet(reference)) continue;
      const target = (each: EObject) => copies.get(each) ?? each;
      const value = original.eGet(reference);
      if (reference.many) {
        const list = copy.eGet(reference) as { contains(o: EObject): boolean; add(o: EObject): void };
        for (const each of toArray(value)) {
          const mapped = target(each as EObject);
          if (!list.contains(mapped)) list.add(mapped);
        }
      } else if (value !== null && value !== undefined) {
        copy.eSet(reference, target(value as EObject));
      }
    }
  }
  return result;
}

function toArray(value: unknown): unknown[] {
  if (value === null || value === undefined) return [];
  const list = value as { toArray?: () => unknown[] };
  return typeof list.toArray === "function" ? list.toArray() : [...(value as Iterable<unknown>)];
}

/** The EDOC exception for a failure `@emf-vellum/client` reports, by its error kind (05-browser.md, Vellum engine). */
function failure(
  e: unknown,
  uri: string,
  server: string,
  otherwise: EDocumentErrorInfo = EDocumentError.SAVE_FAILED,
): EDocumentException {
  if (e instanceof EDocumentException) {
    return e;
  }
  const name = displayName(uri);
  const detail = detailOf(e);
  if (isModelUpgrade(e)) {
    return upgradedWhileOpen(name, e);
  }
  switch (kindOf(e)) {
    case "NotFoundError":
      return new EDocumentException(EDocumentError.NOT_FOUND, { uri: name }, { cause: e });
    case "AuthError":
      return new EDocumentException(EDocumentError.SIGN_IN_NEEDED, { server, uri: name }, { cause: e });
    case "ForbiddenError":
      return new EDocumentException(EDocumentError.ACCESS_DENIED, { uri: name, permission: "write" }, { cause: e });
    case "ConflictError":
      return new EDocumentException(EDocumentError.OUT_OF_DATE, { uri: name }, { cause: e });
    case "UnavailableError":
      if ((e as { kind?: unknown }).kind === "maintenance") {
        return new EDocumentException(
          EDocumentError.IN_MAINTENANCE,
          { server, uri: name, detail: maintenanceReason((e as { reason?: unknown }).reason, detail) },
          { cause: e },
        );
      }
      return new EDocumentException(EDocumentError.SERVER_UNREACHABLE, { server }, { cause: e });
    case "NetworkError":
      return new EDocumentException(EDocumentError.SERVER_UNREACHABLE, { server }, { cause: e });
  }
  if (/no such project/i.test(detail)) {
    return new EDocumentException(EDocumentError.NOT_FOUND, { uri: name }, { cause: e });
  }
  return new EDocumentException(otherwise, { uri: name, detail }, { cause: e });
}

/**
 * What the operator wrote when closing the project, or that it is closed. A server older than Vellum 1.10.0 has it only
 * in the message, in parentheses.
 */
function maintenanceReason(reason: unknown, message: string): string {
  const written =
    typeof reason === "string" ? reason : / is closed for maintenance \((.+)\)\. Nothing was changed/s.exec(message)?.[1];
  return written?.trim().replace(/\.$/, "") || "the project is closed for maintenance";
}

function kindOf(e: unknown): string {
  return (e as { name?: unknown })?.name === undefined ? "" : String((e as { name: unknown }).name);
}

function detailOf(e: unknown): string {
  return String((e as { message?: unknown })?.message ?? e);
}

function decode(segment: string): string {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

/**
 * Adds to `states` what `operations`, in Vellum's wire form and in order, did: the elements an operation creates are
 * `NEW`, a deleted one has no state, and the element any other operation changes is `CHANGED` unless it is new, as the
 * desktop's Vellum engine reads its pending operations (02-engines.md, Element state).
 */
/** The IDs of the elements `operations` write: what they change, create or delete. */
function elementsOf(operations: readonly unknown[]): string[] {
  const ids: string[] = [];
  for (const each of operations) {
    const operation = each as { op?: string; elements?: readonly { id?: unknown }[]; element?: unknown; subOperations?: readonly unknown[] };
    if (operation.op === "composite") {
      ids.push(...elementsOf(operation.subOperations ?? []));
    } else if (operation.op === "createDelete") {
      for (const element of operation.elements ?? []) {
        if (typeof element.id === "string") ids.push(element.id);
      }
    } else if (typeof operation.element === "string") {
      ids.push(operation.element);
    }
  }
  return ids;
}

/** The IDs of the elements `operations` delete. */
function deletedBy(operations: readonly unknown[]): string[] {
  const ids: string[] = [];
  for (const each of operations) {
    const operation = each as { op?: string; isDelete?: boolean; elements?: readonly { id?: unknown }[]; subOperations?: readonly unknown[] };
    if (operation.op === "composite") {
      ids.push(...deletedBy(operation.subOperations ?? []));
    } else if (operation.op === "createDelete" && operation.isDelete) {
      for (const element of operation.elements ?? []) {
        if (typeof element.id === "string") ids.push(element.id);
      }
    }
  }
  return ids;
}

function statesOf(operations: readonly unknown[], states: Map<string, EDocumentObjectState>): void {
  for (const each of operations) {
    const operation = each as {
      op?: string;
      isDelete?: boolean;
      elements?: readonly { id?: unknown }[];
      element?: unknown;
      subOperations?: readonly unknown[];
    };
    if (operation.op === "composite") {
      statesOf(operation.subOperations ?? [], states);
    } else if (operation.op === "createDelete") {
      for (const element of operation.elements ?? []) {
        if (typeof element.id === "string") {
          if (operation.isDelete) {
            states.delete(element.id);
          } else {
            states.set(element.id, "NEW");
          }
        }
      }
    } else if (typeof operation.element === "string" && !states.has(operation.element)) {
      states.set(operation.element, "CHANGED");
    }
  }
}
