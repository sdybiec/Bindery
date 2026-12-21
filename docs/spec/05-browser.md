# Bindery in the browser

Bindery for browser apps offers the EDocument API in TypeScript, over Sapwood, EMF for TypeScript (00-overview.md, Sapwood). It has an XMI engine and a Vellum engine (below).

| ID | Requirement |
| --- | --- |
| WEB-01 | Offers the actions of the base SPI (01-base-spi.md) under the same names, with the same EDOC codes and messages, as asynchronous calls: each returns a promise and never blocks. |
| WEB-02 | Finds a document's engine by its URI's scheme, as SPI-03 does, and fails with EDOC-104 when no engine serves it. |
| WEB-03 | Reads and writes XMI that the desktop's XMI engine reads and writes, byte for byte (00-overview.md, Sapwood, Documents). |
| WEB-04 | Stores XMI documents in the browser's private file system, in files the user picks, and in memory, and reads them over http(s). |
| WEB-05 | Edits through Sapwood's editing domain and command stack, so every change can be undone and the document knows when it has unsaved changes. |
| WEB-06 | Never overwrites a document that changed in storage after it was read or last saved. |
| WEB-07 | Keeps Vellum documents in a Vellum workspace in the browser, through Vellum's Sapwood binding, with the desktop's Vellum actions and URIs (02-engines.md, Vellum engine). |

## Package

The browser API is the `web/` package, `@humanfactor/bindery-web`, which also holds the error catalog and the icons (00-overview.md, Sapwood). It isn't published. It depends on Sapwood's published packages `@emf-sapwood/core`, `@emf-sapwood/xmi`, `@emf-sapwood/edit` and `@emf-sapwood/storage`, each at exactly the version its `package.json` names, and on nothing else. It runs in browsers and in Node.js 22.18 or later, where its tests run.

## The API (WEB-01, WEB-02)

The names follow the Java API: `EDocumentEngines`, `EDocumentEngine`, `EDocument`, `EDocumentException` and `UnsavedChanges`.

