# Vellum in the browser

`VellumDocumentEngine` from `@humanfactor/bindery-web-vellum`, short ID `vellum`, keeps documents in a [Vellum](https://github.com/sdybiec/Vellum) workspace in the browser (WEB-07). Your app edits a Sapwood model; Vellum's Sapwood binding, `@emf-vellum/sapwood`, records each change as the operation the desktop would record, and the workspace keeps, merges and sends them. URIs and actions are the desktop Vellum engine's, so a project shared from Eclipse opens in the browser and the other way round.

## Install Vellum's packages

Vellum's JavaScript packages are on npm. Your app depends on `@humanfactor/bindery-web-vellum` and on the Vellum packages it builds the engine's options from: `@emf-vellum/client` for the workspace and the server connection, `@emf-vellum/engine` for the engine worker's bundles, which your app serves, and `@emf-vellum/sapwood`, which the engine asks for as a peer, so it uses your app's copy of Sapwood. [`examples/showcase-web/package.json`](../../../examples/showcase-web/package.json) is a working example. The engine's own tests also need Java 21 and Maven, for the Vellum server they start:

```bash
npm ci --prefix web-vellum
npm --prefix web-vellum test
```

## Wire up the engine

The engine doesn't talk to the server itself. You give it functions, built on `@emf-vellum/client`, through `VellumDocumentEngineOptions`:

| Option | Required | What you give |
| --- | --- | --- |
| `workspace(server, project, branch)` | Yes | A new, unopened workspace for a project: its durable store (IndexedDB in a browser), its connection to the server and its engine worker. The engine checks it out or shares it. Give it a `close()` that ends the worker: the engine calls it once no document uses the workspace. |
| `metamodel(server, project)` | Yes | The namespace URI the server records for the project (`projects.details(project).metamodel`), or null. Open reads the project against the package registered under it, and fails with [EDOC-201](../reference/errors.md#edoc-201) when there is none. |
| `watch(server, project, onVersion)` | No | A watch on the project's version events, built on `VersionEventStream`. Without it, documents aren't told of other users' commits. |
| `blobs(server)` | No | The server's blob store, as `transportBlobs` makes it. Without it, attachment values travel without their content and `attachments` is undefined. |
| `content(server, project, branch)` | No | Two durable stores, `pending` and `cache`, as `IndexedDbBlobCache` keeps content. Without it, content is kept in memory, and content saved but not committed is lost when the page goes. |
| `history(server)` | No | The server's [version history](#version-history), a `VellumHistorySource`. Without it, `history` is undefined. |
| `policy` | No | The merge policy for Update and Sync; `AbortOnHardConflict` by default, so a conflict is the user's to decide |
| `branch` | No | The branch documents open on; `trunk` by default |
| `branchCopies` | No | Gives documents [branches](#branches): where to keep what the engine records of each branch's local copy |
| `checkoutOnOpen`, `shareOnNew` | No | Both `true` by default (below) |
| `keySettings` | No | Makes [key policies](#elements-with-the-same-key) stricter than the model says, or gives keys to a reference that has none |
| `localMetamodels` | No | Where to keep the metamodel of projects that exist only locally, so they reopen after a page reload |
| `copyMetamodels` | No | Where to keep the metamodel each local copy was made with. Give one that lasts as long as the workspaces: Open then notices a [model upgrade](#model-upgrades) and works without the server. |

`examples/showcase-web/src/vellum.ts` is a complete example: a signed-in `VellumClient` per server, a workspace per project with Vellum's engine in a Web Worker, `VersionEventStream` for `watch`, and `transportBlobs` for `blobs`.

```ts
import { EDocumentEngines, XmiDocumentEngine } from "@humanfactor/bindery-web";
import { VellumDocument, VellumDocumentEngine } from "@humanfactor/bindery-web-vellum";

const engines = new EDocumentEngines();
engines.register(new XmiDocumentEngine());
engines.register(new VellumDocumentEngine({ workspace, metamodel, watch, blobs }));

const document = await engines.open("vellum://localhost:47801/orders/orders");
```

URIs are the desktop's, `vellum://<server>/<project>/<model>`, where the model segment is the project ID for now. Any other model segment fails with [EDOC-101](../reference/errors.md#edoc-101), and a URI without the three segments with [EDOC-102](../reference/errors.md#edoc-102).

## Actions

| Action | Call | Behavior |
| --- | --- | --- |
| New | `engines.create(uri, root)` | Shares a new project seeded with the root, recording the root package's namespace URI as its metamodel. Fails with [EDOC-103](../reference/errors.md#edoc-103) if the server has the project. |
| Open | `engines.open(uri)` | Checks the project out, or resumes the workspace's copy with its saved changes pending. [EDOC-601](../reference/errors.md#edoc-601) if the server can't be reached and there is no copy whose metamodel is recorded in `copyMetamodels`. |
| Save | `document.save()` | Hands the edits since the last Save to the workspace, which keeps them pending; needs no server |
| Save As... | `document.saveAs(uri)` | Shares the model, unsaved changes included, as a new project on the same server; the document then is that project, with no undo history. Another server fails with EDOC-102. |
| Save On... | `engines.saveOn(document, uri, { confirm })` | A copy made by the target engine's New. Asks first ([EDOC-801](../reference/errors.md#edoc-801)), because the version history stays behind. |
| Commit | `document.commit(message)` | Saves, then sends what is pending as a new version. A stale base fails with [EDOC-703](../reference/errors.md#edoc-703). A [duplicate key](#elements-with-the-same-key) to decide fails with [EDOC-708](../reference/errors.md#edoc-708). Does nothing when there's nothing to send. |
| Update | `document.update()` | Saves, then brings in the server's newer versions. A conflict leaves the model as it was and fails with [EDOC-702](../reference/errors.md#edoc-702). |
| Sync | `document.sync(message)` | Update, then Commit |
| Close | `document.close("discard")` | Hands nothing to the workspace; the next Open resumes the last save |

Commit, Update and Sync are methods of `VellumDocument`, so check `document instanceof VellumDocument` first. On a document that isn't shared they fail with [EDOC-706](../reference/errors.md#edoc-706). After Commit, Update, Sync or Resolve the undo history is emptied. `hasPending()` resolves to whether the workspace holds changes the server hasn't received.

Failures from `@emf-vellum/client` map to codes: not found to EDOC-101, sign-in needed to [EDOC-501](../reference/errors.md#edoc-501), access denied to [EDOC-502](../reference/errors.md#edoc-502), a stale base to EDOC-703, a network failure or unavailable server to EDOC-601, and anything else to [EDOC-401](../reference/errors.md#edoc-401) with Vellum's reason.

## Checkout and Share

Open checks a model out when there is no local copy, and New shares the new project, unless you turn either off with the engine options `checkoutOnOpen` and `shareOnNew`, or the same names in one call's `VellumOptions`.

- With checking out off, Open of a model with no local copy fails with [EDOC-108](../reference/errors.md#edoc-108). `engine.checkout(uri, options)` checks it out and opens it, replacing a local copy after asking (EDOC-103).
- With sharing off, New makes a project only the local workspace has. Save, Close and Open work on it without the server, `isShared` is false, and Commit, Update and Sync fail with EDOC-706 until `document.share()` publishes it. Give the engine `localMetamodels` so the project reopens after a reload; otherwise Open asks the server, which has no metamodel for it, and fails with EDOC-201.

## Out of date

With `watch`, each open document watches its project. When the server announces a version of the document's branch that its workspace isn't based on, such as another user's commit, `isOutOfDate` becomes true and listeners hear `serverChanged`; they hear it again when it stops. The document doesn't change until Update or Sync, and its own Commit doesn't set it. Unlike the desktop, the document doesn't ask for the project's head when watching starts, so a version committed while it was closed shows only at the next announcement or Update.

## Element states and conflicts

`document.objectState(element)` returns `NEW`, `CHANGED`, `CLEAN` or `CONFLICT` (SH-08), counting unsaved edits as the desktop does; never `NOT_LOADED`. Listeners hear `statesChanged` after Save, Commit, Update, Sync and Resolve.

After a conflicting Update or Sync, `conflictCount` says how many elements conflict, and `conflicts()` lists them as `VellumConflict`s: the `element`, whether another user `deleted` it, the elements `linked` to it, decided together, and its `features`: each feature both sides changed, with the value the model has (`mine`) and the one the server's versions give it (`theirs`), as the desktop's `EDocumentConflict` gives them. A many-valued feature's values are arrays, and an object the local copy doesn't have shows as `undefined`. An element another user deleted has no features to show. Resolve all at once, or element by element (SH-09):

```ts
import type { EObject } from "@emf-sapwood/core";
import type { Resolution, VellumDocument } from "@humanfactor/bindery-web-vellum";

// document: a VellumDocument
await document.resolve("KEEP_MINE");    // or "KEEP_THEIRS", for every conflict

const choices = new Map<EObject, Resolution>();
for (const conflict of await document.conflicts()) {
  choices.set(conflict.element, conflict.deleted ? "KEEP_THEIRS" : "KEEP_MINE");
}
await document.resolve(choices);        // elements not named keep mine
```

An element another user deleted stays deleted either way; choosing `KEEP_MINE` for it rejects before anything changes. Choosing `KEEP_THEIRS` for one of a linked group keeps theirs for all of it. Resolving leaves the result to commit.

### Elements with the same key

The engine checks [business keys](../guides/sharing-and-conflicts.md#elements-with-the-same-key-sh-10) as the desktop's does (SH-10). Where a reference's key policy says `conflict` or `reject`, an Update that merges in a duplicate fails with EDOC-702, with the other user's changes already in the document, and a Commit that would send one fails with [EDOC-708](../reference/errors.md#edoc-708). `keyConflicts()` lists the duplicates, each with its `reference`, `owner`, `keys` and `values`, and the elements that are `mine` and `theirs`:

```ts
import type { KeyResolution, VellumDocument, VellumKeyConflict } from "@humanfactor/bindery-web-vellum";

// document: a VellumDocument
const decided = new Map<VellumKeyConflict, KeyResolution>();
for (const duplicate of document.keyConflicts()) {
  decided.set(duplicate, duplicate.theirs.length === 0 ? "KEEP_ALL" : "KEEP_THEIRS"); // ask the user
}
document.resolveKeys(decided);
```

- `KEEP_MINE` and `KEEP_THEIRS` delete the others and point references to them at the one kept. Undo takes it back.
- `COMBINE` makes one of them. Theirs takes what only mine has, and mine is then deleted. Where both have a value and they differ, the user has to say whose to take ([every rule](../../../docs/spec/06-keys.md#combining)):

    ```ts
    import type { EObject } from "@emf-sapwood/core";
    import type { EDocumentKeyDifference } from "@humanfactor/bindery-web";
    import type { VellumDocument, VellumKeyConflict } from "@humanfactor/bindery-web-vellum";

    function combine(document: VellumDocument, duplicate: VellumKeyConflict, chosen: (each: EDocumentKeyDifference) => EObject) {
      const values = new Map<EDocumentKeyDifference, EObject>();
      for (const difference of document.keyDifferences(duplicate)) {
        if (!difference.readOnly) {
          values.set(difference, chosen(difference)); // one of difference.elements: ask the user
        }
      }
      document.resolveKeys(new Map([[duplicate, "COMBINE"]]), new Map([[duplicate, values]]));
    }
    ```

- When all the elements are mine, `KEEP_ALL`, `COMBINE`, which keeps the first, or another key settles it. Under `reject`, only another key or deleting one does.
- `conflictCount` doesn't count duplicates, and `resolve` doesn't fail when it leaves some, so check `keyConflicts()` after either.
- `keySettings`, in the engine's options or those of one Open or New, makes a policy stricter for your app.

**Turn Vellum's own question off.** Vellum's merge asks about every list with `eKeys`, whatever the key policy says, once your workspace's endpoint gives it the project's schema. Leave the keys out of that schema, where you create the endpoint:

```ts
import { withoutKeys } from "@humanfactor/bindery-web-vellum";

const schemaOf = endpoint.conformanceSchema.bind(endpoint);
endpoint.conformanceSchema = async (project) => withoutKeys(await schemaOf(project));
```

Otherwise a merge stops with EDOC-702 and a conflict on the user's element, even for a duplicate the policy only warns about.

## Attachments

With `blobs`, attachment content is a Vellum blob named by its SHA-256 digest, and a `File` node beside the model names each digest the model uses, as on the desktop (SH-05).

- `create` keeps the content in `pending`. Save names each new digest with a `File` node and needs no server. Content the document doesn't have fails Save with [EDOC-404](../reference/errors.md#edoc-404).
- Commit and Sync upload the content in `pending` first, then commit, then move it to `cache`. Content the server refuses as too large fails with EDOC-404, and nothing is committed.
- `read` takes content from `pending`, `cache`, the value's `data:` content or the New source, and otherwise fetches it from the server into `cache`; content nobody has fails with [EDOC-305](../reference/errors.md#edoc-305).
- `removeUnused()` deletes the `File` nodes of unused digests as a change the next Commit sends. The server keeps a blob while any version in the history names it.

## Version history

With `history`, a shared document's `history` lists its commits and opens past versions (ON-06). Build it from `@emf-vellum/client`: `history` is the `HistoryGateway`'s, and `getChanges` and `checkoutVersion` are the `RepositoryEndpoint`'s. `getCommits()` lists the commits, newest first, `getChanged(commit)` gives the elements one changed, and `open(commit)` opens the model as that commit left it, read-only.

Each version opens with the metamodel it was stored under, so register your app's older metamodel versions too. A version whose metamodel the app doesn't have fails with [EDOC-201](../reference/errors.md#edoc-201). One from before a [model upgrade](#model-upgrades) whose metamodel the server didn't record, because the upgrade ran on a server older than Vellum 1.3.0, fails with [EDOC-301](../reference/errors.md#edoc-301).

A commit that merged another branch names the commit it merged in `mergedFrom`.

## Branches

People can work apart on branches and merge later (ON-06), as [on the desktop](../guides/vellum.md#branches). Each branch has a local copy of its own in the browser, with its own uncommitted changes, so your app has to keep them apart:

```ts
import { connectMergeCoreWorker, workspaceFacade } from "@emf-vellum/client";
import { type VellumBranchCopies, type VellumWorkspace } from "@humanfactor/bindery-web-vellum";

// bundleScripts, baseUrl and sessionId: as for an app without branches
async function workspace(server: string, project: string, branch: string): Promise<VellumWorkspace> {
  const worker = new Worker("/engine/worker.js");
  const rpc = await connectMergeCoreWorker(worker, { projectId: project, branch, bundleScripts, baseUrl, sessionId });
  return Object.assign(workspaceFacade(rpc), { close: () => worker.terminate() }) as unknown as VellumWorkspace;
}

const branchCopies: VellumBranchCopies = {
  get: (server, project) => JSON.parse(localStorage.getItem(`branches:${server}/${project}`) ?? "null"),
  set: (server, project, copies) => localStorage.setItem(`branches:${server}/${project}`, JSON.stringify(copies)),
};
```

- **`close()` matters.** A worker holds the branch's storage until it ends, so without it the document can't come back to a branch it left.
- With `content`, keep a `pending` store for each `branch`. If branches share one, `removeUnused()` on one of them drops content that another hasn't sent yet.

`document.branches` then lists, makes, switches and merges branches:

```ts
const { branches } = document;
if (branches) {
  await branches.switchTo(await branches.createBranch("draft"));
  edit(document);                          // and commit, any number of times
  await document.commit("Draft");

  await branches.switchTo("trunk");
  await branches.merge("draft");           // fails with EDOC-702 if there are conflicts to resolve
  await document.commit("Merge the draft");
}
```

- `switchTo` saves first and leaves the uncommitted changes on the branch they were made on. The document then has another root, resource and editing domain, as after Save As..., so show it again. A branch it has been on needs no server.
- `createBranch(name, commit)` starts at a past commit from `history`, and otherwise at the version the local copy is based on. Uncommitted changes aren't in the new branch. A name in use fails with [EDOC-107](../reference/errors.md#edoc-107).
- `merge` brings in what the other branch did since the two last met, as uncommitted changes. Conflicts and [duplicate keys](#elements-with-the-same-key) are decided as after an Update, with this branch's side as mine.
- Commit a merge even if it changed nothing, so that the next one brings only what is newer. Until then, merging a third branch fails with [EDOC-709](../reference/errors.md#edoc-709).
- `engines.open(uri, { branch: "draft" })` opens on a branch, and one the project doesn't have fails with [EDOC-106](../reference/errors.md#edoc-106). One document is open for a project, whichever branch it is on.

`branches` is null for a document that isn't shared or is closed, and undefined without `branchCopies`.

## Model upgrades

When an operator [upgrades a project's model](../operate/vellum-server.md#migrating-projects-to-a-new-metamodel-version) on the server, local copies in browsers still have the older one. The browser can't carry changes across, so:

- A copy without uncommitted changes is checked out again at the new version when it is next opened.
- A copy with uncommitted changes opens read-only at its own version, after asking through `confirm` ([EDOC-206](../reference/errors.md#edoc-206)). `isUpgradeNeeded` is true. The user can keep the work with Save As... to a new project, which stays at the old version, or with Save On... to a file, or discard it with `engine.checkout(uri, { confirm })`, and then redo the changes.
- Update and Sync of a document that was open during the upgrade fail with [EDOC-301](../reference/errors.md#edoc-301), and the document becomes read-only. Close it and open it again.

For this to work, ship the new app version with **both** metamodel versions registered, and give the engine `copyMetamodels`. Without the older version, a copy with changes fails with EDOC-201. Without the record, it fails with EDOC-301. The copy is kept either way.

## Not in the browser yet

Upgrading (SPI-05): the browser has no upgrader, so a project whose server hasn't been upgraded can't be opened by an app that has only the newer metamodel, and uncommitted changes aren't carried across an upgrade. Model segments other than the project ID.

## The browser showcase

`examples/showcase-web` is a worked example on all three engines: libraries in the browser's private storage or a picked folder on XMI, and libraries shared through the Vellum server the desktop showcase runs on `localhost:47801` or, offline too, its EMFStore server. It registers the engines in `src/showcase.ts`, wires Vellum in `src/vellum.ts` and EMFStore in `src/emfstore.ts`, shows element states and attachment covers in `src/Editor.tsx`, and offers Commit, Update, an Out of date notice and Keep Mine or Keep Theirs in `src/App.tsx`. Its test runs two browsers that share a library through a Vellum server. To run it, see [Try the showcase](../getting-started/showcase.md).

The rules are in [05-browser.md](../../../docs/spec/05-browser.md), Vellum engine, and the desktop engine in [Vellum](../guides/vellum.md) and [Sharing and conflicts](../guides/sharing-and-conflicts.md).
