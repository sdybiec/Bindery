# Bindery in the browser

Bindery for browser apps offers the EDocument API in TypeScript, over Sapwood, EMF for TypeScript (00-overview.md, Sapwood). It starts with XMI documents; a Vellum engine follows once Vellum's browser client is published (Vellum engine, below).

| ID | Requirement |
| --- | --- |
| WEB-01 | Offers the actions of the base SPI (01-base-spi.md) under the same names, with the same EDOC codes and messages, as asynchronous calls: each returns a promise and never blocks. |
| WEB-02 | Finds a document's engine by its URI's scheme, as SPI-03 does, and fails with EDOC-104 when no engine serves it. |
| WEB-03 | Reads and writes XMI that the desktop's XMI engine reads and writes, byte for byte (00-overview.md, Sapwood, Documents). |
| WEB-04 | Stores XMI documents in the browser's private file system, in files the user picks, and in memory, and reads them over http(s). |
| WEB-05 | Edits through Sapwood's editing domain and command stack, so every change can be undone and the document knows when it has unsaved changes. |
| WEB-06 | Never overwrites a document that changed in storage after it was read or last saved. |

## Package

The browser API is the `web/` package, `@humanfactor/bindery-web`, which also holds the error catalog and the icons (00-overview.md, Sapwood). It isn't published. It depends on Sapwood's published packages `@emf-sapwood/core`, `@emf-sapwood/xmi`, `@emf-sapwood/edit` and `@emf-sapwood/storage`, each at exactly the version its `package.json` names, and on nothing else. It runs in browsers and in Node.js 22.18 or later, where its tests run.

## The API (WEB-01, WEB-02)

The names follow the Java API: `EDocumentEngines`, `EDocumentEngine`, `EDocument`, `EDocumentException` and `UnsavedChanges`.

- **Engines.** An app creates an `EDocumentEngines` and registers each engine for the schemes it serves. `create(uri, root, options)` and `open(uri, options)` find the engine by the URI's scheme (EDOC-104).
- **Documents.** An `EDocument` has the URI, display name, engine, root resource, root, editing domain and command stack of the Java one, and `isOpen`, `isSaveNeeded` and `isReadOnly`. `save()`, `saveAs(uri)`, `saveOn(uri)` and `close(unsavedChanges)` return promises. Save On... to another engine's URI goes through `EDocumentEngines.saveOn(document, uri, options)`, which finds that engine by the URI's scheme (EDOC-104). Listeners hear `saved`, `dirtyChanged` and `closed`.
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
| `picked:` | A file the user picked. The app registers the file handle it got from the browser's file picker with the engine and is given the URI to open it by. | Yes, once the browser grants write access to the handle |
| `http:`, `https:` | A document on a web server | No: documents open read-only, and Save fails with EDOC-402 |
| `mem:` | In memory, for tests and documents nobody stores | Yes |

The format is XMI whatever the file's extension, as on the desktop.

### Actions

| Action | Behavior |
| --- | --- |
| New | Stores the root as a new document. If something is stored at the URI, asks (EDOC-103) before replacing it. |
| Open | Reads the document. Fails with EDOC-101 if nothing is stored at the URI, EDOC-301 if it can't be read as XMI, EDOC-302 if it has no root, and EDOC-201 if its root's metamodel isn't registered. |
| Save | Writes the document if it has unsaved changes. Fails with EDOC-402 if it is read-only, EDOC-403 if what is stored changed since it was read or last saved (WEB-06), and EDOC-401 if the write fails. |
| Save As... | Writes the document to a new URI on the same engine and makes that the document's URI. Asks before replacing what is stored there (EDOC-103). The original stays as it was last saved. |
| Save On... | Writes a copy to a URI served by another engine, or by this one, and opens the copy as its own document. The original stays open, unchanged. |
| Close | As on the desktop (02-engines.md, Closing with unsaved changes): with unsaved changes the app must say Save or Discard, and Close fails without changing anything if saving fails. |

**Changed in storage (WEB-06).** Browser storage keeps no modification times the engine can rely on, so the engine keeps a digest of the bytes it last read or wrote and compares the stored bytes with it before each Save.

### Not in the browser yet

- **Partitioned documents (FS-03).** Open of a Tessera descriptor fails with EDOC-301, saying that partitioned documents can't be opened in the browser yet.
- **Upgrading (SPI-05).** A document at an older version than the registered package's required version fails to open with EDOC-202. With the `readOnly` option it opens read-only at its own version instead. Whether a browser app can upgrade is left with ADR 0022 §9.5 in EMFStore-NG.
- **Attachment content (FS-04).** Attachment values are kept as the text the file holds, so they survive Save, but their content can't be read or stored in the browser yet.
- **Eviction.** Documents are always loaded whole.

## Vellum engine

A browser Vellum engine is planned on `@vellum/sapwood`, Vellum's Sapwood binding (EMFStore-NG ADR 0022), with Commit, Update, Sync and conflict resolution (SH-09) behind the same API. It waits until `@vellum/client`, which that binding depends on, is published.
