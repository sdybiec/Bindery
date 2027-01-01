# Browser

## 10. Try Bindery in a web browser

The browser showcase edits the same Library model through Sapwood and Bindery's asynchronous EDocument API. It supports local XMI documents and the desktop showcase's Vellum and EMFStore servers; libraries on EMFStore can be edited offline. CDO is not a browser engine yet.

<figure markdown>
![Desktop Java EMF and browser TypeScript Sapwood clients share a Vellum repository. Both have XMI support; the picture shows CDO and EMFStore on the desktop only.](../assets/user-guide/08_desktop_browser_interoperability.svg)
<figcaption>Figure 9. Desktop and browser clients can collaborate through Vellum, while supporting different sets of persistence engines. The picture is from before the browser showcase could use EMFStore.</figcaption>
</figure>

Open the browser showcase: [sdybiec.github.io/Bindery/showcase/](https://sdybiec.github.io/Bindery/showcase/)

### Exercise: work locally in the browser

1. **Create a document.** Under In This Browser, select Create the Classics… and enter a name. Eight books and their cover content are created in the browser's Origin Private File System.
2. **Edit and Save.** Choose a book in the tree, change a property in Properties, then Save. Undo and Redo operate on the command stack. Close discards unsaved changes only after confirmation; save explicitly if you want to retain them.
3. **Open a desktop library.** Under On This Computer, choose Open a Folder… in Chrome or Edge. Select the desktop showcase workspace's Showcase folder. Open `Classics.library`; for `Large.library` the editor opens the partitioned content read-only.

### Exercise: share across desktop and browser

1. **Start the desktop showcase.** Its Vellum server runs on `localhost:47801`. Allow the browser to reach local-network devices if prompted. Under Vellum on localhost:47801 choose Connect… and sign in as `demo` / `demo`.
2. **Publish a copy.** With a browser XMI document open, select Save On Vellum… and give it a project name. Then open that project in the desktop with Open From....
3. **Edit across clients.** Commit a changed book from the desktop; the browser shows a notice to Update. Or change and Save in the browser, click Commit…, enter a message, then update from the desktop.
4. **Resolve a conflict.** Change the same feature in both clients and commit one. The other client can Update, then choose Keep Mine or Keep Theirs if a conflict is reported. The showcase offers whole-conflict choices; the engine also supports element-by-element choices.

### Exercise: edit without a connection

Follow [Work offline](../getting-started/showcase.md#work-offline) with a library on the EMFStore server.

Browser storage is isolated by origin and profile. To keep a backup, copy the document and its contents to an appropriate durable store; do not rely on browser-local storage alone. The desktop demo servers run on your computer only.

More: [Try the showcase](../getting-started/showcase.md); the showcase's source in [`examples/showcase-web`](../../../examples/showcase-web).

## 11. Integrate the browser API

The packages are source only, not published on npm: `@humanfactor/bindery-web` (`web/`) and `@humanfactor/bindery-web-vellum` (`web-vellum/`). They use Sapwood's packages pinned to 0.5.2, and the Vellum package takes Vellum's JavaScript packages (`@emf-vellum/*`) from npm, at the version `web-vellum/package.json` pins (1.1.2 on main). The TypeScript EDocument lifecycle returns promises (WEB-01); it uses the same EDOC codes and icons as Java.

### XMI storage options

| URI scheme | Storage behavior |
| --- | --- |
| **`opfs:`** | Origin Private File System, writable. |
| **`picked:`** | A user-picked folder or file; requires file-system access permission. Pick a folder for attachments and partitions. |
| **`http:` / `https:`** | Read-only remote XMI; cannot Save in place. |
| **`mem:`** | In-memory documents; useful for tests. |

### Run from source

```bash
npm ci --prefix web
npm --prefix web test
npm ci --prefix web-vellum
npm --prefix web-vellum test     # starts a Vellum server: needs Java 21 and Maven
cd examples/showcase-web
npm ci
npm run dev
```

Open http://localhost:5199. For the showcase's type check run `npm run typecheck` in the example, after installing the web dependencies (`npm ci --prefix web`).

### What the application must provide

- **XMI:** Register metamodels in Sapwood's package registry, register `XmiDocumentEngine`, and use the editing domain and command stack. Supply an asynchronous `confirm` for warnings.
- **Vellum:** Provide the workspace and metamodel callbacks; the workspace brings its connection and durable store. Use the `watch` callback for version events, `blobs` for content, and durable `pending` and `cache` stores (`content`) for attachments. Without durable attachment stores, unsent content can disappear on reload.
- **Know the browser limits:** Tessera documents open read-only, with an optional `evictionBudget` and asynchronous partition access; no Save, Save As... or Save On... from partitioned documents. Browser model migration is not implemented; only XMI, Vellum and EMFStore engines are provided.

More: [Bindery in the browser](../browser/index.md); [XMI in the browser](../browser/xmi.md); [Vellum in the browser](../browser/vellum.md); [EMFStore in the browser](../browser/emfstore.md); [Browser options](../reference/options.md#browser-options).
