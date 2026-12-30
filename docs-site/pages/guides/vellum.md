# Vellum

The Vellum engine keeps documents as projects on [Vellum](https://github.com/sdybiec/Vellum) servers, Bindery's offline-first model repository. Each document has a local copy on the user's computer, so Save, Close and Open work without the server, and Commit, Update and Sync exchange changes with it when the user chooses (OFF-01).

## When to choose it

Choose Vellum when a team shares models but people need to keep working while disconnected, and merge later. Vellum keeps every version of a project (OFF-05), reports which elements are new, changed or in conflict (SH-08), and helps the user resolve conflicts element by element (SH-09).

For a team that works live on one model with locks and transactions, use [CDO](cdo.md). If you already run an EMFStore server, use [EMFStore](emfstore.md). Running the server itself is covered in [Vellum server](../operate/vellum-server.md).

!!! note
    For now, a Bindery document is a whole Vellum project holding one model. Projects that hold several models in folders can't be opened yet.

## Addresses

A Vellum document's URI is `vellum://<server>/<project>/<model>`: the server's host, and its port if not 8080, then the project ID and the model, each segment percent-encoded (SPI-02). Because a document is a whole project, the model segment is the project ID; any other model segment fails with EDOC-101.

| Form | Example |
| --- | --- |
| Document | `vellum://models.example.com/orders/orders` |
| Document on another port | `vellum://localhost:47801/orders/orders` (the showcase's demo server) |
| Server, a namespace root | `vellum://models.example.com` |

The engine reaches `vellum://<server>` at `http://<server>`. To connect another way, such as over HTTPS, give the engine a `VellumDocumentEngine.Connector`. The namespace (SPI-01) lists each server's projects as documents; its roots are the servers you name with `VellumDocumentEngine.addServer(uri)` and those a document was created or opened on. The display name is the model's name.

## Bundles

| Bundle | What it adds |
| --- | --- |
| `com.humanfactor.emf.bindery.engine.vellum` | The engine, registered for `vellum` |
| `com.humanfactor.emf.bindery.engine.vellum.ui` | The Checkout and Share commands and the Vellum engine icon |

Both are in `com.humanfactor.emf.bindery.feature`. The engine requires Vellum's client bundles from Vellum 1.11.0 on Maven Central, and the XMI engine, whose Cambium upgraders it uses.

## Actions

Save writes the local copy and commits nothing, so it works offline. The changes it keeps stay pending until Commit sends them:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#vellum-commit -->
```java
shared.save(Map.of(), monitor); // keeps the change on this computer; works offline
EDocumentSynchronization synchronization = shared.getSynchronization(); // null on XMI
if (synchronization != null && synchronization.isCommitNeeded()) {
    synchronization.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Rename the library"), monitor);
}
```

| Action | On the Vellum engine |
| --- | --- |
| New | Shares a new project on the server, seeded with the root element. With sharing on New off, creates it in the local workspace only. Asks first (EDOC-103) if a local copy is already there |
| Open | Resumes the local copy, with its saved changes pending, or checks the project out if there is none. With the server reachable, a copy with no saved changes is first brought up to date. Without the server, the copy opens as last saved |
| Save | Writes the local copy and its pending changes; sends nothing |
| Save As... | Shares a copy of the model, with its unsaved and uncommitted changes, as a new project on the same server, or, after asking (EDOC-103), as an existing project's next version. Another server's URI fails with EDOC-102: use Save On... |
| Close | Save writes the local copy; Discard writes nothing, so the copy keeps its last save. Close never commits |
| Commit | `VellumDocument.commit`: saves, then sends the pending changes as a new version. A copy behind the server fails with EDOC-703: run Update first |
| Update | `VellumDocument.update`: brings in the server's newer versions. A conflict leaves the copy untouched and fails with EDOC-702 |
| Sync | `VellumDocument.sync`: Update, then Commit |
| Checkout | `VellumDocumentEngine.checkout(uri, options, monitor)`: checks the project out and opens it. A local copy already there is replaced after asking (EDOC-103) |
| Share | `VellumDocument.share`: publishes a document that exists only locally as its project's first version |

Edits made since the last Save are lost if the application stops without closing the document, as with the XMI engine.

## Options and settings

| Option | Type | Default | What it does |
| --- | --- | --- | --- |
| `VellumDocumentEngine.OPTION_CHECKOUT_ON_OPEN` | `Boolean` | `true` | With `false`, Open of a project with no local copy fails with EDOC-108, and your application calls `checkout` |
| `VellumDocumentEngine.OPTION_SHARE_ON_NEW` | `Boolean` | `true` | With `false`, New makes a project in the local workspace only. Commit, Update and Sync fail with EDOC-706 until `share` publishes it |
| `EDocument.OPTION_COMMIT_COMMENT` | `String` | "Committed by Bindery" | The comment Commit and Sync record with the new version; given to Open, it is the document's default |
| `EDocument.OPTION_SYNC_TIMEOUT` | `Duration` | 30 seconds | How long Sync waits while other users are syncing or commit first; given to Open, it is the document's default |
| `EDocument.OPTION_CREDENTIAL_PROVIDER` | `EDocumentCredentialProvider` | none | Answers the server's sign-in (SH-07); without one, a server that asks fails with EDOC-501 |

The two engine options work for one call, or for every call when you set them on the engine with `setCheckoutOnOpen` and `setShareOnNew`. Most applications leave both on and need no Checkout or Share commands.

The local workspace is in the engine bundle's data area by default, one folder per server and project. To choose another folder or connector, construct the engine yourself with `new VellumDocumentEngine(engines, connector, workspaceFolder)` and register it for `vellum` with `EDocumentEngines.register`.

## Sharing and conflicts

- **Element states (SH-08).** `getObjectState` returns `NEW` or `CHANGED` for elements the pending changes created or changed, saved or not, so states survive Save, Close and Open and clear on Commit. An element the last Update or Sync conflicted over is `CONFLICT`. The engine loads the whole model, so no element is `NOT_LOADED`.
- **Out of date.** While connected, an open document watches its project. When the server has a version the local copy isn't based on, `VellumDocument.isOutOfDate()` is true and listeners hear `serverChanged` (SPI-11). The document doesn't change until Update or Sync. Watching is best effort: offline, it is simply off.
- **Conflicts (SH-09).** After an Update or Sync fails with EDOC-702, `getConflicts().getConflicts()` lists each conflicting element with my value and the server's for each feature both changed. `resolve(choices, monitor)` merges the server's versions in, keeping theirs for elements resolved `KEEP_THEIRS` and mine on top of theirs for the rest. Elements that conflict with the same incoming change are decided together (`linked()`). Resolving needs the server and leaves the kept changes pending for the next Commit. See [Sharing and conflicts](sharing-and-conflicts.md).
- **Business keys (SH-10).** Elements with the same `eKeys` are merged without asking, unless the reference's key policy says `conflict` or `reject` ([Elements with the same key](sharing-and-conflicts.md#elements-with-the-same-key-sh-10)). Until this version, Vellum's merge asked about each one.
- **Several users at once.** Sync waits while another user is syncing, and tries again if one commits first, so your application needs no retry loop. After `OPTION_SYNC_TIMEOUT` it fails with EDOC-707 or EDOC-703 and your changes stay pending. Sync blocks the calling thread while it waits: pass a monitor your user can cancel. Commit doesn't wait: while another user is syncing, it fails with EDOC-707.
- **Different history.** A local copy opened offline is checked against the server's history by the first Commit, Update or Sync. A copy from another history fails with EDOC-705, sends nothing and keeps its changes. With the server reachable, Open checks first: if the copy has saved changes that weren't committed, Open itself fails with EDOC-705 and leaves the copy as it was. To get at those changes, open the document without a connection to the server and use Save On.... Checkout replaces the copy, after asking.
- **Deleted project.** If the project was deleted from the server, a local copy with saved changes that weren't committed still opens, and Save On... keeps them elsewhere. Commit, Update and Sync fail with EDOC-101 and send nothing. Without such changes, Open fails with EDOC-101.

Vellum doesn't offer element locks or server queries through Bindery: `getLocks` and `getQueries` return null. It has branches (see Branches below). The server keeps every version, which `getHistory` offers (see History below); a shared document reports `EDocumentFeature.VERSION_HISTORY` in `getFeatures()`, so Save On... to another engine asks before leaving that history behind (EDOC-801).

## History

`getHistory()` returns an `EDocumentHistory` for a shared document (ON-06, OFF-05), built from the server's versions of the project. It is null for a project that was never shared, for a closed document, and for a document Open shows as an upgraded copy ([Upgrading](upgrading.md)). Each call asks the server; without it, the calls fail with [EDOC-601](../reference/errors.md#edoc-601).

- `getCommits(monitor)` lists every version from the one the local copy is based on back to the first, newest first. Run Update to see versions other users committed since. Each `EDocumentCommit` has the Vellum version ID as its ID, and the time, user and comment the version's log message records: the time it was committed, the user name Bindery signed in with, and `OPTION_COMMIT_COMMENT`, "Committed by Bindery" if Commit had none, or "Created by Bindery" for the version New shared.
- `getCommits(element, monitor)` lists the versions that created the element or changed one of its features, and `getChanged(commit, monitor)` the document's elements a version created or changed, as they are now. Both fetch each version's operations from the server, one request per version.
- `open(commit, options, monitor)` checks that version out from the server and opens it as a second, read-only document, which you close. It isn't a local copy, and Open of the same URI still returns the document you have. Update leaves it at its version.
- `getCounterpart(element, other)` finds the same element in another version, by its Vellum element ID, so you can compare a past version with now.

<!-- source: com.humanfactor.emf.bindery.engine.vellum.tests/src/com/humanfactor/emf/bindery/engine/vellum/tests/VellumHistoryTest.java#vellum-history -->
```java
EDocumentHistory history = vellumDocument.getHistory();
if (history != null) {
    EDocumentCommit previous = history.getCommits(monitor).get(1);
    EDocument then = history.open(previous, Map.of(), monitor);
    try {
        EObject before = history.getCounterpart(element, then); // null if it didn't exist yet
        compare(before, element);
    } finally {
        then.close(EDocument.UnsavedChanges.DISCARD, Map.of(), monitor);
    }
}
```

The history follows the branch the document is on. A commit that merged another branch says so: `EDocumentCommit.isMerge()`.

### Versions from before a migration

After an operator migrates a project to a newer version of its metamodel, the versions before the migration stay in the history, stored under the older version. The server records which metamodel each version was stored under (Vellum 1.3.0 on), and `open(commit, options, monitor)` reads each version under its own. A version stored under an older version than the project records now opens upgraded (SPI-05), as Open shows a project not yet migrated: Bindery checks it out under the older version's packages, which your Cambium upgrader supplies, and upgrades it in memory. It doesn't ask first ([EDOC-202](../reference/errors.md#edoc-202)), because a past version is read-only anyway. The document reports `isUpgradeNeeded()`, its elements keep their Vellum element IDs, so `getCounterpart` still pairs them with now, and its own history stops at its version.

- A failed upgrade fails `open` with [EDOC-203](../reference/errors.md#edoc-203), a version newer than your upgraders know with [EDOC-204](../reference/errors.md#edoc-204), and cancelling the upgrade's progress with EDOC-202.
- With no upgrader for that version, the version opens as stored if its metamodel is installed, and fails with [EDOC-201](../reference/errors.md#edoc-201) if not.
- A version the server recorded no metamodel for is read with the document's own, unless the project was migrated since; then `open` fails with [EDOC-301](../reference/errors.md#edoc-301). That happens only for a project migrated on a server older than Vellum 1.3.0: later ones record the metamodel they migrate from.

## Branches

A project's branches (ON-06) let people work apart and merge later. Every project starts with `trunk`. `getBranches()` returns an `EDocumentBranches`, or null for a document that isn't shared, and `EDocument.OPTION_BRANCH` opens a project on another branch.

<!-- source: com.humanfactor.emf.bindery.engine.vellum.tests/src/com/humanfactor/emf/bindery/engine/vellum/tests/VellumBranchesTest.java#vellum-branches -->
```java
EDocumentBranches branches = vellumDocument.getBranches();
if (branches != null) {
    branches.switchTo(branches.createBranch("draft", null, monitor), monitor);
    edit(vellumDocument); // and commit, any number of times
    vellumDocument.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Draft"), monitor);

    branches.switchTo("trunk", monitor);
    branches.merge("draft", monitor); // fails with EDOC-702 if there are conflicts to resolve
    vellumDocument.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Merge the draft"), monitor);
}
```

- **Each branch has its own local copy**, with its own uncommitted changes. `switchTo` saves the document and leaves its changes on the branch they were made on, so you needn't ask the user about them (`isKeptPerBranch()` is true). A branch the document has been on opens without the server.
- **A new branch** starts at the version the local copy is based on, or at a past commit you pass. Uncommitted changes aren't in it.
- **A merge** brings in what the other branch did since the two last met, as uncommitted changes. If both changed the same value, nothing is merged and `merge` fails with EDOC-702; show the conflicts as you do for Update, and `resolve` merges. Duplicate keys are asked about in the same way.
- **Commit the merge**, even if it changed nothing: the commit records it, so that the next merge brings only what is newer. Until then, merging a third branch fails with EDOC-709.
- **After a switch** the document has another root resource, as after Save As..., so set your viewers' input again when listeners hear `updated`.

## Attachments

Attachment content is kept as Vellum blobs, named by the same SHA-256 digest as everywhere in Bindery (SH-05). Save keeps new content in the local workspace, so it works offline, and Commit and Sync upload it before committing. Reading content the workspace doesn't have fetches it from the server. `removeUnused()` removes content no value uses from the project, as a change the next Commit sends; the server keeps the blobs while its history names them. See [Attachments](attachments.md).

## Upgrading

A Vellum project is upgraded on the server, by an operator, not by a client (SPI-05). When Open finds a project stored under an older metamodel version than your application's, it asks first (EDOC-202), then shows an upgraded copy, read-only, with no local copy. Save As... to a new project on the same server stores that copy at the current version. The server refuses commits from a different metamodel than the project records.

After the server is upgraded, Open replaces a local copy from before. Uncommitted changes in it are upgraded with your Cambium upgrader and stay uncommitted in the new copy, so you can go on and commit them. If they can't all be carried, because they conflict with an earlier commit or the new version has no place for one, the copy is kept, and Open asks with [EDOC-206](../reference/errors.md#edoc-206), whose message says why. Continue opens an upgraded copy, read-only: use Save As... to a new project to keep those changes, or Checkout to discard them. A document that was open during the upgrade must be closed and opened again: Update fails with [EDOC-301](../reference/errors.md#edoc-301) and says so. See [Upgrading models](upgrading.md).

## Moving documents in

Save On... copies any document into a new Vellum project. Here an XMI document moves to the showcase's demo server, signing in as the server asks:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#save-on -->
```java
Map<String, Object> options = new HashMap<>(demoSignIn()); // signs in as the server asks (SH-07)
options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
EDocument shared = local.saveOn(vellum, options, monitor);
// local is closed now; go on with shared, which lives on the Vellum server.
```

## Commands and overlays

`com.humanfactor.emf.bindery.ui` puts Commit, Update and Sync in the File menu and the Bindery toolbar for an open Vellum document that isn't read-only: see [Commands in the Eclipse UI](sharing-and-conflicts.md#commands-in-the-eclipse-ui).

`com.humanfactor.emf.bindery.engine.vellum.ui` defines Checkout (`com.humanfactor.emf.bindery.engine.vellum.ui.checkout`) and Share (`com.humanfactor.emf.bindery.engine.vellum.ui.share`), but places neither in a menu: an application that turns off checking out on Open or sharing on New adds them where it wants.

The editor tab shows the Vellum engine icon with the Pending commit, Conflict and Out of date overlays, and elements show their SH-08 state.

## Errors you may see

| Code | When |
| --- | --- |
| [EDOC-101](../reference/errors.md#edoc-101) | No such project on the server, or a model segment that isn't the project ID |
| [EDOC-102](../reference/errors.md#edoc-102) | Save As... to another server's URI |
| [EDOC-106](../reference/errors.md#edoc-106) | A branch the project doesn't have |
| [EDOC-107](../reference/errors.md#edoc-107) | Creating a branch whose name is taken |
| [EDOC-108](../reference/errors.md#edoc-108) | Open with checking out on Open off, and no local copy |
| [EDOC-201](../reference/errors.md#edoc-201) | The project's metamodel isn't installed |
| [EDOC-206](../reference/errors.md#edoc-206) | The project was upgraded on the server, and the local copy's uncommitted changes can't be carried across |
| [EDOC-401](../reference/errors.md#edoc-401) | The server refused a commit, such as from a different metamodel |
| [EDOC-404](../reference/errors.md#edoc-404) | Attachment content isn't at hand, or the server refused it as too large |
| [EDOC-501](../reference/errors.md#edoc-501) | The server needs a sign-in, and none was given |
| [EDOC-601](../reference/errors.md#edoc-601) | The server can't be reached |
| [EDOC-603](../reference/errors.md#edoc-603) | The server didn't answer in time |
| [EDOC-604](../reference/errors.md#edoc-604) | The project is closed for maintenance, such as an upgrade. Update still works; commit later |
| [EDOC-702](../reference/errors.md#edoc-702) | Update, Sync or a branch merge found conflicts to resolve |
| [EDOC-703](../reference/errors.md#edoc-703) | Commit from a copy behind the server |
| [EDOC-705](../reference/errors.md#edoc-705) | The local copy isn't a copy of what the server holds |
| [EDOC-706](../reference/errors.md#edoc-706) | Commit, Update or Sync of a document that isn't shared yet |
| [EDOC-708](../reference/errors.md#edoc-708) | Commit or Sync would send a duplicate key that the key policy doesn't let through |
| [EDOC-709](../reference/errors.md#edoc-709) | Merging a third branch before the last merge is committed |
| [EDOC-804](../reference/errors.md#edoc-804) | The document links to documents outside its project, and nothing said to leave the links out |

## See also

- [Sharing and conflicts](sharing-and-conflicts.md)
- [Moving documents](moving-documents.md)
- [Vellum server](../operate/vellum-server.md) for operators
- [Vellum in the browser](../browser/vellum.md)
- Specification: [Vellum engine](../../../docs/spec/02-engines.md#vellum-engine)