- **Engines.** An app creates an `EDocumentEngines` and registers each engine for the schemes it serves. `create(uri, root, options)` and `open(uri, options)` find the engine by the URI's scheme (EDOC-104).
- **Documents.** An `EDocument` has the URI, display name, engine, root resource, root, editing domain and command stack of the Java one, and `isOpen`, `isSaveNeeded` and `isReadOnly`. `save()`, `saveAs(uri)`, `saveOn(uri)` and `close(unsavedChanges)` return promises. Save On... to another engine's URI goes through `EDocumentEngines.saveOn(document, uri, options)`, which finds that engine by the URI's scheme (EDOC-104). Listeners hear `saved`, `dirtyChanged` and `closed`, and a shared document's `serverChanged` (Vellum engine, Change notification) and `statesChanged` (Vellum engine, Element state). `objectState(object)` gives an element's sharing state (SH-08) as Java's `EDocumentObjectState` names it (`NEW`, `CLEAN`, `CHANGED`, `CONFLICT`, `NOT_LOADED`), or null for an engine that doesn't share, such as XMI, and for an object outside the document. A document's `attachments` is its `EDocumentAttachments`, where the engine keeps content in the browser (XMI engine, Attachments).
- **Attachments (FS-04).** Attachment values are `EDocumentAttachment` objects: digest, size, media type and optional file name, read from and written as the desktop's two text forms (02-engines.md, Attachments, Text form), for every registered version of Bindery's types package. `EDocumentAttachments` has the desktop's `create(content, mediaType, name)`, which takes a `Blob`, `Uint8Array` or `ArrayBuffer`, `read(value)`, which resolves to a `Blob` of the value's media type, `contains(value)`, `canRemoveUnused()`, and `removeUnused()`, which resolves to how many contents it removed and their total size in bytes (`EDocumentAttachmentsRemoved`, the desktop's `EDocumentAttachments.Removed`) and rejects with an `Error` where the desktop throws `IllegalStateException` or `UnsupportedOperationException`. The `contentSource` option of New is the desktop's `OPTION_CONTENT_SOURCE`.
- **Errors.** A failed action rejects with an `EDocumentException` carrying its EDOC code, its values and the message `@humanfactor/bindery-web` fills from the catalog, the same text the desktop shows (03-errors.md, Localizable messages). A programming error, such as an action on a closed document, throws an ordinary `Error`.
- **Asking the user.** Where the desktop asks through the warning handler (SPI-10), the browser takes an asynchronous `confirm(diagnostic)` option that resolves to whether to go ahead. Without one, the action doesn't go ahead and fails with the warning's code.
- **Already open.** One `EDocumentEngines` holds at most one open document per URI; opening or creating a second fails with EDOC-105.
- **Metamodels.** Documents are read against the packages registered in Sapwood's global package registry, as EMF reads against `EPackage.Registry.INSTANCE`. An app registers its packages there before opening documents.

## XMI engine

The browser's XMI engine, `XmiDocumentEngine`, has the short ID `xmi`, like the desktop's.

### Storage (WEB-04)

| Scheme | Where the document is | Writable |
| --- | --- | --- |
| `opfs:` | The browser's Origin Private File System, by path: `opfs:/projects/orders.library` | Yes |
| `picked:` | A file or folder the user picked. The app registers the file handle it got from the browser's file picker (`pick`), or the folder handle it got from the folder picker (`pickFolder`), with the engine and is given the URI to open it by; documents in a picked folder are named by their path in it, as `picked:/2/orders.library`. | Yes, once the browser grants write access to the handle |
| `http:`, `https:` | A document on a web server | No: documents open read-only, and Save fails with EDOC-402 |
| `mem:` | In memory, for tests and documents nobody stores | Yes |

The format is XMI whatever the file's extension, as on the desktop.

### Actions

| Action | Behavior |
| --- | --- |
| New | Stores the root as a new document. If something is stored at the URI, asks (EDOC-103) before replacing it. |
| Open | Reads the document. Fails with EDOC-101 if nothing is stored at the URI, EDOC-301 if it can't be read as XMI, EDOC-302 if it has no root, and EDOC-201 if its root's metamodel isn't registered. A Tessera descriptor opens the partitioned document read-only (Partitioned documents, below). |
| Save | Writes the document if it has unsaved changes. Fails with EDOC-402 if it is read-only, EDOC-403 if what is stored changed since it was read or last saved (WEB-06), and EDOC-401 if the write fails. |
| Save As... | Writes the document to a new URI on the same engine and makes that the document's URI. Asks before replacing what is stored there (EDOC-103). The original stays as it was last saved. |
| Save On... | Writes a copy to a URI served by another engine, or by this one, and opens the copy as its own document. The original stays open, unchanged. |
| Close | As on the desktop (02-engines.md, Closing with unsaved changes): with unsaved changes the app must say Save or Discard, and Close fails without changing anything if saving fails. |

**Changed in storage (WEB-06).** Browser storage keeps no modification times the engine can rely on, so the engine keeps a digest of the bytes it last read or wrote and compares the stored bytes with it before each Save.

### Attachments (FS-04)

The engine keeps attachment content as the desktop does (02-engines.md, Attachments, XMI storage): one file per digest in the folder beside the document, `<document>.attachments/`, in the same store as the document, so documents and their content move between the desktop and the browser as they are.

- **Open** reads nothing from the folder; `read` reads content when the app asks for it. A value read in the `data:` form carries its content, which `read` returns and the next Save stores.
- **Save** first writes the content the document uses that the folder doesn't have yet, then the model, and fails with EDOC-404 without writing the model when content can't be written or the document was never given it, so a saved model never refers to content that isn't stored. It deletes nothing. Browser storage can't rename files, so content is written under its digest directly; a file left short by a failed write reads as missing (EDOC-305), and the next Save that needs it writes it again only once the folder no longer has it.
- **Save As...** stores the content still in use in the new folder and leaves the original's folder as it was; the document keeps reading from it, so an Undo after Save As... that brings back a value can still save it.
- **Save On...** gives the target the content of every value, on this engine by storing it in the target's folder, and on another engine as New's `contentSource`. New without a `contentSource`, such as Save On... from a browser Vellum document, which keeps no content yet, keeps values whose content it isn't given as they are; content it holds, or gets from a `contentSource`, it stores.
- **A file picked on its own** has no folder to keep content in: its document keeps the values it was opened with, and Save fails with EDOC-404 when it would have to store content created in it. A document in a picked folder keeps its content beside it.
- **http(s)** documents read their content from the folder beside them on the server, and `create` fails with EDOC-402, as on any read-only document.
- **Removing unused content** is the desktop's (02-engines.md, Attachments, Removing unused content) where the document's store can list a folder (Sapwood's optional `URIHandler.list`, Sapwood ADR 0064): on an open, writable document with nothing unsaved, `removeUnused()` deletes the files in `<document>.attachments/` whose digest no value of the saved document uses, together with leftover files that aren't content, drops their content from what waits for the next Save, empties the command stack, and resolves to how many files it removed and their size. A file it can't delete stays, and it rejects with EDOC-406. Digests are found in the stored document text, so it loads nothing. Stores that list, from Sapwood 0.4.0: `mem:` (unless the app gives a memory handler that doesn't), `opfs:` and picked folders. `http:` documents and files picked on their own never list, and partitioned documents are read-only. Where it isn't offered, `canRemoveUnused()` is false and `removeUnused()` rejects.

### Partitioned documents (FS-03)

Open of a document the desktop partitioned with Tessera (02-engines.md, Partitioning (FS-03)) recognizes its descriptor by its contents, as the desktop does, and opens the document read-only.

- **Reading.** The engine reads the descriptor's content type, partition folder and root partition, then the root partition from `<partition folder>/partitions/<file name>.xmi` beside the descriptor, with the root partition's ID written as Tessera names partition files (an upper-case letter as `~` and the letter in lower case, `~` as `~~`), and, without an eviction budget, every partition the root reaches through its references, before Open returns. The document is then loaded whole, as unpartitioned documents are; Tessera's other sidecar files aren't read. References across partitions resolve to the same objects as the containment they point at, and the document's root is the root partition's root.
- **Save journal.** A save Tessera committed but didn't finish applying (from Tessera 2.5, `<partition folder>/journal/`) is read as Tessera reads it: the committed journals are applied in save order over what is stored, so a partition the save wrote is read from its staged file, and one it deleted counts as not stored. A journal without its closing `END` line was never committed and is ignored. The engine reads the journal through Sapwood's `TesseraStore`, and finds it by listing the journal folder (Sapwood's optional `URIHandler.list`, Sapwood ADR 0064). A store that can't list is read as stored, as Tessera reads one it can't list: `http:` and files picked on their own. The engine only reads: it doesn't apply the journal to storage or delete it, which the desktop's next Open or Save does.
- **Errors.** EDOC-201 if the content type isn't registered; EDOC-202 if it is older than the registered package's required version, unless the app opens with `readOnly`; EDOC-304, naming the partition, if the root partition or a partition it reaches isn't stored; EDOC-301 if the descriptor doesn't name its content type, partition folder and root partition, or a partition can't be read as XMI.
- **Attachments.** Content is read from the folder beside the descriptor, `<descriptor>.attachments/`, as for any document.
- **Eviction.** An app that needs a memory limit opens with the option `evictionBudget`, a whole number: the number of partitions kept in memory, the root partition included, as the desktop's `OPTION_EVICTION_BUDGET` counts them (02-engines.md, Partitioning (FS-03), Eviction). Without it, or with `0`, the document is loaded whole and has no `partitions`. Anything else is refused with a `RangeError` before anything is read.
  - *Only the root partition at Open.* Sapwood loads partitions asynchronously, so with a budget Open reads the root partition and every other partition stays a proxy until it is reached. Plain `eGet` works on what is loaded and returns proxies elsewhere.
  - *Reaching the rest.* The document's `partitions` (`EDocumentPartitions`) has `get(object, feature)` and `getAt(object, feature, index)`, which load each partition the value reaches (Sapwood's `TesseraStore`) and return the loaded value, and `loaded`, the URIs of the partitions in memory. A partition that isn't stored fails with EDOC-304, naming it, and the document stays open.
  - *What is unloaded.* After each `get` or `getAt` the least recently used partitions are unloaded until no more than the budget are loaded. The root partition, a partition with edits in memory, and the partitions of what the call just returned are never unloaded, so an edit isn't lost and a returned object is live; the budget can then be exceeded until they are no longer needed. An unloaded partition's objects become proxies again, and reaching them loads the partition again as new objects.
  - *Differences from the desktop.* Documents are read-only, so the desktop's dirty policy, command and undo handling (Tessera's `TesseraEditingDomain` and `HoldingCommandStack`) aren't needed: edits stay loaded until Close.
