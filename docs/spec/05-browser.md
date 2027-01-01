# Bindery in the browser

Bindery for browser apps offers the EDocument API in TypeScript, over Sapwood, EMF for TypeScript (00-overview.md, Sapwood). It has an XMI engine, a Vellum engine and an EMFStore engine (below).

| ID | Requirement |
| --- | --- |
| WEB-01 | Offers the actions of the base SPI (01-base-spi.md) under the same names, with the same EDOC codes and messages, as asynchronous calls: each returns a promise and never blocks. |
| WEB-02 | Finds a document's engine by its URI's scheme, as SPI-03 does, and fails with EDOC-104 when no engine serves it. |
| WEB-03 | Reads and writes XMI that the desktop's XMI engine reads and writes, byte for byte (00-overview.md, Sapwood, Documents). |
| WEB-04 | Stores XMI documents in the browser's private file system, in files the user picks, and in memory, and reads them over http(s). |
| WEB-05 | Edits through Sapwood's editing domain and command stack, so every change can be undone and the document knows when it has unsaved changes. |
| WEB-06 | Never overwrites a document that changed in storage after it was read or last saved. |
| WEB-07 | Keeps Vellum documents in a Vellum workspace in the browser, through Vellum's Sapwood binding, with the desktop's Vellum actions and URIs (02-engines.md, Vellum engine). |
| WEB-08 | Opens and edits the documents of EMFStore projects that desktop users work on, at the desktop's URIs, with Commit, Update, Sync and conflict resolution (02-engines.md, EMFStore engine). |
| WEB-09 | Keeps a local copy of each EMFStore project on the device, if the app wants it, so that its documents open, and can be edited and saved, without the server and after the page was closed (OFF-06). |

## Package

The browser API is the `web/` package, `@humanfactor/bindery-web`, which also holds the error catalog and the icons (00-overview.md, Sapwood). It is published to npm (00-overview.md, npm). It depends on Sapwood's published packages `@emf-sapwood/core`, `@emf-sapwood/xmi`, `@emf-sapwood/edit` and `@emf-sapwood/storage`, each at exactly the version its `package.json` names, and on nothing else. It runs in browsers and in Node.js 22.18 or later, where its tests run.

## The API (WEB-01, WEB-02)

The names follow the Java API: `EDocumentEngines`, `EDocumentEngine`, `EDocument`, `EDocumentException` and `UnsavedChanges`.

