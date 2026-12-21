# Getting started

## 3. Install, build and launch

### Prerequisites

- **Desktop source build:** JDK 21, Maven 3.9.9 or newer, Eclipse 2025-09 target platform; a display for UI tests.
- **Browser development:** Node.js 22.18 or newer. Vellum's JavaScript packages come from npm; the browser Vellum engine's tests and the browser showcase's test also need Java 21 and Maven, for the Vellum server they start.

### Build from the source repository

```bash
git clone https://github.com/sdybiec/Bindery.git
cd Bindery
mvn clean verify
# Linux without a display:
xvfb-run -a mvn clean verify
```

A successful build creates a p2 repository under `releng/com.humanfactor.emf.bindery.repository/target/repository`. The showcase product is built under `examples/com.humanfactor.emf.bindery.examples.product/target/products`.

To install Bindery into a target platform without building it, use the p2 repository GitHub Pages serves from `main`: `https://sdybiec.github.io/Bindery/p2/`.

### Launch the desktop showcase

1. **Choose an archive for your operating system.** Linux x86_64 tar.gz, Windows x86_64 zip or macOS aarch64 tar.gz; CI retains its build artifacts for two weeks. Each includes a Java runtime.
2. **Extract it and launch `bindery-showcase`.** The archives are unsigned, so macOS and Windows warn before opening them; verify their provenance first. The showcase's workspace is `bindery-showcase-workspace` under your home folder.
3. **Wait for the sample creation and server startup.** The showcase starts its demo servers and, on first start, creates the Showcase project and opens Classics, a library of eight books with covers. Large contains 2,000 generated books in a partitioned model.

### Develop in Eclipse with Oomph

Use the Eclipse Installer in Advanced Mode, and drag the Bindery configuration URL onto its title bar (or use Apply Configuration). It provisions Eclipse for RCP and RAP Developers 2025-09, imports projects into working sets, configures Java 21 and UTF-8, and activates the target platform.

```
https://raw.githubusercontent.com/sdybiec/Bindery/main/releng/BinderyConfiguration.setup
```

For an existing Eclipse, use File > Import > Oomph > Projects into Workspace and add `releng/Bindery.setup`. Alternatively import existing projects (search for nested projects), open `releng/bindery.target` and select Set as Active Target Platform.

More: [Set up Eclipse](../getting-started/eclipse.md); [Try the showcase](../getting-started/showcase.md); [Install Bindery in an application](../operate/install.md).

## 4. Your first desktop document

The showcase is a real Eclipse application editing the sample Library Ecore model. It lets you exercise the base lifecycle before trying repositories. The sample project is called Showcase and the document name is `Classics.library`.

1. **Open `Classics.library`.** Select it in the workspace's project browser, double-click it and expand the Library root to see books and authors. The generated Bindery editor is registered as the default.
2. **Edit a book.** Select a book and change a property such as title or summary in the Properties view. The editor becomes dirty. Undo and Redo work through the EMF command stack.
3. **Save, then close and reopen.** Use File > Save (or Ctrl+S on typical desktop platforms). The XMI document and relevant attachment content are saved on disk. Reopen the document to confirm the edit persists.
4. **Try Save As....** Select another file name on the same engine; confirm any replacement warning (EDOC-103) only if intended. The editor follows the new document. The original remains at its last saved state.
5. **Try close without saving.** Change a property, then close the editor. Save writes the change, Discard keeps the last saved state, and Cancel leaves the editor open.

### The everyday actions

| Action | Use it to… |
| --- | --- |
| **New** | Create a model at an address supported by a configured engine. |
| **Open** | Open an existing document; Open From... browses across configured engines. Opening a document that is already open gives you the open one, unsaved changes included, and shows its editor (EDOC-105). |
| **Save** | Persist in place according to the current engine. |
| **Save As...** | Write a new address on the same engine and continue with it. |
| **Close** | Release the document; resolve unsaved changes before it closes. |
| **Revert** | Reopen from its URI, discarding unsaved edits. |

The File menu remembers the last ten documents opened or saved by Bindery editors, across engines. Choosing one already open activates its editor. Missing entries are removed after the not-found error (EDOC-101).

Be careful with Showcase > Create Sample Libraries: it replaces the named sample files and their partition and attachment folders. Make separate copies before experimenting.

More: [Actions](../concepts/actions.md); [Your first document](../getting-started/first-document.md), the same steps in code.

## 5. Move a document between engines

Use Save On... when you want to put the current model on a different engine or repository, while retaining the original stored document. Open From... lets you browse and open a document from any configured engine.

| Action | Desktop behavior |
| --- | --- |
| ![](../../../docs/brand/icons/save_on.svg#only-light){ width="16" } ![](../../../docs/brand/icons/save_on-dark.svg#only-dark){ width="16" } **Save On...** | Creates the target with the current model and attachment content; closes the source without saving its unsaved changes there and switches the editor to the target (SPI-09). |
| ![](../../../docs/brand/icons/open_from.svg#only-light){ width="16" } ![](../../../docs/brand/icons/open_from-dark.svg#only-dark){ width="16" } **Open From...** | Chooses a document from an engine namespace, discovers its content type and opens the editor registered for it (SPI-10). |
| **Save As...** | Writes the current model to another location on the same engine (shared engines restrict this to the same server or repository). |

<figure markdown>
![The open XMI document copies current content and unsaved edits to a new Vellum project while the last saved XMI remains unchanged.](../assets/user-guide/06_save_on_transfer.svg)
<figcaption>Figure 6. Save On... copies the current model and attachments to a target engine, without moving the original stored document or its history.</figcaption>
</figure>

### Exercise: XMI to Vellum and back

1. **Start the servers.** In the desktop showcase, the Demo Servers view lists the three localhost servers; the showcase starts them when it starts. Double-click a row to toggle it, or use Start All; Copy Address, in a row's context menu, copies a server address.
2. **Open `Classics.library`, then choose File > Save On....** Select the Vellum engine and enter a unique address, for example `vellum://localhost:47801/classics-demo/classics-demo`. Sign in with `demo` / `demo` when asked.
3. **Verify the target.** The editor is now using Vellum. Select a book and check its properties and cover. The original XMI file remains at its last saved version.
4. **Close and use File > Open From....** Browse the Vellum namespace and select `classics-demo`. The editor is chosen by the Library metamodel's namespace URI.
5. **Return a copy to XMI.** Save On... to a new local file, confirm the feature-not-carried warning (EDOC-801) only if you accept it, then inspect the saved copy.

### What travels and what stays

| Source saved model | Save On... | Target model |
| --- | --- | --- |
| Remains at its last saved state | Copies current model + attachments | New identity / independent document |

Version history does not travel with the copy. Save On... warns before leaving history behind (EDOC-801). If creating the target fails, the source stays open with its changes. If target creation succeeds but source Close fails, both can remain open. Save On... to an address that is already open fails with EDOC-105 and leaves the open document as it was. In the browser, Save On... deliberately leaves the source open.

More: [Moving documents between engines](../guides/moving-documents.md); [Try the showcase](../getting-started/showcase.md), with the demo servers' addresses.
