# CDO

The CDO engine keeps documents as resources in [CDO](https://eclipse.dev/cdo/) repositories, reached with CDO's Net4j client from CDO 4.28 in Eclipse 2025-09. It is Bindery's online engine: each open document has its own transaction (ON-01), other users' commits reach it as they happen (ON-03), and objects load from the server only when they are reached (ON-04), so large models need no partitioning. A fragment adds an offline mode on CDO's workspaces.

## When to choose it

Choose CDO when a team works live on one shared model over a reliable connection: it refuses conflicting commits instead of merging them later (ON-02), lets users lock elements (ON-10), keeps history and branches (ON-06), and runs OCL queries on the server (ON-05).

If people need to work disconnected and merge later, consider [Vellum](vellum.md), or CDO's [offline mode](#offline-mode) below. Running a CDO server for Bindery is covered in [CDO server](../operate/cdo-server.md).

## Addresses

A CDO document's URI is `cdo://<server>/<repository>/<path>`: the server's host, and its port if not CDO's default 2036, then the repository name and the resource's path in the repository's resource tree, each segment percent-encoded (SPI-02).

| Form | Example |
| --- | --- |
| Document | `cdo://models.example.com/repo/orders` |
| Document in a folder | `cdo://models.example.com/repo/sales/2027/orders` |
| Document on another port | `cdo://localhost:47802/library/orders` (the showcase's demo server) |
| Repository, a namespace root | `cdo://models.example.com/repo` |

The namespace (SPI-01, SH-04) is the repository's resource tree: CDO folders are folders, and CDO resources are documents. Its roots are the repositories you name with `CdoDocumentEngine.addRepository(uri)` and those a document was created or opened in. The display name is the resource's name.

The engine connects over Net4j's TCP transport (`CdoDocumentEngine.TCP`). To connect another way, such as over SSL, construct the engine with your own `CdoDocumentEngine.Connector` and register it for `cdo` with `EDocumentEngines.register`.

## Bundles

| Bundle | What it adds |
| --- | --- |
| `com.humanfactor.emf.bindery.engine.cdo` | The engine, registered for `cdo` |
| `com.humanfactor.emf.bindery.engine.cdo.ui` | The Rollback command, the CDO engine icon and the lock overlays |
| `com.humanfactor.emf.bindery.engine.cdo.offline` | Optional fragment: offline mode, on CDO's workspaces, with an H2 database for the local copy |

The engine and its UI bundle are in `com.humanfactor.emf.bindery.feature`; the offline fragment isn't, so add it yourself if you use offline mode. It requires CDO's workspace, server and DB store bundles and H2, which online-only applications don't need.

## Actions

The engine keeps one session per server, repository and user, and each open document has its own transaction (ON-07).

| Action | On the CDO engine |
| --- | --- |
| New | Creates the resource in a new transaction, adds the root element, and commits |
| Open | Opens a transaction and loads the resource. A document already open is returned as it is (EDOC-105) |
| Save | Commits the transaction (ON-09) |
| Commit | `CdoDocument.commit`: the same as Save |
| Rollback | `CdoDocument.rollback()`: discards every uncommitted change |
| Save As... | Copies the model, with its uncommitted changes, into a new resource in the same repository and commits it. The copies get new object IDs. Another repository's URI fails with EDOC-102: use Save On... |
| Close | Save commits and Discard rolls back, releasing the document's locks either way; then the transaction closes |

A commit that conflicts with one another user made first is refused with EDOC-701, and the transaction keeps its changes. If the connection drops, the document keeps its changes and the engine connects again in the background; Save fails with EDOC-602 until the server can be reached again, and Save On... a local file keeps the edits.

If the connection drops while Save is committing, the server may already have the commit. Save asks before it sends anything again, so nothing is committed twice, and your own commit isn't reported as a conflict. After an EDOC-602, just save again: the document counts as unsaved until a Save or Rollback has settled it.

`isConnected()` tells whether the document has its connection, and listeners hear `connectionChanged` when it is lost and when it is back, with other users' changes brought in. The engine checks every 10 seconds that the server still answers; `CdoDocumentEngine.setCheckInterval(Duration)` changes that, and `Duration.ZERO` turns off both the check and connecting in the background. The engine never asks for a password by itself: if the server refuses the one it kept, the next Save asks.

### Changes and the user interface

CDO applies other users' commits on a thread of its own. A viewer that reads a list at that moment fails, for example with a `ConcurrentModificationException`. An application with a user interface therefore names its thread when it creates or opens a document:

```java
options.put(EDocument.OPTION_CHANGE_THREAD, new EDocumentDisplayThread(display));
```

Each commit then waits until the display gets to it, and comes in as a whole, with its notifications and `updated`. Save, Save As... and the branch actions bring in what they wait for themselves. Don't let the display's thread wait for an action on another thread without running its event loop: that action may be waiting for the display to apply a change.

`EDocumentDisplayThread` is in `com.humanfactor.emf.bindery.ui`; for another toolkit, implement `EDocumentChangeThread`. Generated editors do this by themselves.

### After a crash

Uncommitted changes are only in memory until Save. To keep them through a crash, pass a folder with `EDocument.OPTION_RECOVERY_FOLDER`:

```java
options.put(EDocument.OPTION_RECOVERY_FOLDER, new File(workArea, "recovery"));
options.put(EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER,
        (EDocumentRecoveryHandler) (question, time) -> EDocumentRecoveryHandler.Decision.RESTORE);
```

The engine writes the changes there within about two seconds, and deletes them after Save, Rollback or Close. When the document is opened again after a crash, Open asks with EDOC-409 whether to restore or discard them. Restored changes are uncommitted, as before; where another user changed the same element meanwhile, it is in conflict. Only the same user is asked, for the same branch.

Generated editors do all this by themselves, with a folder in the workspace. The files hold model content and aren't encrypted; see [Configure the engines](../operate/configuration.md#unsaved-edits) to move them or turn them off.

### Locks after a lost connection

The server releases your locks when the connection drops. Once it is back, the engine takes them again, unless another user changed, deleted or locked the element meanwhile. Listeners hear `locksLost` with those elements, and generated editors say so on the status line. If the server hasn't noticed yet that the old connection is gone, it keeps the locks for it: they show as locked under your own name until the server lets go, and then the engine takes them.

If another user deletes a document you have open, CDO empties it, and changes that weren't committed are lost. Listeners hear `deleted`, `CdoDocument.isDeleted()` is true, and the document stays open until you close it. Save, Save As... and Save On... fail with [EDOC-101](../reference/errors.md#edoc-101). Generated editors say so on the status line.

## Options

| Option | Type | Used by | What it does |
| --- | --- | --- | --- |
| `EDocument.OPTION_BRANCH` | `String` | New, Open | Opens the document on this branch, such as `MAIN/release`, rather than `MAIN`. A branch the repository doesn't have fails with EDOC-106 |
| `EDocument.OPTION_COMMIT_COMMENT` | `String` | Save, Commit | The comment the commit records |
| `EDocument.OPTION_CREDENTIAL_PROVIDER` | `EDocumentCredentialProvider` | New, Open, Save On... | Answers the server's sign-in (SH-07); a refused sign-in is EDOC-501 |
| `CdoDocumentEngine.OPTION_OFFLINE` | `Boolean` | New, Open | `true` opens the document in offline mode. Needs the offline fragment |
| `CdoDocumentEngine.OPTION_CHECKOUT_ON_OPEN` | `Boolean` | Open, offline mode | `false` fails Open with EDOC-108 when there is no local copy, rather than checking the repository out |

## Locks, history, branches and queries

These are reached from the document, and each returns null where it doesn't apply, so test for null:

- **Locks (ON-10).** `getLocks()` returns an `EDocumentLocks`. `getLockState(element)` is `NONE`, `YOURS` or `OTHERS`, and `getLockHolder(element)` names who holds another user's lock. `lock(elements, monitor)` takes a write lock on each element, waiting up to five seconds for one another user holds before failing with EDOC-704. `unlock(elements)` releases them, and so do Commit, Rollback and Close. Bindery takes no locks on its own.
- **Business keys (SH-10).** Where a reference's key policy says `conflict` or `reject`, Commit checks the lists you changed and fails with EDOC-708 if your changes give two elements the same key ([Elements with the same key](sharing-and-conflicts.md#elements-with-the-same-key-sh-10)). Keys compared across the whole document are checked only among the elements that are loaded. To cover the rest, and two users who commit at the same moment, [turn the check on in the server](../operate/cdo-server.md#business-keys).
- **History (ON-06).** `getHistory()` returns an `EDocumentHistory`, or null for a repository that keeps no audits. `getCommits(monitor)` lists the commits that changed the document, newest first, and `open(commit, options, monitor)` opens it read-only as that commit left it.
- **Branches (ON-06).** `getBranches()` returns an `EDocumentBranches`, or null for a repository that keeps no branches. It can `createBranch`, `switchTo` and `merge`; a merge reports conflicts in `getConflicts()` for the user to review and commit. Lists are merged by their elements, and an element that one branch moved stays where it was moved, with everything in it. You can go on editing before you resolve the conflicts; those edits are kept.
- **Server queries (ON-05).** `getQueries()` returns an `EDocumentQueries`, whose `query(expression, context, parameters, monitor)` runs an OCL expression on the server and loads only the matching elements. A server without CDO's OCL query handler, or an expression it can't evaluate, fails with EDOC-306.

Element states (SH-08) follow CDO's: `NEW`, `CHANGED`, `CONFLICT`, `NOT_LOADED` for a proxy not yet fetched, and `CLEAN`. When CDO reports a lock taken or released, listeners hear `locksChanged`; other users' commits arrive between `updating` and `updated` (SPI-11). See [Sharing and conflicts](sharing-and-conflicts.md).

## What a repository offers

History, branches and offline work need a repository set up for them. `CdoDocument.getRepository()` tells what an open document's repository offers, so an application can say why something is missing (ON-11):

```java
CdoRepository repository = document.getRepository();
if (!repository.offers(CdoRepository.Offer.HISTORY)) {
	// {supportingAudits=true}: what the server's administrator has to set
	Map<String, String> settings = repository.getMissingSettings(CdoRepository.Offer.HISTORY);
}
```

It returns null for an offline document, whose local copy doesn't know. `CdoDocumentEngine.getRepository(uri, options, monitor)` asks the server, for the address of a repository or of anything in it. For `OFFLINE`, your application needs the offline fragment as well.

## Feature maps

CDO can't store feature maps, which some models use for a list that mixes several features, often because they come from an XML Schema. New and Save On... refuse a model with one before anything is sent, and Save refuses an added element with one ([EDOC-408](../reference/errors.md#edoc-408)). The error names the feature. An empty feature map is refused too, but a class nobody uses in the document doesn't matter, and neither does a transient or derived feature map.

Use one ordinary list of a common supertype instead. A reading list with a feature map over `books` and `recordings` becomes a list of `Work`, which both extend. It keeps one order, as the feature map did.

## Attachments

Attachment content is kept as CDO binary resources named by their SHA-256 digest, in the repository's hidden folder `.bindery/attachments` (SH-05), so identical content is stored once per repository. CDO deletes no stored content, and the engine doesn't offer `removeUnused()`, online or offline. See [Attachments](attachments.md).

## Upgrading

When Open finds a document stored under an older version of its metamodel, it asks first (EDOC-202), then Cambium upgrades it and the upgraded objects replace the old ones in the document's transaction. Save commits the upgrade; Rollback, or Close with Discard, leaves the document as it was. The upgraded objects get new object IDs. See [Upgrading models](upgrading.md).

## Offline mode

The fragment `com.humanfactor.emf.bindery.engine.cdo.offline` adds an offline mode on CDO's workspaces. With it installed, New and Open given `CdoDocumentEngine.OPTION_OFFLINE` set to `true` work on a local copy of the repository, kept in an H2 database, so the document can be edited, saved, closed and opened again without the server (OFF-01, OFF-02). The URI is the same in both modes; online is the default. Without the fragment, asking for offline mode fails with EDOC-109.

```java
Map<String, Object> options = new HashMap<>();
options.put(CdoDocumentEngine.OPTION_OFFLINE, true);
options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, signIn); // your EDocumentCredentialProvider
EDocument document = EDocumentEngines.getDefault().open(uri, options, monitor);
```

The repository must make object IDs on the client (CDO's `idGenerationLocation` is `CLIENT`) and keep audits and branches; any other fails with EDOC-109 ([CDO server](../operate/cdo-server.md)). There is one local copy per server and repository, checked out from `MAIN`; choose its folder with `CdoDocumentEngine.setOfflineFolder(folder)`, or leave it in the bundle's data area. All offline documents of one repository share it, so Commit sends the saved changes of all of them as one commit.

| Action | Offline |
| --- | --- |
| New | Creates the resource in the local copy and commits locally; the server gets it with the next Commit |
| Open | Resumes the local copy without the server, or checks the repository out first |
| Save | Commits to the local copy; sends nothing |
| Commit | Saves, then sends the local copy's saved changes as one commit. A copy behind the server fails with EDOC-703: run Update first. A duplicate key to decide fails with EDOC-708 |
| Update | `CdoDocument.update`: brings the server's newer commits in, merged with the saved changes. A conflict leaves the copy untouched and fails with EDOC-702. So do duplicate keys the merge leaves, but with the server's changes merged |
| Sync | `CdoDocument.sync`: Update, then Commit. If another user commits in between, it tries again until `EDocument.OPTION_SYNC_TIMEOUT`, 30 seconds by default, then fails with EDOC-703 |
| Rollback | Discards edits since the last Save; saved changes stay |
| Checkout | `CdoDocumentEngine.checkout(uri, options, monitor)`: checks the repository out into a new local copy, replacing one already there after asking (EDOC-103) |

Commit, Update, Sync and Checkout connect for the action and disconnect after it; an unreachable server fails with EDOC-601 and leaves the local copy as it was. While the server can be reached, `CdoDocument.isOutOfDate()` says when it has commits the local copy hasn't taken.

Locks, history, branches and server queries belong to the online mode: `getLocks()`, `getHistory()`, `getBranches()` and `getQueries()` return null offline. Offline mode works on `MAIN` only, and a document that needs an upgrade fails Open offline with EDOC-109; open it online first.

## Commands and overlays

`com.humanfactor.emf.bindery.ui` puts Commit in the File menu and the Bindery toolbar for an open CDO document that isn't read-only, and Update and Sync too for an offline one: see [Commands in the Eclipse UI](sharing-and-conflicts.md#commands-in-the-eclipse-ui). `com.humanfactor.emf.bindery.engine.cdo.ui` adds Rollback after Commit; it asks before discarding the changes. A commit refused with EDOC-701 that left elements in conflict offers Resolve....

The editor tab shows the CDO engine icon with the Locked by you, Locked by someone else and Disconnected overlays. An offline document has no locks; its tab shows Pending commit while the local copy holds changes the server hasn't received, Out of date while the server has commits the local copy hasn't taken, and Conflict until an Update's conflicts are resolved.

## Errors you may see

| Code | When |
| --- | --- |
| [EDOC-102](../reference/errors.md#edoc-102) | Save As... to another repository |
| [EDOC-106](../reference/errors.md#edoc-106) | A branch the repository doesn't have |
| [EDOC-107](../reference/errors.md#edoc-107) | Creating a branch whose name is taken |
| [EDOC-109](../reference/errors.md#edoc-109) | Offline mode without the fragment, or on a repository not set up for it |
| [EDOC-306](../reference/errors.md#edoc-306) | A server query failed |
| [EDOC-408](../reference/errors.md#edoc-408) | The model has a [feature map](#feature-maps) |
| [EDOC-409](../reference/errors.md#edoc-409) | Open found unsaved edits that a crash left |
| [EDOC-501](../reference/errors.md#edoc-501) | The server refused the sign-in, or none was given |
| [EDOC-601](../reference/errors.md#edoc-601) | The server can't be reached |
| [EDOC-602](../reference/errors.md#edoc-602) | The connection dropped; the document keeps its changes |
| [EDOC-701](../reference/errors.md#edoc-701) | A commit conflicts with one another user made first |
| [EDOC-702](../reference/errors.md#edoc-702) | Offline Update found conflicts to resolve |
| [EDOC-703](../reference/errors.md#edoc-703) | Offline Commit from a copy behind the server |
| [EDOC-704](../reference/errors.md#edoc-704) | Another user holds a lock on an element |
| [EDOC-708](../reference/errors.md#edoc-708) | A commit would store a duplicate key that the key policy doesn't let through |
| [EDOC-804](../reference/errors.md#edoc-804) | The document links to documents outside its project, and nothing said to add them or leave the links out |

## See also

- [Sharing and conflicts](sharing-and-conflicts.md)
- [Moving documents](moving-documents.md): Save On... a local file keeps edits when the server is gone
- [CDO server](../operate/cdo-server.md) for operators
- Specification: [CDO engine](../../../docs/spec/02-engines.md#cdo-engine)
