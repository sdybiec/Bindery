# Documents and engines

## Documents

A document (`EDocument`) is an EMF model that a user opens, edits and saves as one unit, such as a library or an order book. It has:

| Part | API | What it is |
| --- | --- | --- |
| Address | `getURI()` | A URI that names it uniquely; its scheme names the engine that stores it (SPI-02) |
| Name | `getDisplayName()` | What messages and titles call it, such as "Orders" |
| Root element | `getRoot()` | The model's top element, held by the document's one root resource (SPI-04) |
| Content type | `getContentType()` | The root package's namespace URI, version included, such as `http://www.humanfactor.com/bindery/examples/library/1.0.0` (SPI-08) |
| Editing domain | `getEditingDomain()` | An EMF `AdapterFactoryEditingDomain` whose command stack is an `EDocumentCommandStack` (SPI-06) |
| Attachments | `getAttachments()` | Images and files stored with the document ([Attachments](../guides/attachments.md)) |
| State | `isOpen()`, `isSaveNeeded()`, `isReadOnly()`, `isUpgradeNeeded()` | Whether it's open, has unsaved changes, was opened read-only, or still needs an upgrade written |

A document may be stored as many resources: the XMI engine splits a large model across files with Tessera, and CDO keeps it as objects in a repository. Your code still sees one root element and one editing domain.

### Editing

Make changes through the editing domain's command stack, as EMF editors do. Then Undo works, `isSaveNeeded()` follows the changes, and an editor's dirty marker can listen to `EDocumentCommandStack`. The stack also runs each command inside whatever the engine needs around it, such as a Tessera operation for a partitioned document.

Two options of New and Open shape the editing domain (SPI-06):

- `EDocument.OPTION_ADAPTER_FACTORY_PROVIDER` gives the adapter factory, usually your model's generated item provider factory. Without it, the engine uses EMF's global registry of item providers.
- `EDocument.OPTION_EDITING_DOMAIN_FACTORY` lets you create the editing domain yourself, from the engine's command stack and resource set.

### Listening

`addListener(EDocumentListener)` tells you when the document is saved, closed, updated with other users' changes, committed, or when locks on its elements change (SPI-11). Every method does nothing by default, so you override only what you need:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#listeners -->
```java
document.addListener(new EDocumentListener() {
    @Override
    public void saved(EDocument saved) {
        heard.add("saved " + saved.getDisplayName());
    }

    @Override
    public void closed(EDocument closed) {
        heard.add("closed " + closed.getDisplayName());
    }
});
```

`EDocumentEngines.addListener(EDocumentEnginesListener)` hears about every document the registry creates and opens.

## Engines

An engine (`EDocumentEngine`) stores documents in one kind of storage. Bindery has four:

| Engine | ID | Type | Storage |
| --- | --- | --- | --- |
| [XMI](../guides/xmi.md) | `xmi` | Filesystem | XMI files on disk or in the Eclipse workspace, partitioned with Tessera when large |
| [Vellum](../guides/vellum.md) | `vellum` | Offline sharable | A project on a Vellum server, with a local copy to work on disconnected |
| [EMFStore](../guides/emfstore.md) | `emfstore` | Offline sharable | A project on an EMFStore 1.9 server, with a local copy |
| [CDO](../guides/cdo.md) | `cdo` | Online sharable, or offline with its offline mode | A resource in a CDO repository |

Every engine implements the same base SPI (SPI-01 to SPI-11), so code that uses only `EDocument` and `EDocumentEngines` runs on any of them. The sharable engines add a shared layer: sharing with other users, element states, conflicts, change notification, and actions beyond the base, such as Commit. You reach those through the document's own type (`VellumDocument`, `EmfStoreDocument`, `CdoDocument`) or the optional parts of `EDocument` that return null on engines without them, such as `getConflicts()`, `getLocks()` and `getHistory()`.

### The registry

`EDocumentEngines` maps URI schemes to engines. `EDocumentEngines.getDefault()` is the registry an Eclipse application uses: each engine's bundle registers it for its schemes through the `com.humanfactor.emf.bindery.core.engines` extension point, so installing an engine's bundle is enough. In plain Java, or for engines you configure yourself, use `register(engine, schemes...)`.

The registry's `create`, `open` and `saveOn` methods find the engine from the URI and call it. `getEngine(uri)` returns the engine itself, and fails with [EDOC-104](../reference/errors.md#edoc-104) when no engine owns the scheme.

### The namespace

Each engine's `getNamespace()` lists the documents it can reach as a tree (SPI-01): folders on disk, projects on a Vellum or EMFStore server, the resource tree of a CDO repository. The namespace browser in `com.humanfactor.emf.bindery.ui` shows it when the user chooses a document to open or a place to save.

## What to read next

- [Document addresses](addresses.md): the URI each engine expects.
- [Actions](actions.md): what each action does on each engine.
- The [capability matrix](../../../docs/spec/02-engines.md#capability-matrix) in the specification, for every difference between engines at a glance.