- **Engines.** An app creates an `EDocumentEngines` and registers each engine for the schemes it serves. `create(uri, root, options)` and `open(uri, options)` find the engine by the URI's scheme (EDOC-104).
- **Documents.** An `EDocument` has the URI, display name, engine, root resource, root, editing domain and command stack of the Java one, and `isOpen`, `isSaveNeeded` and `isReadOnly`. `save()`, `saveAs(uri)`, `saveOn(uri)` and `close(unsavedChanges)` return promises. Save On... to another engine's URI goes through `EDocumentEngines.saveOn(document, uri, options)`, which finds that engine by the URI's scheme (EDOC-104). Listeners hear `saved`, `dirtyChanged` and `closed`, and a shared document's `serverChanged` (Vellum engine, Change notification) and `statesChanged` (Vellum engine, Element state). `objectState(object)` gives an element's sharing state (SH-08) as Java's `EDocumentObjectState` names it (`NEW`, `CLEAN`, `CHANGED`, `CONFLICT`, `NOT_LOADED`), or null for an engine that doesn't share, such as XMI, and for an object outside the document. A document's `attachments` is its `EDocumentAttachments`, where the engine keeps content in the browser (XMI engine, Attachments).
- **Attachments (FS-04).** Attachment values are `EDocumentAttachment` objects: digest, size, media type and optional file name, read from and written as the desktop's two text forms (02-engines.md, Attachments, Text form), for every registered version of Bindery's types package. `EDocumentAttachments` has the desktop's `create(content, mediaType, name)`, which takes a `Blob`, `Uint8Array` or `ArrayBuffer`, `read(value)`, which resolves to a `Blob` of the value's media type, `contains(value)`, `canRemoveUnused()`, and `removeUnused()`, which resolves to how many contents it removed and their total size in bytes (`EDocumentAttachmentsRemoved`, the desktop's `EDocumentAttachments.Removed`) and rejects with an `Error` where the desktop throws `IllegalStateException` or `UnsupportedOperationException`. The `contentSource` option of New is the desktop's `OPTION_CONTENT_SOURCE`.
- **Errors.** A failed action rejects with an `EDocumentException` carrying its EDOC code, its values and the message `@humanfactor/bindery-web` fills from the catalog, the same text the desktop shows (03-errors.md, Localizable messages). A programming error, such as an action on a closed document, throws an ordinary `Error`.
- **Asking the user.** Where the desktop asks through the warning handler ([03-errors.md](03-errors.md#rules-for-every-error), Answering warnings), the browser takes an asynchronous `confirm(diagnostic)` option that resolves to whether to go ahead. Without one, the action doesn't go ahead and fails with the warning's code.
- **Already open.** One `EDocumentEngines` holds at most one open document per URI, as on the desktop (01-base-spi.md, Already open): Open of a URI it has open returns that document as it is, and New and Save On... to it fail with EDOC-105.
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

### Business keys

The package has the key policy and the check for duplicates of [06-keys.md](06-keys.md), with the names of the desktop's `com.humanfactor.emf.bindery.keys`, for an app's validation, its forms, and the engines.

- **The policy.** `new EDocumentKeyPolicies({ project, code })` takes the same four sources in the same order. `getPolicy(reference)` gives an `EDocumentKeyPolicy` or null, and `getProblems(packages)` the mistakes, in the desktop's words. The values of a setting are the texts the annotation uses, such as `"ignoreCase"`. `parseKeySettings(details)` reads settings written as text.
- **The check.** `new EDocumentKeyCheck(policies)` has `check(roots)`, `checkLists(owner)` and the static `checkElements(policy, owner, elements)`. Each `EDocumentDuplicateKey` has the desktop's `getNew` and `keep`. The check never loads a resource.
- **Values.** Text is compared as Java compares it, including which characters count as spaces. A decimal with another scale is another value (`1.5` and `1.50`), and so is a single character in another case, because an `EChar` isn't text.
- **Engines.** The Vellum engine finds duplicates and lets the user decide them (Vellum engine, Business keys, below). The XMI engine doesn't check keys, as on the desktop.

[keys.json](keys.json) has the examples that both implementations are tested on.

### Not in the browser yet

- **Writing partitioned documents (FS-03).** Saving a partitioned document, Save As... or Save On... from one, and New or Save As... writing a partitioned document.
- **Upgrading (SPI-05).** A document at an older version than the registered package's required version fails to open with EDOC-202. With the `readOnly` option it opens read-only at its own version instead. Whether a browser app can upgrade is left with ADR 0022 §9.5 in Vellum.

## Vellum engine (WEB-07)

The browser's Vellum engine, `VellumDocumentEngine`, short ID `vellum`, keeps documents in a Vellum workspace in the browser through `@emf-vellum/sapwood`, Vellum's Sapwood binding (Vellum ADR 0022): the app edits a Sapwood model, the binding records each change as the operation the desktop would record, and the workspace keeps, merges and sends them.

**Package.** The engine is the `web-vellum/` package, `@humanfactor/bindery-web-vellum`, beside `web/`, so an app that only needs XMI documents needs nothing from Vellum. It is published to npm with `web/`, at the same version (00-overview.md, npm). It takes Vellum's JavaScript packages from npm, at the version `web-vellum/package.json` pins: `@emf-vellum/sapwood`, the binding, and for its tests `@emf-vellum/client`, `@emf-vellum/testkit` and `@emf-vellum/engine`, Vellum's engine transpiled to JavaScript. The binding asks only for a compatible Sapwood, so it uses the app's copy. Taking a fix from Vellum is a change to that version. CI runs the engine's tests on Linux.

**Workspaces.** The app gives the engine two functions. `workspace(server, project, branch)` returns a new, unopened workspace for a project, which the app builds with `@emf-vellum/client`: its durable store (IndexedDB in a browser), its connection to the server, and its engine worker. The engine checks it out, or shares it. The branch matters only to an app that gives `branchCopies` (Branches, below). If the app adds a `close()` to the workspace, the engine calls it once no document uses the workspace: after Close, Save As... or a switch to another branch, and when an action that asked for it fails. A worker holds its project's branch until it ends, so an app with branches ends the worker there. `metamodel(server, project)` returns the namespace URI the server records for the project, as `@emf-vellum/client` reads it (`projects.details(project).metamodel`); Open reads the project against the package registered under it in Sapwood's global registry, and fails with EDOC-201 when there is none, or when the server records no metamodel. New, Save As... and Share record the namespace URI of the root's package as the project's metamodel, as the desktop does, so a project shared from one browser opens in another.

**URIs.** As on the desktop: `vellum://<server>/<project>/<model>`, where the model segment is the project ID for now. Any other model segment fails with EDOC-101, and a URI without the three segments with EDOC-102.

| Action | Behavior |
| --- | --- |
| New | Shares a new project seeded with the root (`share`). Fails with EDOC-103 if the server already has the project. With sharing on New off, makes a project only the local workspace has instead (Checkout and Share, below). |
| Open | Checks the project out, or resumes the workspace's copy with its saved changes pending (`checkout`). Fails with EDOC-101 if the server has no such project. A copy whose metamodel the engine recorded also opens when the server can't be reached; otherwise that is EDOC-601. A copy from before a model upgrade is described under Model upgrades, below. With checking out on Open off, a model with no local copy fails with EDOC-108. A project only the local workspace has opens without the server. |
| Checkout | `checkout(uri)` on the engine checks the model out from the server and opens it. A local copy already there is replaced, with its saved changes, after asking (EDOC-103). |
| Share | `share()` on a document only the local workspace has saves it, uploads its waiting attachment content, then publishes it, with the File nodes that name that content, as its project's first version. If the server already has the project, asks (EDOC-103), then commits the document as that project's next version: one batch deletes what the latest version holds and creates the document's elements. If sharing fails, the local copy keeps the document as saved. A shared document has nothing to share. |
| Save | Hands the edits made since the last Save to the workspace (`record`), which keeps them pending in its durable store; commits nothing, so it works without the server. |
| Save As... | Shares the model as it is now, unsaved changes included, as a new project on the same server; the document then is that project, with a new root, resource and editing domain, and no undo history. The original project's workspace keeps its last save. Fails with EDOC-102 for another server's URI (that is Save On...) and EDOC-103 for a project the server already has. |
| Save On... | As for XMI: a copy made by the target engine's New, opened as its own document. A Vellum document saved on to an XMI URI writes the same XMI as the document it was shared from (WEB-03). A shared document's version history stays behind, so Save On... first asks through `confirm` (EDOC-801, as the Java engine does; `features` names what would stay behind), and without a yes copies nothing. |
| Close | As on the desktop: Close with Discard hands nothing to the workspace, so the next Open resumes the last save with its changes pending. |
| Commit | Saves, then sends what is pending as a new version. A stale base fails with EDOC-703: Update or Sync first. A duplicate key to decide fails with EDOC-708 before anything is saved or sent (Business keys, below). Does nothing when there's nothing to send. Commit, Update and Sync of a document that isn't shared fail with EDOC-706. |
| Update | Saves, then brings in the server's newer versions. Changes to different elements merge; a conflict leaves the model as it was and fails with EDOC-702, and `conflictCount` says how many elements conflict. When the merge leaves duplicate keys to decide, it fails with EDOC-702 too, with the newer versions in the model. |
| Sync | Update, then Commit. A duplicate key to decide fails with EDOC-708 before anything is merged, and with EDOC-702 between the merge and the commit when the merge leaves it. |

After Commit, Update, Sync or Resolve, the model may have changed under earlier commands, so the undo history is emptied.

**Checkout and Share.** As on the desktop (02-engines.md, Vellum engine, Checkout and Share), Open checks a model out when there is no local copy and New shares the new project unless the app turns either off: the engine options `checkoutOnOpen` and `shareOnNew`, both `true` unless set, and the same names in the options of one Open or New (`VellumOptions`). With sharing on New off, New makes a project only the local workspace has, asking first (EDOC-103) if a local copy is already there, and keeps the model's attachment content waiting on the device with File nodes naming it, as Save does; Save, Close and Open work on it without the server, `isShared` is false, and Commit, Update and Sync fail with EDOC-706 until `share()` publishes it. Open finds such a project's metamodel without the server: the engine keeps it in `localMetamodels`, which the app gives to keep it across page loads (in IndexedDB, say); without it the engine keeps it in memory, so after a reload Open asks the server, which has none, and fails with EDOC-201.

**Conflict resolution (SH-09).** Update and Sync use Vellum's `AbortOnHardConflict` policy by default, so a conflict is the user's to decide; an app can choose another policy. `resolve("KEEP_MINE")` or `resolve("KEEP_THEIRS")` merges the server's newer versions in, keeping mine or theirs for every conflict at once. As on the desktop, an app can also let the user choose element by element: `conflicts()` lists each element whose pending edits conflict (`VellumConflict`), whether another user deleted it, the elements decided together with it (`linked`), and the features both sides changed (`features`), each with the value the model has (`mine`) and the one the server's versions give it (`theirs`), as the desktop's `EDocumentConflict.FeatureConflict` gives them. The workspace gives the conflicting operations rather than the server's model, so `theirs` is worked out from them: a single value is the last incoming operation's, and a list is the model's with the local copy's pending operations undone and the incoming ones done. A many-valued feature's values are arrays, an object the local copy doesn't have is `undefined`, maps and feature maps aren't listed, and an element another user deleted lists none. `resolve(choices)`, with a map from elements to `KEEP_MINE` or `KEEP_THEIRS`, keeps theirs for each element chosen so and mine, on top of theirs, for the rest, through Vellum's `resolveKeepingTheirs`. `resolve` saves first, so an edit made while the user decided is kept. An element another user deleted stays deleted either way, and choosing `KEEP_MINE` for it fails before anything changes; choosing `KEEP_THEIRS` for one of a linked group keeps theirs for all of it.

**Business keys (SH-10).** As on the desktop (02-engines.md, Vellum engine, Business keys), the engine checks keys after Vellum has merged, with the key policies of the document's metamodel. `keySettings`, in the engine's options or those of one Open or New, is the code that makes a policy stricter (`OPTION_KEY_SETTINGS` on the desktop). A mistake in a policy is a warning of the document's resource.

- **When it looks.** After an Update or `resolve` merges, and before a Commit or Sync does anything. `keyConflicts()` lists what it found (`VellumKeyConflict`, with the desktop's fields), and from then on as the model is now, so giving an element another key settles it. `resolve` doesn't fail when it leaves duplicates, as on the desktop: they are in `keyConflicts()`, and the next Commit refuses them. `conflictCount` counts only the conflicts of SH-09.
- **Mine and theirs.** Mine are the elements whose key, or place in the owner's list, differs from the version the local copy is based on. The browser has the pending operations and not that version, so it follows the operations on each of the elements back, those not saved yet included. An unset key counts as its default value. A duplicate that was committed already never stops a Commit.
- **Deciding.** `resolveKeys(choices)`, with a map from conflicts to `KEEP_ALL`, `KEEP_MINE`, `KEEP_THEIRS` or `COMBINE`, does what the desktop's does: keeping mine or theirs, or combining them, is one command that Undo takes back, and a set kept with `KEEP_ALL` is asked about again only when another element gets the key, or after it is committed. Keeping mine or theirs fails before anything changes when all the elements are mine, or when the one to keep is inside one that would be deleted.
- **Combining.** `COMBINE` follows [06-keys.md](06-keys.md), Combining. `keyDifferences(conflict)` lists what the elements differ in (`EDocumentKeyDifference`), and is empty for elements that can't be combined. `resolveKeys(choices, values)` takes, for each conflict to combine, a map from its differences to the element whose value to take. It throws a `RangeError`, and changes nothing, while a difference that isn't read-only is undecided, or when the list only refers to its elements. A difference asked for before another edit still counts, as long as the element chosen is one of those that differ now.
- **State.** The elements of a duplicate to decide are `CONFLICT`, and listeners hear `statesChanged` when some are found or decided.
- **Vellum's own question.** Vellum's merge asks about two elements of one list with the same `eKeys` whatever the policy says, as a conflict of SH-09 on mine, when the workspace's endpoint tells it the lists' keys (`conformanceSchema`). The engine doesn't make the workspace, so the app turns that off, by giving the workspace the schema that `withoutKeys(schema)` makes, which is the same without the keys. An app that doesn't is asked by Vellum first, also about duplicates its policies allow.

**Change notification.** If the app gives the engine a third function, `watch(server, project, onVersion)`, which it builds on `@emf-vellum/client`'s `VersionEventStream`, each open document watches its project's version events until it closes. When the server announces a version of the document's branch (Vellum's default branch, `trunk`, unless the app sets `branch` or the document is on another, below) that the document's workspace isn't based on, such as another user's commit, `isOutOfDate` is true and the document's listeners hear `serverChanged` (SPI-11) as it becomes so, and again when it stops. The document doesn't change: Update or Sync brings the version in and clears it, and the document's own Commit doesn't set it. Watching is best effort. Unlike the desktop, the document doesn't ask the server for the project's head when watching starts, so a version committed while it was closed shows only at the next announcement or Update.

**Element state (SH-08).** As on the desktop (02-engines.md, Vellum engine, Element state): an element an operation the server hasn't received created is `NEW`, one such an operation changed is `CHANGED`, and the rest are `CLEAN`; an element the last Update or Sync conflicted over is `CONFLICT` until it is resolved, as is one of a duplicate key to decide, and none is `NOT_LOADED`. The browser engine hands edits to the workspace only at Save, so it reads the workspace's pending operations together with the edits made since the last Save, which `@emf-vellum/sapwood`'s `VellumRecorder.peek()` shows, and an unsaved edit shows as it would on the desktop. Listeners hear `statesChanged` when states change other than by an edit: after Save, Commit, Update, Sync and Resolve.

**Attachments (SH-05).** As on the desktop (02-engines.md, Vellum engine, Attachments): content is a Vellum blob named by its SHA-256 digest, and each digest the model uses is named by a `File` node beside the model, in no folder, which keeps the blob through the server's blob collection. File nodes stay out of the Sapwood model: `@emf-vellum/sapwood` leaves elements whose ID starts with `file:` alone. The engine has attachment content when the app gives it a fourth function, `blobs(server)`, the server's blob store as `@emf-vellum/client`'s `transportBlobs` makes it; without it, attachment values travel as `EDocumentAttachment` values without their content, and `attachments` is undefined.

- **Where content waits.** With `content(server, project)`, the app gives two durable stores for a project, as `@emf-vellum/client`'s `IndexedDbBlobCache` keeps content: `pending` for content the server hasn't received, `cache` for content it has. Without it, the engine keeps content in memory, and content saved but not committed is lost when the page goes.
- **`create`** keeps the content in `pending`, and fails with EDOC-402 on a read-only document.
- **Save** names each digest the model uses that no File node names yet with a new one, after making sure its content is in `pending`: content created here, the value's own `data:` content, or the New source's. It needs no server. Content the document doesn't have fails with EDOC-404, and the save hands nothing to the workspace.
- **Commit and Sync** upload the content in `pending` that a File node names, then commit, then move it to `cache`. Content the server refuses as larger than it accepts fails with EDOC-404, and nothing is committed.
- **`read`** takes the content from `pending`, `cache`, the value's `data:` content or the New source, and otherwise fetches it from the server into `cache`. Content none of them has fails with EDOC-305.
- **New and Save As...** upload the content the model uses and share the File nodes with the project's first version. Content that is nowhere fails with EDOC-404, except that New without a `contentSource` keeps such values without a node, as the XMI engine does. **Save On...** gives the target engine the document's attachments as the New source.
- **Removing unused content** is the desktop's (02-engines.md, Attachments, Removing unused content): on an open, writable document with nothing unsaved, `removeUnused()` deletes the File nodes that name digests no value of the model uses, as a change the next Commit sends, drops their content from `pending` and `cache`, empties the command stack, and resolves to how many digests it removed and their total size. Content that was saved but never sent and is no longer used is never uploaded. A closed, read-only or unsaved document rejects with an `Error` and nothing is removed. As on the desktop, the server keeps a blob while any version in the project's history names it. `canRemoveUnused()` is true wherever the document has attachments.

**Branches (ON-06).** As on the desktop (02-engines.md, Vellum engine, Branches), but only for an app that keeps a local copy of each branch. Such an app gives the engine `branchCopies`, builds each workspace on the `branch` that `workspace` is called with, and gives each branch `pending` attachment content of its own (`content(server, project, branch)`; one `cache` does for the project). A document's `branches` then is an `EDocumentBranches`, with the desktop's `getBranches`, `createBranch`, `switchTo` and `merge` as promises, and `branch`, the name of the one it is on. It is null for a closed document, for one only the local workspace has, for a past version, and while the document is read-only because its model was upgraded; it is undefined without `branchCopies`, or with a client older than Vellum 1.11.0.

- **Opening on a branch.** `branch` in the options of Open and Checkout names it, and the engine option `branch` names the one they use otherwise. A branch the project doesn't have fails with EDOC-106. New and Save As... make a project on `trunk`, and New with another branch fails with EDOC-106. Without `branchCopies`, asking for a branch other than the engine's is a mistake in the app, and throws an `Error`.
- **What the engine records.** `branchCopies` keeps, for each project, plain data by branch: the metamodel the branch's copy was made with, as `copyMetamodels` does for the engine's own branch, and what the last merge into it wrote. The app keeps it as long as its workspaces, in `localStorage`, say. Without the server, `getBranches()` lists the branches it names.
- **Switching.** `switchTo(branch)` saves, then shows the branch's copy, or checks it out. Listeners hear `saved` if there was something to save, and `saved` again when the document shows the branch, with a new root, resource and editing domain, as after Save As...; the browser has no `updated`. If the branch can't be shown, the document stays on its branch, saved: EDOC-106, EDOC-601, or EDOC-206 where the branch's copy has uncommitted changes from before a model upgrade, which only Open can show.
- **Merging.** `merge(branch)` uses the engine's `policy`, as Update does. On conflicts it merges nothing and fails with EDOC-702; `conflicts()` lists them, with this branch's value as mine and the other's as theirs, and `resolve` then merges. An Update, a Commit or a switch in between drops them. Duplicate keys are found and decided as after an Update: an element the merge brought is theirs, and any other is mine, committed or not, also after a Close and an Open. `hasPending()` is true until the merge is committed, even when it changed nothing. EDOC-709 and EDOC-301 (branches at different metamodels) are as on the desktop.
- **Which metamodel.** An upgrade changes one branch at a time, so the engine reads a branch other than `trunk` with the metamodel recorded for its latest version, where the app gives `history` and the server recorded one, and otherwise with the project's.

**History (ON-06).** As on the desktop (02-engines.md, Vellum engine, History), when the app gives the engine a fifth function, `history(server)`, which it builds from `@emf-vellum/client`: `history(project, branch)` is the server's `HistoryGateway.history`, and `getChanges(project, from, to)` and `checkoutVersion(project, version)` its repository endpoint's (`VellumHistorySource`). A shared document's `history` then is an `EDocumentHistory`, with the desktop's four calls as promises; it is null for a closed document and for one only the local workspace has, and undefined when the app gives no `history`.

- **Commits** (`EDocumentCommit`) are the versions of the document's branch from the one the local copy is based on back to the first, newest first, following each version's previous one; versions the copy hasn't received yet aren't listed, and a base the history doesn't hold fails with EDOC-705. The ID is the Vellum version ID, and `mergedFrom` has the ID of the version a merge merged; the user and comment are the version's author and message, `""` when it has none. The time is the one the server lists with the version, and the epoch when it lists none, as servers before Vellum 1.2.0 do. The browser's Commit and Sync take the comment as their `message`; Share and New record the engine's own, such as `Shared <name>`.
- **Commits of an element and changed elements** come from each version's operations, which the engine asks the server for (`getChanges` from the version before), once per version: an element a version's operations created or changed, adding or removing an element changing its container, and for the first version, every element it held except File nodes. `getChanged` gives the document's elements as they are now, leaving out those deleted since, and rejects with an `Error` for a commit that isn't in the history. An element no commit holds, such as one only an unsent change created, has no commits.
- **Open** makes a second document, read-only (`VellumPastDocument`), from the version as `checkoutVersion` gives it, in a resource of its own: it isn't a local copy and isn't watched, Save and Save As... fail with EDOC-402, Save On... copies it, its history stops at its version, and Open of the document's URI still gives the document as it is now (EDOC-105). The caller closes it.
- **Versions from before a model upgrade (SPI-05).** Open reads each version with the metamodel the server recorded for it (`VersionSummary.metamodel`, `@emf-vellum/client` 1.7.0 on), so one from before an upgrade shows its values as they were. The browser has no upgrader, so unlike the desktop it doesn't show such a version in the current metamodel. It never opens a version it can't read correctly:
  - *The app doesn't have that metamodel:* EDOC-201, naming it.
  - *The server recorded none:* the version is read with the document's metamodel, unless the project was upgraded between it and the version the document shows; then EDOC-301, saying so, as on the desktop. The engine recognizes an upgrade in the history as a version other than the first, not a merge, stored whole and with no operations. Vellum 1.3.0 and later record what is missing when they upgrade a project, so this arises only for an upgrade an older server ran.
- **Counterparts** match elements by their Vellum element IDs, between the document and the past versions its history opened; an element of another model has none.
- **Errors** map as the engine's others do, except that anything else is EDOC-301 with Vellum's reason. The document is unchanged.

**Model upgrades (SPI-05).** An operator upgrades a project's model on the server (02-engines.md, Vellum engine, Upgrading), and no update leads across that. The browser has no upgrader, so it never carries changes across, and it never reads a copy with a metamodel other than its own, which would show values as missing. The engine records the metamodel each shared project's local copy was made with in `copyMetamodels`, which the app gives to keep it across page loads, as `localMetamodels`; without it the engine keeps it in memory. When Open finds a local copy, it compares that with the metamodel the server records:

- **Same metamodel.** The copy opens as usual.
- **Upgraded, no uncommitted changes.** Open checks the project out again at the new version, without asking, because nothing is lost. If the app doesn't have that version, Open fails with EDOC-201 and keeps the copy.
- **Upgraded, uncommitted changes.** Open asks through `confirm` (EDOC-206, unless the document opens read-only), then opens the copy read-only with its own metamodel, and the document's `isUpgradeNeeded` is true. Without a yes it fails with EDOC-206 and changes nothing. The app has to register the older version too, or Open fails with EDOC-201, naming it. Save As... keeps the changes in a new project at the older version, which the document then is, and which can be edited; Save On... keeps them in another document, and Checkout discards them.
- **Nothing recorded.** Open asks the server whether an Update would cross an upgrade (`previewUpdate`), which changes nothing. If it would, a copy without uncommitted changes is checked out again. One with changes fails with EDOC-301 and is kept, because its version isn't known.

A document that is open while its project is upgraded can't be updated: Update and Sync fail with EDOC-301, whose detail says to open it again, and the document is read-only from then on. Changes saved or made before are kept.

**Errors.** `@emf-vellum/client` reports failures by kind, and the engine maps them: not found to EDOC-101, sign-in needed to EDOC-501, access denied to EDOC-502, a stale base to EDOC-703, a network failure or an unavailable server to EDOC-601, a project closed for maintenance to EDOC-604, and anything else to EDOC-401 with Vellum's reason.

**Not in the browser yet.** Upgrading a model or carrying uncommitted changes across an upgrade (SPI-05), and model segments other than the project.

## EMFStore engine (WEB-08)

The browser's EMFStore engine, `EmfStoreDocumentEngine`, short ID `emfstore`, works on the projects of an EMFStore server beside desktop users. It uses `emfstore-web-client`, the browser client of the EMFStore fork, which keeps a project as a Sapwood model and talks to the server's interface for web clients. The server merges, with the code that merges for the desktop, so both kinds of clients settle the same changes the same way.

**Package.** The engine is the `web-emfstore/` package, `@humanfactor/bindery-web-emfstore`, beside `web/`. It is published to npm with the others, at the same version (00-overview.md, npm).

**The client.** The app gives the engine one function, `client(server)`, which returns an `EmfStoreClient` with a user logged in. `server` is the host as the address names it, with its port if that isn't 8080. The interface for web clients has another port, which the server's administrator chooses, so only the app knows the client's URL. The app asks for the password: a session that has ended fails with EDOC-501, and works again once the app has called the client's `logIn`. With a storage, the client keeps local copies (Working offline, below).

**URIs.** The desktop's, `emfstore://<server>/<project>/<path>` ([09-model-folders.md](09-model-folders.md)), including the address of a project alone when it holds one document. `documents(uri)` lists the addresses of a project's documents. The desktop's `new/` and `local/` addresses fail with EDOC-102, since the browser can't create projects.

**One copy for each project.** Documents of a project share its copy, as on the desktop (DIR-04). Each has its own editing domain and undo history. Without a storage, the copy is in memory only. It stays while a document is open or a saved change waits for its Commit, so saved changes outlive Close and are there at the next Open, but not a reload of the page. With a storage it is on the device (Working offline, below). `hasPending` on a document, and `hasPending()` on the engine, say whether there are any, so that an app can warn before its page closes.

| Action | Behavior |
| --- | --- |
| New | Adds the document, and the folders its path names, to an existing project. The next Commit sends it. Asks before replacing a document (EDOC-103). A path that is a folder, or is below a document, fails with EDOC-102. |
| Open | Loads the newest version, or shows the copy in use. EDOC-101 if the project has no such document, and EDOC-201 if a package of the project isn't registered. |
| Save | Keeps the changes for the next Commit. The project's documents are saved together: if others have unsaved changes, it asks to save them too (EDOC-407). |
| Save As... | Copies the document, as it is now, to another path of the project or to another project on the same server. The document then shows the copy, without undo history, and the original keeps its last save. Another server fails with EDOC-102; Save On... goes there. |
| Save On... | A copy made by the target engine's New (EDOC-801). |
| Close | With Discard, goes back to the last Save. That discards the unsaved changes of the project's other documents too, after asking (EDOC-407). |
| Commit | Saves, then sends the project's changes as one version. Fails with EDOC-703 if the server has a newer version, and keeps the changes. Does nothing when there is nothing to send. |
| Update | Saves, then brings in newer versions, for every open document of the project. A conflict changes nothing and fails with EDOC-702. |
| Sync | Update, then Commit. If another user commits in between, it starts again, up to 5 times. |

- **After newer versions come in,** elements stay the same objects and the undo histories of the project's documents are empty. A document whose name or folder another user changed takes its new address. One that another user deleted closes, and its listeners hear `closed`.
- **Out-of-date notices.** While a document is open the client follows the project's versions. `isOutOfDate` becomes true when another user commits, and listeners hear `serverChanged`. The model doesn't change until Update or Sync.
- **Element states (SH-08).** `objectState` gives `NEW`, `CHANGED`, `CONFLICT` or `CLEAN` for the document's elements, against the version on the server that the copy is based on.
- **Conflicts (SH-09).** `conflicts()` lists each element that both sides changed, with both values of each feature, or `deleted` when another user deleted it. Elements decided together are `linked`. `resolve` takes `KEEP_MINE`, `KEEP_THEIRS`, or a choice for each element, and then updates. For a deleted element only theirs can be kept. If a newer version conflicts in other places, `resolve` fails with EDOC-702 again for those, and the earlier choices stay.
- **Errors.** The desktop's codes: EDOC-601 without a connection, EDOC-501, EDOC-502, EDOC-705 when the project's history changed, for example after a restore, EDOC-707 if the Commit's turn doesn't come in time because others commit or sync, and EDOC-604 while the server is in maintenance.

**Not yet.** Attachments: New asks before it stores a model with attachment values, which arrive without their content, and Save On... to another engine asks before it copies one, which leaves the content behind (EDOC-801). Creating projects, business keys, version history, branches, and all-or-nothing commands in a conflict, which the desktop has (02-engines.md, EMFStore engine).

**Connections.** While a document is open, its project keeps a request to the server open for out-of-date notices. A browser opens six connections to a server at most over HTTP/1.1, for all its tabs together, so with six projects in use every further request would wait without an error. The server therefore has to offer browsers HTTP/2, where the requests share one connection. EMFStore does so since 2.15.0, and a web server in front of it has to as well.

**Tests.** `EmfStoreBrowserTest`, a desktop test, starts a server, fills projects with the desktop engine, runs `web-emfstore/server-test` on them in Node.js and in Chromium, and opens what the browser made.

### Working offline (WEB-09)

On the desktop, and with Vellum in the browser, a user can close a document with saved changes, lose the connection, restart, and go on. With EMFStore in the browser, every change that isn't committed is gone when the page is, unless the app turns on what this section describes.

**What the user sees**

| To do this | Without a connection |
| --- | --- |
| Open a document that was opened here before | Works, with the changes saved here |
| Open any other document | EDOC-601 |
| Edit, undo, Save, Close, New in a project that has a copy, Save As... within it | Work |
| Commit, Update, Sync | EDOC-601. What was saved stays, and the user tries again later |
| Close the page, or restart the computer | Saved changes are there at the next Open. Unsaved ones are gone, as on the desktop |

Nothing is sent by itself when the connection is back. The user runs Commit or Sync, as on the desktop.

**Turning it on.** The app gives the client a storage, and Bindery needs no option for it.

```ts
const client = new EmfStoreClient({ url, storage: new IndexedDbStorage() });
```

Without a storage, copies are in memory only. The browser allows a storage only for pages loaded over HTTPS or from `localhost`. Elsewhere, giving one is a mistake in the app, and Open throws an `Error`.

**Actions.** What changes when the client has a storage:

| Action | Behavior |
| --- | --- |
| Open | Shows the local copy if there is one, with its saved changes pending, and doesn't ask the server. Otherwise loads the newest version and keeps it. As on the desktop, Open doesn't update a copy: `isOutOfDate` soon shows that the server has more, and the user runs Update. If the copy doesn't have the document, no document of the project is open and nothing waits to be sent, Open updates the copy first, because another user may have added it. |
| New, Save As... | As Save. If the changes can't be stored, the documents are as they were before. |
| Save | Finishes when the changes are on the device. If they can't be stored, because the disk is full, say, it fails with EDOC-401, and the document still has unsaved changes. Edits made while the others are being stored stay unsaved. |
| Commit, Update, Sync | Save first, as now. If the page ends before the server's answer arrives, the next Commit, Update or Sync finds out whether the changes were stored, and never stores them twice. If the user has made more changes since, Commit fails with EDOC-703, because the version on the server is newer than the copy, though it is the user's own; Update and Sync bring both together. If the server's answer can't be kept on the device, the action still succeeds, and the engine option `onStorageError` tells the app. Without it, the browser's console says so. |
| Close | With Discard, goes back to the last Save. The project's last document lets go of the copy, which stays on the device. |
| Checkout | `checkout(uri)` on the engine replaces the local copy with the newest version and opens the document. As on the desktop it asks before it replaces one (EDOC-103), because the saved changes of every document in the project are lost. The copy is only dropped once the server has answered and has the document (EDOC-601, EDOC-101), and if another tab saved changes meanwhile, Checkout asks again. It fails with EDOC-105 while a document of the project is open, and with EDOC-112 if another tab has the copy. Without a storage it replaces a copy in memory that has saved changes. It is the way out when the copy can't be updated any more (EDOC-705). |

- **Waiting changes.** `hasPending()` on the engine includes the copies on the device, of the servers and users that the engine has worked with since the page was loaded. `documents(uri)` lists a copy's documents without the server.
- **Local copies.** `localCopies(server)` on the engine lists the projects that have one on the device, without the server: address (`uri`), `name`, whether changes wait (`hasPending`), and when something was last stored (`savedAt`). They are those of the client's user (EDOC-501 without one).
- **Removing one.** `removeLocalCopy(uri)` deletes a project's copy from the device, and nothing on the server. It needs no server. It asks first if changes would be lost (EDOC-103, which then names the project), and fails with EDOC-105 while a document of the project is open and with EDOC-112 if another tab has the copy. Without a copy it does nothing.
- **Element states** are the same after Open as before Close. Conflicts aren't kept, so the next Update finds them again, as on the desktop.
- **Undo** doesn't reach back before Open.

**Signing in.** Without the server nobody can log in, so the app says whose copies to show: it remembers the name `logIn` returned and calls the client's `workAs(name)`. That proves nothing and only chooses the copies. The first action that needs the server then fails with EDOC-501, and works after `logIn`. Out-of-date notices, which end with the session, go on with that action, or by themselves within 30 seconds. Without a user's name, Open fails with EDOC-501. Each user has their own copies. If another user logs in while a document is open, its Commit, Update and Sync fail with EDOC-501, so nobody sends another user's changes.

**Two tabs.** One tab at a time can have a project's copy, or each would overwrite the other's changes. Open in a second tab asks through `confirm` (EDOC-112).

With a yes, the document opens read-only at the server's newest version, without a copy and without the changes that wait in the other tab. That needs the server (EDOC-601). Without a yes, Open fails with EDOC-112. New and Save As... into such a project fail with it without asking. `documents(uri)` then lists what the server has. Once the other tab has closed the project's documents, the next Open gets the copy.

**Model upgrades (SPI-05).** An administrator can upgrade the project's model while a copy waits on a device. The browser has no upgrader, and the server refuses changes made with the older model.

- *No changes wait.* Update loads the newest version. If the app doesn't have the new model, that is EDOC-201, and the copy stays as it was.
- *Changes wait.* Commit, Update and Sync fail with EDOC-206, and the project's open documents are read-only from then on (`isUpgradeNeeded`). Edits made while the server answered are saved with the rest, and the undo histories end. New and Save As... into the project fail with EDOC-206 too. Opened again, a copy on the device can be edited until the next action that needs the server, because Open doesn't ask it. An upgraded server may refuse an old copy by its model or by its checksum, which alone would be EDOC-705, so the engine compares the packages that the project uses on the server with the copy's: another version of a package (Cambium's naming, `.../<package>/<version>`) in place of the copy's is an upgrade. If the server can't be asked, the action fails for that reason, and the next one finds out. Save On... keeps the changes in another document, such as an XMI file, and Checkout drops them. Save As... can't keep them, because the server would refuse the older model in any project.
- *The app was updated too, and no longer has the older model.* Open fails with EDOC-201, naming it, and keeps the copy. An app that changes its model should therefore ship both versions for a while, as for Vellum.

**What the app still does**

- Starts without a connection itself, with a service worker.
- Calls `navigator.storage.persist()`. Without it a browser may delete the copies when the disk is nearly full, and Safari does after seven days without a visit, unless the site is on the home screen.
- Decides what is right on a shared computer. Copies aren't encrypted, and anyone who can use the browser's developer tools there can read them.

**Tests.** `web-emfstore/test/offline.test.ts` stages what goes wrong against a stand-in for the server: lost connections and answers, a full disk, another user, edits during a Save. `EmfStoreBrowserTest` has the same work on a real server, with a storage in memory in Node.js and with the browser's own database and locks in Chromium. `EmfStoreBrowserUpgradingTest` upgrades a real server's projects with Cambium while Node.js has copies with changes.

**Decisions.** Settled in January 2027:

1. **Open shows the local copy,** even when the server can be reached and nothing waits, as on the desktop and with Vellum. Bringing such a copy up to date first, which is what the browser did without copies, would always show the newest version, but make Open slower and different from the desktop.
2. **A project that is open in another tab opens read-only from the server, after asking (EDOC-112).** EDOC-105 would need no new code, but "is already open" is wrong for a document that isn't open itself.
3. **Changes from before a model upgrade are EDOC-206, and the document is read-only,** as with Vellum in the browser. EDOC-401 with the server's reason would tell the user to retry, which can't work.
4. **A copy leaves the device only through `removeLocalCopy`.** On the desktop copies stay too. Deleting a copy when its last document closes and nothing waits would leave less on shared computers, but then only documents with waiting changes would open without a connection.
5. **Unsaved changes are gone after a crash,** as with the desktop's EMFStore engine. CDO's recovery file (EDOC-409) could be a pattern for both later.
