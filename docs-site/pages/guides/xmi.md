# Files (XMI)

The XMI engine stores each document as XMI files on disk, with EMF's own serialization (FS-01). It is Bindery's default engine and is always installed (FS-02). Large models can be split across files with [Tessera](https://github.com/sdybiec/EMF-Model-Partitioning) (FS-03), and documents can carry attachments such as images and PDFs (FS-04).

## When to choose it

Choose XMI when one user works on files on their own disk or in an Eclipse workspace, and the files can go into version control like any other source. There is no server, no sign-in and no sharing: two people who edit the same file at once find out when they save (EDOC-403).

If several people need to edit one model and merge their changes, use [Vellum](vellum.md), [EMFStore](emfstore.md) or [CDO](cdo.md). You can move a document from XMI to any of them later with Save On... ([Moving documents](moving-documents.md)).

## Addresses

The engine takes absolute `file:` URIs and `platform:/resource` URIs (SPI-02). Its namespace (SPI-01) is the file system's own directory tree.

| Form | Example |
| --- | --- |
| File on disk | `file:/home/sam/models/orders.library` |
| File in the Eclipse workspace | `platform:/resource/library/orders.library` |

Any file extension works. The display name is the file name without its extension, so `orders.library` shows as "orders".

```java
URI onDisk = URI.createFileURI("/home/sam/models/orders.library");
URI inWorkspace = URI.createPlatformResourceURI("/library/orders.library", true);
```

## Bundles

| Bundle | What it adds |
| --- | --- |
| `com.humanfactor.emf.bindery.core` | The EDocument API, the engine registry and the error catalog |
| `com.humanfactor.emf.bindery.engine.xmi` | The XMI engine, registered for `file` and `platform` |
| `com.humanfactor.emf.bindery.ui` | Optional: the actions, dialogs and commands of a generated editor ([Generated editors](generated-editors.md)) |

The feature `com.humanfactor.emf.bindery.feature` installs all three. The XMI engine also requires Tessera (`com.humanfactor.emf.partitioning`, from 2.6.0 within 2.x) and Cambium (`com.humanfactor.emf.emodel` and `com.humanfactor.emf.emodel.partitioning`, from 2.1.1 within 2.x), which your target platform takes from Maven Central, as Bindery's own `releng/bindery.target` does.

## Actions

New creates the file and opens the document:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#create -->
```java
Library library = LibraryFactory.eINSTANCE.createLibrary();
library.setName("Orders");

EDocumentEngines engines = EDocumentEngines.getDefault();
EDocument document = engines.create(uri, library, Map.of(), monitor);
```

| Action | On the XMI engine |
| --- | --- |
| New | Writes a new document holding the root element and opens it. If a file is already there, asks first (EDOC-103) |
| Open | Reads the file. A document that is already open is returned as it is (EDOC-105). A missing file fails with EDOC-101 |
| Save | Writes every changed file and attachment. If a file changed on disk since it was read, asks first (EDOC-403) |
| Save As... | Writes the model to a new file, which the document then shows; the original is left as last saved |
| Close | With unsaved changes, Save writes them and Discard leaves the files as they were ([Closing with unsaved changes](../../../docs/spec/02-engines.md#closing-with-unsaved-changes)) |

Edits go through the document's editing domain, so Undo and the unsaved state follow them (SPI-06):

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#open-edit-save -->
```java
EDocument document = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
try {
    Library library = (Library) document.getRoot();

    // Edit through the editing domain, so Undo and the unsaved-changes state follow.
    EditingDomain domain = document.getEditingDomain();
    Command rename = SetCommand.create(domain, library, LibraryPackage.Literals.LIBRARY__NAME, "Orders 2027");
    domain.getCommandStack().execute(rename);

    if (document.isSaveNeeded()) {
        document.save(Map.of(), monitor);
    }
} finally {
    document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
}
```

Open takes `EDocument.OPTION_READ_ONLY`: Save then fails with EDOC-402, and Save As... writes a new document that isn't read-only (SPI-03).

## Partitioning large models

A content type that registers partition boundaries is written partitioned: the document's file becomes a small descriptor, and its partitions go in a sibling folder named after the whole file name, such as `orders.library.partitions/` (FS-03). The namespace lists only the descriptor. A content type registers its boundaries, the containment references Tessera splits on, with the `com.humanfactor.emf.bindery.engine.xmi.partitioning` extension point, as the showcase's library model does:

```xml
<extension point="com.humanfactor.emf.bindery.engine.xmi.partitioning">
   <contentType nsURI="http://www.humanfactor.com/bindery/examples/library/1.0.0">
      <boundary eClass="Library" reference="books"/>
   </contentType>
</extension>
```

Each boundary reference must be generated with `containmentProxies="true"`. Outside Eclipse, `XmiPartitioning.getDefault().register(contentType, references...)` does the same.

New and Save As... write a partitioned document when the content type has boundaries. Open never turns a plain file into a partitioned one, and Save keeps the form the document was opened in, so Save As... is how an existing plain file becomes partitioned. By default a partitioned document keeps every partition it loads until Close; set an eviction budget to cap memory. [Large models](large-models.md) covers both in depth.

## Options

| Option | Type | Used by | What it does |
| --- | --- | --- | --- |
| `XmiDocumentEngine.OPTION_PARTITIONED` | `Boolean` | New, Save As..., Save On... | `false` writes one XMI file even when the content type has boundaries. Save As... of a partitioned document with `false` loads every partition, so it needs memory for the whole model |
| `XmiDocumentEngine.OPTION_EVICTION_BUDGET` | `Integer` | New, Open | How many partitions Tessera keeps in memory. Partitions with unsaved changes stay until Save. Absent or `0`, nothing is unloaded. Ignored for a one-file document |
| `XmiDocumentEngine.OPTION_UNDO_PARTITIONS` | `Integer`, at least 1 | New, Open with a budget | How many partitions the undo history keeps loaded. When a command would go past it, the oldest commands leave the history. Absent, the eviction budget |
| `XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS` | `Boolean` | Save As..., Save On... | `true` writes every attachment value in the `data:` form, with its content, for one self-contained file. Applies only when the result is one file |

The base options in [Reference: options](../reference/options.md), such as `EDocument.OPTION_READ_ONLY` and `EDocument.OPTION_WARNING_HANDLER`, work here too.

## Attachments

A document `orders.library` keeps its attachment content in the sibling folder `orders.library.attachments/`, one file per SHA-256 digest (FS-04). Open reads nothing from it; content is read when you ask. Save writes new content before the model, so a saved model never refers to content that isn't on disk. Save deletes nothing: `EDocumentAttachments.removeUnused()`, or the Remove Unused Attachments command, deletes content no value uses any more. See [Attachments](attachments.md).

## Upgrading older documents

When Open finds a document saved with an older version of its metamodel, it asks first (EDOC-202), then Cambium upgrades it in memory as it loads (SPI-05). Nothing is written until Save. The engine asks the upgraders in `XmiUpgrading.getDefault()`; register your own with `XmiUpgrading.register`. Declining leaves you the option of opening the document read-only, upgraded in memory. See [Upgrading models](upgrading.md).

## Capabilities

The XMI engine has no sharing, element states (SH-08), conflicts, locks, history, branches or server queries: `getObjectState`, `getConflicts`, `getLocks`, `getHistory`, `getBranches` and `getQueries` return null. Access control is the file system's permissions (EDOC-502).

## Errors you may see

| Code | When |
| --- | --- |
| [EDOC-101](../reference/errors.md#edoc-101) | Open of a file that isn't there |
| [EDOC-103](../reference/errors.md#edoc-103) | New or Save As... over an existing file, asked first |
| [EDOC-201](../reference/errors.md#edoc-201) | The file's metamodel isn't installed |
| [EDOC-202](../reference/errors.md#edoc-202) | The file needs a Cambium upgrade, asked first |
| [EDOC-303](../reference/errors.md#edoc-303) | References into other files that no longer resolve, such as after partitioning moved their targets |
| [EDOC-304](../reference/errors.md#edoc-304) | A partition file of a partitioned document is missing |
| [EDOC-307](../reference/errors.md#edoc-307) | A command wrote to an element whose partition was unloaded |
| [EDOC-403](../reference/errors.md#edoc-403) | The file changed on disk after it was read, asked before Save overwrites it |
| [EDOC-404](../reference/errors.md#edoc-404) | Save couldn't store an attachment's content; the model isn't saved |
| [EDOC-406](../reference/errors.md#edoc-406) | Removing unused attachment content left some files behind |

## See also

- [Large models](large-models.md): partitioning and eviction
- [Attachments](attachments.md)
- [Moving documents](moving-documents.md): Save On... and Open From...
- [XMI in the browser](../browser/xmi.md)
- Specification: [Filesystem engine](../../../docs/spec/02-engines.md#filesystem-engine-xmlxmi)