- **Read-only.** Edits stay in memory: Save fails with EDOC-402, and Close with Discard drops them. Writing partitions needs Tessera's layout and bookkeeping in the browser, so Save As... and Save On... aren't offered for partitioned documents yet: they reject without writing anything, and the document keeps its URI.

### Not in the browser yet

- **Writing partitioned documents (FS-03).** Saving a partitioned document, Save As... or Save On... from one, and New or Save As... writing a partitioned document.
- **Upgrading (SPI-05).** A document at an older version than the registered package's required version fails to open with EDOC-202. With the `readOnly` option it opens read-only at its own version instead. Whether a browser app can upgrade is left with ADR 0022 §9.5 in Vellum.

## Vellum engine (WEB-07)

The browser's Vellum engine, `VellumDocumentEngine`, short ID `vellum`, keeps documents in a Vellum workspace in the browser through `@emf-vellum/sapwood`, Vellum's Sapwood binding (Vellum ADR 0022): the app edits a Sapwood model, the binding records each change as the operation the desktop would record, and the workspace keeps, merges and sends them.

**Package.** The engine is the `web-vellum/` package, `@humanfactor/bindery-web-vellum`, beside `web/`, so an app that only needs XMI documents needs nothing from Vellum. It isn't published. It takes Vellum's JavaScript packages from npm, at the version `web-vellum/package.json` pins: `@emf-vellum/sapwood`, the binding, and for its tests `@emf-vellum/client`, `@emf-vellum/testkit` and `@emf-vellum/engine`, Vellum's engine transpiled to JavaScript. The binding asks only for a compatible Sapwood, so it uses the app's copy. Taking a fix from Vellum is a change to that version. CI runs the engine's tests on Linux.

