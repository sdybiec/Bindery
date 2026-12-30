# EMFStore

The EMFStore engine keeps documents as projects on an [EMFStore](https://eclipse.dev/emfstore/) server, using the client of a [fork of EMFStore](https://github.com/sdybiec/org.eclipse.emf.emfstore.core) that runs on Java 21 and Eclipse 2025-09. It needs the fork's server, not EMFStore 1.9.0's. Like Vellum, it is offline-first: each project has a local copy, Save works without the server, and Commit, Update and Sync exchange changes with it (OFF-01).

## When to choose it

Choose EMFStore when your team already has its models there and wants Bindery's editors on them. For a new installation, prefer [Vellum](vellum.md), which does the same job and handles large models. EMFStore keeps a whole project in memory, so documents too large for memory belong on Vellum or [CDO](cdo.md).

Running the server is covered in [EMFStore server](../operate/emfstore-server.md).

## Addresses

An EMFStore project holds documents in folders. A document's address has the project's global ID, which the server gives it when it is shared, then the folders and the document's name. The port is left out when it is 8080 (SPI-02, DIR-01).

| Form | Use | Example |
| --- | --- | --- |
| `emfstore://<host>[:port]/<projectId>/<path>` | A document; New and Save As... add it to that project | `emfstore://models.example.com/_2HLeMPqPEfGNpMb1aG0G3w/sales/Orders` |
| `emfstore://<host>[:port]/new/<project name>/<path>` | New and Save As...: a document in a project to create | `emfstore://models.example.com/new/shop/sales/Orders` |
| `emfstore://<host>[:port]/new/<name>` | New and Save As...: a project to create with one document of the same name | `emfstore://models.example.com/new/orders` |
| `emfstore://<host>[:port]/local/<localId>/<path>` | A document of a project that isn't shared yet | `emfstore://models.example.com/local/<localId>/orders` |
| `emfstore://<host>[:port]/<projectId>` | A project, a container in the namespace | `emfstore://models.example.com/_2HLeMPqPEfGNpMb1aG0G3w` |
| `emfstore://<host>[:port]` | A server, a namespace root | `emfstore://localhost:47803` (the showcase's demo server) |

After New in a new project, the document's URI is the one with the project's global ID, so read it from `getURI()`. Any other form fails with EDOC-102. The display name is the document's name.

**Projects made before folders** hold one document, named after the project. Open still takes the project's own address while it holds that one document, so saved addresses go on working. Once it holds several, that address fails with EDOC-102. Update Bindery for everyone who uses a project before you add a second document to it: an older version shows the folders as if they were the model.

## Bundles

| Bundle | What it adds |
| --- | --- |
| `com.humanfactor.emf.bindery.engine.emfstore` | The engine, registered for `emfstore` |
| `com.humanfactor.emf.bindery.engine.emfstore.ui` | The Checkout and Share commands ([Commands and overlays](#commands-and-overlays)) |

None is in `com.humanfactor.emf.bindery.feature` yet; add them to your product by bundle ID. The engine requires the fork's client bundles and `org.eclipse.emf.emfstore.client.directory`, from its p2 site, `https://sdybiec.github.io/org.eclipse.emf.emfstore.core/releases/2.13.0/`. To upgrade stored projects, add the fork's `org.eclipse.emf.emfstore.migration.cambium` too ([Upgrading](#upgrading)).

## Setting up the client

EMFStore's client trusts a server only by a certificate it holds, and a new client holds none. Add each server before its first document opens:

```java
EmfStoreDocumentEngine engine = (EmfStoreDocumentEngine) EDocumentEngines.getDefault()
        .findEngine("emfstore").orElseThrow();
try (InputStream pem = Files.newInputStream(certificateFile)) {
    URI server = engine.addServer("models.example.com", 8080, pem);
}
```

`addServer(host, port, certificate)` takes the X.509 certificate, PEM or DER, names the server as a namespace root, and returns the server's URI. Calling it again replaces the certificate.

EMFStore has one client workspace per runtime. `EmfStoreDocumentEngine.setWorkspaceFolder(path)` chooses its folder, and must be called before the engine first reaches EMFStore; by default it is the engine bundle's data area.

## Several documents in one project

Documents of one project share one local copy (DIR-04). Each has its own editor, undo history and unsaved changes.

| Acts on the document | Acts on the project |
| --- | --- |
| Save, Undo, Close, Discard | Commit, Update, Sync, Share, Checkout |

- **Commit** saves the document, then sends every saved change in the project. Unsaved changes in other open documents stay with you. `getSynchronization().getPendingDocuments()` names the documents it would send.
- **Unsaved changes that belong together.** If you link Orders to a product you just added to Products, saving Orders alone would leave the link without a target. Save then asks to save Products too, with [EDOC-407](../reference/errors.md#edoc-407). Update, Sync and Share ask to save the project's other open documents first, because EMFStore merges saved and unsaved changes alike. Cancel changes nothing.
- **Links** between documents of a project are kept when you rename or move either one.
- **Links to installed content.** EMFStore can't store a link to an element of an installed metamodel or plug-in, such as an `EClass` in a registered package. A Commit with one fails; keep its name or namespace URI in an attribute instead.
- **Editing domain.** `AdapterFactoryEditingDomain.getEditingDomainFor(element)` can't tell the documents of a project apart, because they share a resource. Use `document.getEditingDomain()`. If you pass your own adapter factory, make it an `IEditingDomainProvider` that returns that domain.

## Actions

EMFStore records every change as an operation. Save writes the local copy with its operations and commits nothing; saved changes stay pending until Commit.

| Action | On the EMFStore engine |
| --- | --- |
| New | In an existing project, adds the document to the local copy, and the next Commit sends it. Under `new/`, creates a project in the local workspace with a copy of the root element and shares it. With sharing on New off, it stays local. If sharing fails, the new project is deleted |
| Open | Resumes the local copy, with its saved changes pending, or checks the project out. A local copy opens without the server when it can't be reached. Open never updates the copy |
| Save | Writes the local copy; commits nothing |
| Save As... | As New, with a copy of the model, unsaved and uncommitted changes included, in this project or another on the same server. Another server's URI fails with EDOC-102: use Save On... |
| Close | Save writes the local copy; Discard undoes the document's operations since its last Save. Close never commits |
| Commit | `EmfStoreDocument.commit`: saves, then sends the project's saved changes, with `EDocument.OPTION_COMMIT_COMMENT`. A copy behind the server fails with EDOC-703 |
| Update | `EmfStoreDocument.update`: brings in the server's newer versions and saves the local copy. A conflict leaves the copy untouched and fails with EDOC-702 |
| Sync | `EmfStoreDocument.sync`: Update, then Commit, with no other user's commit in between |
| Checkout | `EmfStoreDocumentEngine.checkout(uri, options, monitor)`: checks the project out and opens it; a local copy already there is replaced after asking (EDOC-103) |
| Share | `EmfStoreDocument.share`: publishes a local-only project with its documents; their URIs then name the project by global ID |

Edits made since the last Save are lost if the application stops without closing the document. Update and Checkout fetch large change sets in pages of at most 10,000 operations (OFF-07).

## Options and settings

| Option or setting | Default | What it does |
| --- | --- | --- |
| `EmfStoreDocumentEngine.OPTION_CHECKOUT_ON_OPEN` | `true` | With `false`, Open of a project with no local copy fails with EDOC-108, and your application calls `checkout` |
| `EmfStoreDocumentEngine.OPTION_SHARE_ON_NEW` | `true` | With `false`, New keeps the project in the local workspace; Commit, Update and Sync fail with EDOC-706 until `share` |
| `EmfStoreDocumentEngine.setPollInterval(Duration)` | `DEFAULT_POLL_INTERVAL`, five minutes | How often each open shared document asks for newer versions while the server can't announce them; `Duration.ZERO` turns change notification off |

Both options work for one call, or for every call through `setCheckoutOnOpen` and `setShareOnNew`.

## Sign-in

EMFStore's server always asks for a sign-in. The first call to a server asks the credential provider from `EDocument.OPTION_CREDENTIAL_PROVIDER`, up to three times, then fails with EDOC-501. The password stays in memory only, and a session that ended is signed in again with it. If the server refuses it, the call fails with EDOC-503, and the next call asks again (SH-07).

## Sharing and conflicts

- **Element states (SH-08).** Elements created or changed by pending operations, saved or not, are `NEW` or `CHANGED`, and clear on Commit. An element the last Update or Sync conflicted over is `CONFLICT`. The whole project is loaded, so nothing is `NOT_LOADED`.
- **Out of date.** The server announces each version another user makes; while it can't, the engine polls. When the server has a newer version, or refuses a Commit with EDOC-703, `EmfStoreDocument.isOutOfDate()` is true and listeners hear `serverChanged` (SPI-11). The document doesn't change until Update or Sync.
- **Several users at once.** Users who sync at the same moment wait in line on the server, so your application needs no retry loop. After `EDocument.OPTION_SYNC_TIMEOUT`, 30 seconds by default, Sync fails with EDOC-707 or EDOC-703 and your changes stay pending. Sync blocks the calling thread while it waits: pass a monitor your user can cancel. A Commit during another user's Sync waits on the server for up to two minutes, and can't be canceled.
- **Conflicts (SH-09).** After EDOC-702, `EmfStoreDocument.hasConflicts()` is true and `getConflicts().getConflicts()` lists each conflicting element with my value and the server's. EMFStore decides conflicting operations in groups, so `linked()` names the elements decided together. `resolve(choices, monitor)` runs Update again with your choices; it needs the server and leaves the kept changes pending for the next Commit. See [Sharing and conflicts](sharing-and-conflicts.md).
- **Business keys (SH-10).** Elements with the same `eKeys` are merged without asking, unless the reference's key policy says `conflict` or `reject` ([Elements with the same key](sharing-and-conflicts.md#elements-with-the-same-key-sh-10)). Only Bindery checks: the server accepts a duplicate that another EMFStore client commits. Bindery turns off EMFStore's own report of duplicate keys; start your application with `-Demfstore.duplicateKeys=report` to have it in the log too.

## History

`getHistory()` returns an `EDocumentHistory` for a shared document (ON-06, OFF-05), built from the server's versions of the project. It is null for a project that was never shared, for a closed document, and for a document showing an upgraded copy. Each call asks the server.

- `getCommits(monitor)` lists the versions that changed the document, from the one the local copy is based on back to the one that added it, newest first. Run Update to see versions other users committed since. Each `EDocumentCommit` has the version number as its ID, the time the server recorded it, the user name, and the comment: `OPTION_COMMIT_COMMENT`, "Committed by Bindery" if Commit had none, or EMFStore's "Initial commit" for the version Share or New made.
- `getCommits(element, monitor)` lists the versions that created the element or changed one of its features, and `getChanged(commit, monitor)` the document's elements a version created or changed, as they are now.
- `open(commit, options, monitor)` fetches that version from the server and opens it as a second, read-only document, which you close. It isn't a local copy, and Open of the same URI still returns the document you have. Update leaves it at its version.
- `getCounterpart(element, other)` finds the same element in another version, by EMFStore's model element ID, so you can compare a past version with now.

<!-- source: com.humanfactor.emf.bindery.engine.emfstore.tests/src/com/humanfactor/emf/bindery/engine/emfstore/tests/EmfStoreHistoryTest.java#emfstore-history -->
```java
EDocumentHistory history = emfStoreDocument.getHistory();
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

Locks, branches and server queries aren't offered through Bindery: `getLocks()`, `getBranches()` and `getQueries()` return null, and the history follows the branch the local copy is on. A shared document reports `EDocumentFeature.VERSION_HISTORY`, so Save On... asks before leaving the server's history behind (EDOC-801).

## Attachments

Attachment content is kept as files of the project through EMFStore's file transfer, named by SHA-256 digest (SH-05). Save hands new content to EMFStore's local cache and queues it for upload, so it works offline; Commit and Sync upload the queue before they commit. The engine doesn't offer `removeUnused()` yet. See [Attachments](attachments.md).

## Upgrading

The EMFStore fork's bundle `org.eclipse.emf.emfstore.migration.cambium` upgrades stored projects with Cambium (SPI-05). It finds the evolutions registered with Cambium's extension points. If your application registers an upgrader in code with `XmiUpgrading.getDefault()`, register it with `CambiumUpgraders.getDefault()` too, before the first New, Open, Checkout or `addServer`: local copies are upgraded when EMFStore's workspace starts. EMFStore uses the first migrator it finds, so leave the bundle out if your runtime has its own.

- **On the server**, an operator starts the server once in EMFStore's migration mode, which upgrades every stored project and its history ([EMFStore server](../operate/emfstore-server.md)).
- **On a client**, EMFStore upgrades each local copy with the bundle as its workspace starts, so it goes on updating and committing against the upgraded server. If one copy can't be upgraded, no EMFStore document opens (EDOC-301), and the message names the copy.
- **Before the server is upgraded**, Open of an older project asks first (EDOC-202) and shows an upgraded copy, read-only. Save As... to a new project stores it at the current version.

See [Upgrading models](upgrading.md).

## Commands and overlays

`com.humanfactor.emf.bindery.ui` puts Commit, Update and Sync in the File menu and the Bindery toolbar for an open EMFStore document that isn't read-only: see [Commands in the Eclipse UI](sharing-and-conflicts.md#commands-in-the-eclipse-ui).

`com.humanfactor.emf.bindery.engine.emfstore.ui` defines Checkout (`com.humanfactor.emf.bindery.engine.emfstore.ui.checkout`), which asks for a project on an EMFStore server, checks it out and opens it, and Share (`com.humanfactor.emf.bindery.engine.emfstore.ui.share`), enabled for a document that isn't shared. It places neither in a menu: an application that turns off checking out on Open or sharing on New adds them where it wants.

The editor tab shows the Pending commit, Out of date and Conflict overlays, and elements show their SH-08 state. No EMFStore engine icon is drawn yet, so the tab shows the Bindery product mark under the overlays.

## Errors you may see

| Code | When |
| --- | --- |
| [EDOC-102](../reference/errors.md#edoc-102) | A URI form the action doesn't take, the address of a project with several documents, or Save As... to another server |
| [EDOC-111](../reference/errors.md#edoc-111) | Deleting a document that others in the project link to |
| [EDOC-108](../reference/errors.md#edoc-108) | Open with checking out on Open off, and no local copy |
| [EDOC-301](../reference/errors.md#edoc-301) | A local copy can't be upgraded, so EMFStore's workspace doesn't start |
| [EDOC-404](../reference/errors.md#edoc-404) | Attachment content isn't at hand, or didn't upload |
| [EDOC-407](../reference/errors.md#edoc-407) | Other open documents of the project have unsaved changes, and nothing said to save or discard them too |
| [EDOC-501](../reference/errors.md#edoc-501) | The sign-in was refused or not given |
| [EDOC-503](../reference/errors.md#edoc-503) | The session ended, and the server refused the kept password |
| [EDOC-601](../reference/errors.md#edoc-601) | The server can't be reached |
| [EDOC-604](../reference/errors.md#edoc-604) | The server is in maintenance, or its disk is almost full, and it takes no changes. Update still works; commit later |
| [EDOC-702](../reference/errors.md#edoc-702) | Update or Sync found conflicts to resolve |
| [EDOC-703](../reference/errors.md#edoc-703) | Commit from a copy behind the server |
| [EDOC-705](../reference/errors.md#edoc-705) | The server was upgraded or restored to an older state, and the local copy isn't a copy of that |
| [EDOC-707](../reference/errors.md#edoc-707) | Another user was syncing the whole time Sync or Commit could wait |
| [EDOC-706](../reference/errors.md#edoc-706) | Commit, Update or Sync of a document that isn't shared yet |
| [EDOC-708](../reference/errors.md#edoc-708) | Commit or Sync would send a duplicate key that the key policy doesn't let through |
| [EDOC-804](../reference/errors.md#edoc-804) | The document links to documents outside its project, and nothing said to add them or leave the links out |

## See also

- [Vellum](vellum.md), the other offline engine
- [Sharing and conflicts](sharing-and-conflicts.md)
- [EMFStore server](../operate/emfstore-server.md) for operators
- Specification: [EMFStore engine](../../../docs/spec/02-engines.md#emfstore-engine)
