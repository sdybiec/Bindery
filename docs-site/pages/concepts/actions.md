# Actions

Bindery's actions are the ones users know from every desktop application. Every engine implements the base set the same way, so an editor written against them works on any engine (SPI-03, SPI-09, SPI-10).

## The base actions

| Action | API | What it does |
| --- | --- | --- |
| New | `EDocumentEngines.create(uri, root, options, monitor)` | Creates a document at `uri` holding `root`, stores it, and returns it open. If a document is already there, asks first ([EDOC-103](../reference/errors.md#edoc-103)). |
| Open | `EDocumentEngines.open(uri, options, monitor)` | Opens the document at `uri`. Asks before upgrading an older one ([EDOC-202](../reference/errors.md#edoc-202)). |
| Save | `document.save(options, monitor)` | Stores the document's changes where it lives. |
| Save As... | `document.saveAs(uri, options, monitor)` | Stores the document under a new URI on the same engine. The open document takes the new URI. |
| Close | `document.close(unsavedChanges, options, monitor)` | Closes the document, first saving or discarding its unsaved changes as `UnsavedChanges.SAVE` or `DISCARD` says. |
| Save On... | `document.saveOn(uri, options, monitor)` | Stores a copy on the engine that owns `uri`'s scheme, such as from a file to a CDO repository, and returns the new document. The original closes. |
| Open From... | `EDocumentEngines.open(uri, options, monitor)` | Opens a document from any configured engine. In the UI it's a command that lets the user browse every engine's namespace. |

Every action takes an options map, such as `EDocument.OPTION_WARNING_HANDLER` to answer warnings ([Errors and warnings](errors-and-warnings.md)), and an EMF `Monitor` that reports progress and can cancel. [Options](../reference/options.md) lists them all.

### Opening read-only

Open with `EDocument.OPTION_READ_ONLY` set to `true` opens a document that can't be saved: `isReadOnly()` is true, the editing domain treats its resources as read-only, and Save fails with [EDOC-402](../reference/errors.md#edoc-402). Save As... writes a new document that isn't read-only. A document that needs an upgrade opens upgraded in memory, without asking, and is never written over the original ([Upgrading documents](../guides/upgrading.md)).

## What "saved" means on each engine

| Engine | Save writes | Others see the change |
| --- | --- | --- |
| XMI | The files on disk: every changed partition and attachment | When they open the file |
| Vellum, EMFStore | The local copy on this computer, with its changes pending; works offline | After Commit |
| CDO | A commit of the document's transaction to the repository | At once, pushed to open documents |
| CDO, offline mode | A commit to the local copy | After Commit |

## Closing with unsaved changes

Close never discards changes silently. When a document has unsaved changes, the UI asks Save, Discard or Cancel, and your code passes the choice to `close`:

| Engine | Save, then close | Discard, then close | If saving fails |
| --- | --- | --- | --- |
| XMI | Writes every changed partition and attachment, then unloads | Unloads; files on disk are unchanged | Close is cancelled; the document stays open with its changes |
| Vellum, EMFStore | Saves to the local copy; doesn't commit to the server | Reverts to the last local save | Close is cancelled |
| CDO | Commits the transaction, releases the user's locks, and closes it | Rolls the transaction back, releases the user's locks | Close is cancelled; retry, resolve the conflict, or Save On... a local file |
| CDO, offline mode | Commits the transaction to the local copy | Rolls the transaction back; the local copy keeps the last save | Close is cancelled |

On Vellum and EMFStore, changes saved locally but not committed stay in the local copy after Close, and show as pending the next time the document opens. Shutting down an Eclipse application closes every open document, with one prompt that lists each document with unsaved changes.

## Actions of the sharable engines

Vellum, EMFStore and the CDO engine's offline mode keep a local copy of each document, so they add actions that move changes between the copy and the server (OFF-01):

| Action | What it does |
| --- | --- |
| Checkout | Copies a shared document into the local workspace |
| Share | Publishes a local document to the server for the first time |
| Commit | Sends local changes to the server as a new version |
| Update | Brings the server's newer changes into the local copy |
| Sync | Runs Update, then Commit |

The online CDO engine adds Commit and Rollback for its transaction. `EDocument.getSynchronization()` returns Share, Commit, Update and Sync as an `EDocumentSynchronization`, the same on every engine with a server and `null` on XMI; Checkout is on the engine, and Rollback on `CdoDocument`. `com.humanfactor.emf.bindery.ui` adds Commit, Update and Sync to the File menu and the Bindery toolbar, and the CDO UI bundle Rollback; the Vellum and EMFStore UI bundles define Checkout and Share for an application to place.

By default Open checks a document out when there's no local copy, and New shares the new document, so most applications never call Checkout or Share. [Sharing and conflicts](../guides/sharing-and-conflicts.md) explains Commit, Update and conflicts; the engine guides give each engine's exact mapping.

Here a document moved to a Vellum server is saved and committed:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#vellum-commit -->
```java
shared.save(Map.of(), monitor); // keeps the change on this computer; works offline
EDocumentSynchronization synchronization = shared.getSynchronization(); // null on XMI
if (synchronization != null && synchronization.isCommitNeeded()) {
    synchronization.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Rename the library"), monitor);
}
```

## In the Eclipse UI

`com.humanfactor.emf.bindery.ui` puts the actions in an application's menus and toolbars: a [generated editor](../guides/generated-editors.md) gets New, Open, Save, Save As... and Close, and the bundle adds Save On... and Open From... to the File menu, along with a list of recent documents on every engine. The choosers and confirmations it shows are interfaces (`EDocumentLocationChooser`, `EDocumentCloseConfirmer`), so the same actions run without dialogs in tests and headless code.