**Workspaces.** The app gives the engine two functions. `workspace(server, project)` returns a new, unopened workspace for a project, which the app builds with `@emf-vellum/client`: its durable store (IndexedDB in a browser), its connection to the server, and its engine worker. The engine checks it out, or shares it. `metamodel(server, project)` returns the namespace URI the server records for the project, as `@emf-vellum/client` reads it (`projects.details(project).metamodel`); Open reads the project against the package registered under it in Sapwood's global registry, and fails with EDOC-201 when there is none, or when the server records no metamodel. New, Save As... and Share record the namespace URI of the root's package as the project's metamodel, as the desktop does, so a project shared from one browser opens in another.

**URIs.** As on the desktop: `vellum://<server>/<project>/<model>`, where the model segment is the project ID for now. Any other model segment fails with EDOC-101, and a URI without the three segments with EDOC-102.

| Action | Behavior |
| --- | --- |
| New | Shares a new project seeded with the root (`share`). Fails with EDOC-103 if the server already has the project. With sharing on New off, makes a project only the local workspace has instead (Checkout and Share, below). |
| Open | Checks the project out, or resumes the workspace's copy with its saved changes pending (`checkout`). Fails with EDOC-101 if the server has no such project, and EDOC-601 if the server can't be reached. With checking out on Open off, a model with no local copy fails with EDOC-108. A project only the local workspace has opens without the server. |
| Checkout | `checkout(uri)` on the engine checks the model out from the server and opens it. A local copy already there is replaced, with its saved changes, after asking (EDOC-103). |
| Share | `share()` on a document only the local workspace has saves it, uploads its waiting attachment content, then publishes it, with the File nodes that name that content, as its project's first version. If the server already has the project, asks (EDOC-103), then commits the document as that project's next version: one batch deletes what the latest version holds and creates the document's elements. If sharing fails, the local copy keeps the document as saved. A shared document has nothing to share. |
| Save | Hands the edits made since the last Save to the workspace (`record`), which keeps them pending in its durable store; commits nothing, so it works without the server. |
| Save As... | Shares the model as it is now, unsaved changes included, as a new project on the same server; the document then is that project, with a new root, resource and editing domain, and no undo history. The original project's workspace keeps its last save. Fails with EDOC-102 for another server's URI (that is Save On...) and EDOC-103 for a project the server already has. |
| Save On... | As for XMI: a copy made by the target engine's New, opened as its own document. A Vellum document saved on to an XMI URI writes the same XMI as the document it was shared from (WEB-03). A shared document's version history stays behind, so Save On... first asks through `confirm` (EDOC-801, as the Java engine does; `features` names what would stay behind), and without a yes copies nothing. |
| Close | As on the desktop: Close with Discard hands nothing to the workspace, so the next Open resumes the last save with its changes pending. |
| Commit | Saves, then sends what is pending as a new version. A stale base fails with EDOC-703: Update or Sync first. Does nothing when there's nothing to send. Commit, Update and Sync of a document that isn't shared fail with EDOC-706. |
| Update | Saves, then brings in the server's newer versions. Changes to different elements merge; a conflict leaves the model as it was and fails with EDOC-702, and `conflictCount` says how many elements conflict. |
| Sync | Update, then Commit. |

