# XMI in the browser

`XmiDocumentEngine` from `@humanfactor/bindery-web`, short ID `xmi` like the desktop's, stores documents as XMI in the browser's private file system, in files and folders the user picks, and in memory, and reads them over http(s) (WEB-04). It writes the same XMI as the desktop XMI engine (WEB-03), and its attachment folders and partitioned documents have the desktop's layout, so you can move documents between the two as they are.

## Set up the engine

```ts
import { EDocumentEngines, XmiDocumentEngine } from "@humanfactor/bindery-web";

const xmi = new XmiDocumentEngine({ headers: { Authorization: `Bearer ${token}` } });
const engines = new EDocumentEngines();
engines.register(xmi);

// A file the user picks: register its handle, then open it by the URI you get back.
const [handle] = await window.showOpenFilePicker();
const document = await engines.open(xmi.pick(handle), { confirm });
```

| Constructor option | Default |
| --- | --- |
| `opfsRoot` | The origin's own Origin Private File System, for `opfs:` |
| `fetch` | The global `fetch`, for `http:` and `https:` |
| `headers` | None; an object, or a function returning one, sent with every http(s) request |
| `memory` | A memory store of the engine's own, for `mem:`; pass one to share it between engines |

`pick(handle)` registers a file handle from `showOpenFilePicker` or `showSaveFilePicker`. `pickFolder(handle)` registers a folder from `showDirectoryPicker` and returns its `picked:` URI, ending in `/`; documents in it are named by their path, as `picked:/2/orders.library`. The format is XMI whatever the file's extension.

## Actions

