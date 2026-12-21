# Vellum in the browser

`VellumDocumentEngine` from `@humanfactor/bindery-web-vellum`, short ID `vellum`, keeps documents in a [Vellum](https://github.com/sdybiec/Vellum) workspace in the browser (WEB-07). Your app edits a Sapwood model; Vellum's Sapwood binding, `@emf-vellum/sapwood`, records each change as the operation the desktop would record, and the workspace keeps, merges and sends them. URIs and actions are the desktop Vellum engine's, so a project shared from Eclipse opens in the browser and the other way round.

## Build Vellum's packages

Vellum's JavaScript packages are kept off npm, so you build them from source at the Vellum commit Bindery pins in [`releng/vellum-web.ref`](../../../releng/vellum-web.ref). [`releng/vellum-web.sh`](../../../releng/vellum-web.sh) checks that commit out into `.vellum/`, transpiles Vellum's merge engine to JavaScript, and builds `@emf-vellum/client`, `@emf-vellum/testkit` and `@emf-vellum/sapwood`, which `web-vellum/package.json` links by path. It needs Java 21, Maven and Node.js 22.18 or later.

```bash
releng/vellum-web.sh                 # once, and again whenever vellum-web.ref changes
npm ci --prefix web-vellum
npm --prefix web-vellum test
```

`VELLUM_DIR` builds in another checkout (default `.vellum`), and `VELLUM_URL` clones from another place. Taking a fix from Vellum is a change to the pinned commit. An app that uses the engine builds the same packages the same way and depends on them by path, as `examples/showcase-web/package.json` does.

## Wire up the engine

The engine doesn't talk to the server itself. You give it functions, built on `@emf-vellum/client`, through `VellumDocumentEngineOptions`:

| Option | Required | What you give |
| --- | --- | --- |
| `workspace(server, project)` | Yes | A new, unopened workspace for a project: its durable store (IndexedDB in a browser), its connection to the server and its engine worker. The engine checks it out or shares it. |
| `metamodel(server, project)` | Yes | The namespace URI the server records for the project (`projects.details(project).metamodel`), or null. Open reads the project against the package registered under it, and fails with [EDOC-201](../reference/errors.md#edoc-201) when there is none. |
| `watch(server, project, onVersion)` | No | A watch on the project's version events, built on `VersionEventStream`. Without it, documents aren't told of other users' commits. |
| `blobs(server)` | No | The server's blob store, as `transportBlobs` makes it. Without it, attachment values travel without their content and `attachments` is undefined. |
| `content(server, project)` | No | Two durable stores, `pending` and `cache`, as `IndexedDbBlobCache` keeps content. Without it, content is kept in memory, and content saved but not committed is lost when the page goes. |
| `policy` | No | The merge policy for Update and Sync; `AbortOnHardConflict` by default, so a conflict is the user's to decide |
| `branch` | No | The branch whose announcements count; `trunk` by default |
| `checkoutOnOpen`, `shareOnNew` | No | Both `true` by default (below) |
| `localMetamodels` | No | Where to keep the metamodel of projects that exist only locally, so they reopen after a page reload |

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
| Open | `engines.open(uri)` | Checks the project out, or resumes the workspace's copy with its saved changes pending. [EDOC-601](../reference/errors.md#edoc-601) if the server can't be reached. |
| Save | `document.save()` | Hands the edits since the last Save to the workspace, which keeps them pending; needs no server |
| Save As... | `document.saveAs(uri)` | Shares the model, unsaved changes included, as a new project on the same server; the document then is that project, with no undo history. Another server fails with EDOC-102. |
| Save On... | `engines.saveOn(document, uri, { confirm })` | A copy made by the target engine's New. Asks first ([EDOC-801](../reference/errors.md#edoc-801)), because the version history stays behind. |
| Commit | `document.commit(message)` | Saves, then sends what is pending as a new version. A stale base fails with [EDOC-703](../reference/errors.md#edoc-703). Does nothing when there's nothing to send. |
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

After a conflicting Update or Sync, `conflictCount` says how many elements conflict, and `conflicts()` lists them as `VellumConflict`s: the `element`, whether another user `deleted` it, and the elements `linked` to it, decided together. Unlike the desktop's `EDocumentConflict`, a `VellumConflict` doesn't carry the conflicting feature values. Resolve all at once, or element by element (SH-09):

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

## Attachments

With `blobs`, attachment content is a Vellum blob named by its SHA-256 digest, and a `File` node beside the model names each digest the model uses, as on the desktop (SH-05).

- `create` keeps the content in `pending`. Save names each new digest with a `File` node and needs no server. Content the document doesn't have fails Save with [EDOC-404](../reference/errors.md#edoc-404).
- Commit and Sync upload the content in `pending` first, then commit, then move it to `cache`. Content the server refuses as too large fails with EDOC-404, and nothing is committed.
- `read` takes content from `pending`, `cache`, the value's `data:` content or the New source, and otherwise fetches it from the server into `cache`; content nobody has fails with [EDOC-305](../reference/errors.md#edoc-305).
- `removeUnused()` deletes the `File` nodes of unused digests as a change the next Commit sends. The server keeps a blob while any version in the history names it.

## Not in the browser yet

Upgrading (SPI-05): a project under an older metamodel version can't be opened as an upgraded copy. Model segments other than the project ID.

## The browser showcase

`examples/showcase-web` is a worked example on both engines: libraries in the browser's private storage or a picked folder on XMI, and libraries shared through the Vellum server the desktop showcase runs on `localhost:47801`. It registers both engines in `src/showcase.ts`, wires Vellum in `src/vellum.ts`, shows element states and attachment covers in `src/Editor.tsx`, and offers Commit, Update, an Out of date notice and Keep Mine or Keep Theirs in `src/App.tsx`. Its test runs two browsers that share a library through that server. To run it, see [Try the showcase](../getting-started/showcase.md).

The rules are in [05-browser.md](../../../docs/spec/05-browser.md), Vellum engine, and the desktop engine in [Vellum](../guides/vellum.md) and [Sharing and conflicts](../guides/sharing-and-conflicts.md).