After Commit, Update, Sync or Resolve, the model may have changed under earlier commands, so the undo history is emptied.

**Checkout and Share.** As on the desktop (02-engines.md, Vellum engine, Checkout and Share), Open checks a model out when there is no local copy and New shares the new project unless the app turns either off: the engine options `checkoutOnOpen` and `shareOnNew`, both `true` unless set, and the same names in the options of one Open or New (`VellumOptions`). With sharing on New off, New makes a project only the local workspace has, asking first (EDOC-103) if a local copy is already there, and keeps the model's attachment content waiting on the device with File nodes naming it, as Save does; Save, Close and Open work on it without the server, `isShared` is false, and Commit, Update and Sync fail with EDOC-706 until `share()` publishes it. Open finds such a project's metamodel without the server: the engine keeps it in `localMetamodels`, which the app gives to keep it across page loads (in IndexedDB, say); without it the engine keeps it in memory, so after a reload Open asks the server, which has none, and fails with EDOC-201.

**Conflict resolution (SH-09).** Update and Sync use Vellum's `AbortOnHardConflict` policy by default, so a conflict is the user's to decide; an app can choose another policy. `resolve("KEEP_MINE")` or `resolve("KEEP_THEIRS")` merges the server's newer versions in, keeping mine or theirs for every conflict at once. As on the desktop, an app can also let the user choose element by element: `conflicts()` lists each element whose pending edits conflict (`VellumConflict`), whether another user deleted it, and the elements decided together with it (`linked`), and `resolve(choices)`, with a map from elements to `KEEP_MINE` or `KEEP_THEIRS`, keeps theirs for each element chosen so and mine, on top of theirs, for the rest, through Vellum's `resolveKeepingTheirs`. An element another user deleted stays deleted either way, and choosing `KEEP_MINE` for it fails before anything changes; choosing `KEEP_THEIRS` for one of a linked group keeps theirs for all of it.