| Action | Behavior |
| --- | --- |
| New | `engines.create(uri, root, options)` stores the root as a new document. Asks through `confirm` before replacing what is stored there ([EDOC-103](../reference/errors.md#edoc-103)). |
| Open | Reads the document. Fails with [EDOC-101](../reference/errors.md#edoc-101) if nothing is stored, [EDOC-301](../reference/errors.md#edoc-301) if it isn't XMI, [EDOC-302](../reference/errors.md#edoc-302) if it has no root, and [EDOC-201](../reference/errors.md#edoc-201) if its metamodel isn't registered. http(s) documents, and Open with `readOnly: true`, are read-only. |
| Save | Writes the document if it has unsaved changes. Fails with [EDOC-402](../reference/errors.md#edoc-402) when read-only, [EDOC-403](../reference/errors.md#edoc-403) when what is stored changed since it was read or last saved, and [EDOC-401](../reference/errors.md#edoc-401) when the write fails. |
| Save As... | Writes to a new URI on this engine, which becomes the document's URI. Asks before replacing (EDOC-103). The original stays as last saved. |
| Save On... | Writes a copy to a URI on any engine and opens the copy as its own document. The original stays open, unchanged. |
| Close | With unsaved changes, pass `"save"` or `"discard"`. If saving fails, Close fails and the document stays open. |

**Changed in storage (WEB-06).** Browser storage keeps no modification times the engine can rely on, so the engine keeps a digest of the bytes it last read or wrote and compares the stored bytes with it before each Save. A document never overwrites a change made elsewhere: it fails with EDOC-403, and you decide whether to reopen it or Save As....

## Attachments

`document.attachments` has the desktop's methods (FS-04), as promises:

```ts
import { SetCommand } from "@emf-sapwood/edit";
import type { EDocumentAttachment } from "@humanfactor/bindery-web";

const value = await document.attachments!.create(file, file.type || null, file.name);
document.commandStack.execute(new SetCommand(document.editingDomain, book, book.eClass().getEStructuralFeature("cover")!, value));
await document.save();

const blob = await document.attachments!.read(book.eGet("cover") as EDocumentAttachment);
```

`create(content, mediaType, name)` takes a `Blob`, `Uint8Array` or `ArrayBuffer`; `read(value)` resolves to a `Blob` of the value's media type; `contains(value)` resolves to whether the content is there. Content is kept as on the desktop: one file per digest in the folder beside the document, `<document>.attachments/`, in the same store.

- **Open** reads nothing from the folder. A value read in the `data:` form carries its content, which `read` returns and the next Save stores.
- **Save** writes the content the folder doesn't have yet, then the model. If content can't be written, or the document was never given it, Save fails with [EDOC-404](../reference/errors.md#edoc-404) and doesn't write the model. Save deletes nothing. Browser storage can't rename files, so a file left short by a failed write reads as missing ([EDOC-305](../reference/errors.md#edoc-305)).
- **Save As...** stores the content still in use in the new folder and leaves the original's folder as it was.
- **Save On...** gives the target the content of every value: on this engine by storing it in the target's folder, on another engine as New's `contentSource`.
- **A file picked on its own** has no folder: its document keeps the values it was opened with, and Save fails with EDOC-404 when it would have to store new content. A document in a picked folder keeps its content beside it.
- **http(s)** documents read content from the folder beside them on the server; `create` fails with EDOC-402.

**Removing unused content.** `removeUnused()` works as on the desktop where the store can list a folder: `mem:` (unless you give a memory handler that can't), `opfs:` and picked folders. On an open, writable document with nothing unsaved, it deletes the files no value of the saved document uses, empties the command stack, and resolves to `{ count, bytes }`. A file it can't delete stays, and it rejects with [EDOC-406](../reference/errors.md#edoc-406). Elsewhere `canRemoveUnused()` is false and `removeUnused()` rejects with an `Error`.

## Partitioned documents

Open recognizes a descriptor that the desktop's XMI engine wrote with Tessera (FS-03) and opens the partitioned document **read-only**. It reads the descriptor, then the root partition, and, without an eviction budget, every partition the root reaches, so the document is loaded whole. References across partitions resolve to the same objects as their containment.

- **Save journal.** A save Tessera committed but didn't finish applying (from Tessera 2.5, `<partition folder>/journal/`) is applied in save order over what is stored, as Tessera reads it; a journal without its closing `END` line is ignored. The engine finds the journal by listing the folder, so stores that can't list, `http:` and files picked on their own, are read as stored. The engine only reads: the desktop's next Open or Save applies and deletes the journal.
- **Errors.** EDOC-201 if the content type isn't registered; [EDOC-202](../reference/errors.md#edoc-202) if it is older than the registered package's version, unless you open with `readOnly`; [EDOC-304](../reference/errors.md#edoc-304), naming the partition, if a partition it needs isn't stored; EDOC-301 if the descriptor is incomplete or a partition isn't XMI.
- **Edits** stay in memory: Save fails with EDOC-402, and Close with `"discard"` drops them. Save As... and Save On... aren't offered for partitioned documents yet: they reject without writing anything.

### Eviction

To cap memory, open with `evictionBudget`, a whole number: the partitions kept in memory, the root's included, counted as the desktop's `OPTION_EVICTION_BUDGET` counts them. Without it, or with `0`, the document is loaded whole and has no `partitions`. Any other value throws a `RangeError` before anything is read.

```ts
const document = await engines.open("opfs:/Large.library", { evictionBudget: 40 });
const parts = document.partitions!;           // budget, loaded, get, getAt
const first = await parts.getAt(document.root, "books", 0);
const books = await parts.get(document.root, "books");
console.log(parts.loaded);                    // URIs of the partitions in memory, the root's first
```

- With a budget, Open reads only the root partition. Every other partition stays a proxy until reached: plain `eGet` returns proxies where its partition isn't loaded.
- `get(object, feature)` and `getAt(object, feature, index)` load the partitions the value reaches and return the loaded value; `getAt` loads only that element's partition. A partition that isn't stored rejects with EDOC-304, and the document stays open.
- After each call, the least recently used partitions are unloaded until no more than the budget are loaded. The root partition, a partition with edits, and the partitions of what the call returned are never unloaded, so the budget can be exceeded until they are no longer needed. An unloaded partition's objects become proxies again; reaching them loads the partition again as new objects.
- Because documents are read-only, the desktop's dirty policy and undo handling (`TesseraEditingDomain`, `HoldingCommandStack`) aren't needed: edits stay loaded until Close.

The browser showcase opens every document with `evictionBudget: 40`, so the desktop showcase's large library loads its books as they are shown. The rules are in [05-browser.md](../../../docs/spec/05-browser.md), XMI engine; the desktop side is in [Large models](../guides/large-models.md).