**Change notification.** If the app gives the engine a third function, `watch(server, project, onVersion)`, which it builds on `@emf-vellum/client`'s `VersionEventStream`, each open document watches its project's version events until it closes. When the server announces a version of the document's branch (Vellum's default branch, `trunk`, unless the app sets `branch`) that the document's workspace isn't based on, such as another user's commit, `isOutOfDate` is true and the document's listeners hear `serverChanged` (SPI-11) as it becomes so, and again when it stops. The document doesn't change: Update or Sync brings the version in and clears it, and the document's own Commit doesn't set it. Watching is best effort. Unlike the desktop, the document doesn't ask the server for the project's head when watching starts, so a version committed while it was closed shows only at the next announcement or Update.

**Element state (SH-08).** As on the desktop (02-engines.md, Vellum engine, Element state): an element an operation the server hasn't received created is `NEW`, one such an operation changed is `CHANGED`, and the rest are `CLEAN`; an element the last Update or Sync conflicted over is `CONFLICT` until it is resolved, and none is `NOT_LOADED`. The browser engine hands edits to the workspace only at Save, so it reads the workspace's pending operations together with the edits made since the last Save, which `@emf-vellum/sapwood`'s `VellumRecorder.peek()` shows, and an unsaved edit shows as it would on the desktop. Listeners hear `statesChanged` when states change other than by an edit: after Save, Commit, Update, Sync and Resolve.

**Attachments (SH-05).** As on the desktop (02-engines.md, Vellum engine, Attachments): content is a Vellum blob named by its SHA-256 digest, and each digest the model uses is named by a `File` node beside the model, in no folder, which keeps the blob through the server's blob collection. File nodes stay out of the Sapwood model: `@emf-vellum/sapwood` leaves elements whose ID starts with `file:` alone. The engine has attachment content when the app gives it a fourth function, `blobs(server)`, the server's blob store as `@emf-vellum/client`'s `transportBlobs` makes it; without it, attachment values travel as `EDocumentAttachment` values without their content, and `attachments` is undefined.

- **Where content waits.** With `content(server, project)`, the app gives two durable stores for a project, as `@emf-vellum/client`'s `IndexedDbBlobCache` keeps content: `pending` for content the server hasn't received, `cache` for content it has. Without it, the engine keeps content in memory, and content saved but not committed is lost when the page goes.
- **`create`** keeps the content in `pending`, and fails with EDOC-402 on a read-only document.
- **Save** names each digest the model uses that no File node names yet with a new one, after making sure its content is in `pending`: content created here, the value's own `data:` content, or the New source's. It needs no server. Content the document doesn't have fails with EDOC-404, and the save hands nothing to the workspace.
- **Commit and Sync** upload the content in `pending` that a File node names, then commit, then move it to `cache`. Content the server refuses as larger than it accepts fails with EDOC-404, and nothing is committed.
- **`read`** takes the content from `pending`, `cache`, the value's `data:` content or the New source, and otherwise fetches it from the server into `cache`. Content none of them has fails with EDOC-305.
- **New and Save As...** upload the content the model uses and share the File nodes with the project's first version. Content that is nowhere fails with EDOC-404, except that New without a `contentSource` keeps such values without a node, as the XMI engine does. **Save On...** gives the target engine the document's attachments as the New source.
- **Removing unused content** is the desktop's (02-engines.md, Attachments, Removing unused content): on an open, writable document with nothing unsaved, `removeUnused()` deletes the File nodes that name digests no value of the model uses, as a change the next Commit sends, drops their content from `pending` and `cache`, empties the command stack, and resolves to how many digests it removed and their total size. Content that was saved but never sent and is no longer used is never uploaded. A closed, read-only or unsaved document rejects with an `Error` and nothing is removed. As on the desktop, the server keeps a blob while any version in the project's history names it. `canRemoveUnused()` is true wherever the document has attachments.

**Errors.** `@emf-vellum/client` reports failures by kind, and the engine maps them: not found to EDOC-101, sign-in needed to EDOC-501, access denied to EDOC-502, a stale base to EDOC-703, a network failure or an unavailable server to EDOC-601, and anything else to EDOC-401 with Vellum's reason.

**Not in the browser yet.** Upgrading (SPI-05), and model segments other than the project.
