# Base EDocument SPI

Every persistence engine meets the eleven requirements below. Code that depends only on these runs unchanged on any engine.

| ID | Requirement |
| --- | --- |
| SPI-01 | **Namespace.** Exposes the documents it stores through a hierarchical namespace. |
| SPI-02 | **Identity.** Identifies each EDocument by a unique URI. Each engine uses its own URI scheme. |
| SPI-03 | **NOSSC actions.** Implements New, Open, Save, Save As..., and Close. |
| SPI-04 | **Root resource.** Defines one root resource per document and gives access to the document's root element through it. |
| SPI-05 | **Migration.** Upgrades model instances to the current metamodel version with Cambium. |
| SPI-06 | **Editing domain.** Creates an EMF editing domain that extends `AdapterFactoryEditingDomain`, uses a command stack that implements `EDocumentCommandStack`, and uses the `AdapterFactory` returned by the `AdapterFactoryProvider`. |
| SPI-07 | **Errors.** Reports persistence failures through a standard set of error messages ([03-errors.md](03-errors.md)). |
| SPI-08 | **Content type.** Uses the metamodel's nsURI, including its version, as the document's content type. A Cambium upgrade therefore changes the content type. |
| SPI-09 | **Save On...** Saves the document to another engine, such as from XMI to CDO, under that engine's URI. |
| SPI-10 | **Open From...** Opens a document from any other configured engine. |
| SPI-11 | **Events.** Tells listeners when a document is saved, closed, updated with other users' changes, or committed, and tells registry-wide listeners when documents are created and opened. |

## Notes on the base SPI

- **SPI-02:** The URI scheme tells clients which engine owns a document. Moving a document to another engine with Save On... (SPI-09) therefore changes its URI.
- **SPI-04:** The root resource is the document's entry point. Engines that split a document into several resources still present exactly one root.
- **SPI-03:** Open takes the option `EDocument.OPTION_READ_ONLY`. A document opened read-only reports `isReadOnly()`, its editing domain treats its resources as read-only, `isSaveNeeded()` is false, and Save fails with EDOC-402. Save As... writes a new document that is not read-only; Close never saves it.
- **SPI-05:** Open asks before upgrading (EDOC-202). Cancel fails Open, and the caller may then open the document read-only, which upgrades it in memory without asking again and never writes it over the original. A document newer than every version Cambium knows fails with EDOC-204. Upgrade failures are EDOC-203, and cancelling the upgrade's progress monitor is declining it (EDOC-202).
- **SPI-06:** `EDocumentCommandStack`, in `com.humanfactor.bindery.core`, is a `CommandStack` that reports `isSaveNeeded()` and tells listeners when it changes, such as for an editor's dirty marker. Engines extend `BasicEDocumentCommandStack`, EMF's `BasicCommandStack` with those listeners; a partitioned document's stack also runs each command, Undo and Redo in a Tessera operation (FS-03). Changes no command made, such as an upgrade on Open (SPI-05), make a save needed through `markSaveNeeded()`. `EDocument.getCommandStack()` returns the stack. Editing domains are `AdapterFactoryEditingDomain`s; Bindery does not use EMF Transaction.
- **SPI-08:** For documents that mix metamodels, the content type is the nsURI of the root element's EPackage.
- **SPI-09:** Save On... carries the document's attachments (FS-04, SH-05) to the target engine as well as its model. Once the target document exists, the original closes, discarding its changes, which the target has, and an editor goes on with the target document, as after Save As.... The original's stored document is left as it was. If Save On... fails, the original stays open with its changes; if the original cannot close, it stays open too, and Save On... still returns the target.
- **SPI-11:** `EDocument.addListener` and `removeListener` take an `EDocumentListener`, whose methods all do nothing by default: `saved(document)` after Save or Save As... (the document then has its new URI), `closed(document)` after Close, `updated(document)` after a shared engine brought other users' changes into the open document, and `committed(document)` after a shared engine committed it. `EDocumentEngines.addListener` takes an `EDocumentEnginesListener`, told `created(document)` and `opened(document)` for documents made by New, Open, Open From... and Save On... through that registry, and `closed(document)` when one of them closes. Listeners are called on the thread that did the work, which for `updated` may not be the UI thread, and after the work is done; a listener that throws is logged and the others are still called. Save On... reports `created` for the target and `closed` for the original. The listeners replace EDocument's static `IEDocumentListener` registry; the about-to and storage-type events are not carried over.

## Edit and editor code generation

The framework extends EMF code generation for the edit and editor plug-ins. The generated components contribute New, Open, Save, Save As..., Save On..., Open From..., and Close actions to menus and toolbars, wired to the base SPI (SPI-03, SPI-09, SPI-10).

Because the generated actions call only the base SPI, the same generated editor works with any engine. Engine-specific actions, such as Vellum's Checkout or Commit, are contributed separately by that engine's client library.

**Generator.** `com.humanfactor.bindery.codegen` adds a generator adapter to EMF's code generation; EMF's own templates are unchanged. For each package EMF generates an editor for, it also writes `<Prefix>DocumentEditor`, which extends EMF's `<Prefix>Editor` and hands its document work to `EDocumentEditorSupport` in `com.humanfactor.bindery.ui`. In the editor plug-in it registers that editor as the default for the model's files and for the package's content type (SPI-08) with `com.humanfactor.bindery.ui.editors`, names it in `plugin.properties`, and requires `com.humanfactor.bindery.ui`. EMF's editor stays registered, under Open With. Each generation merges the class with JMerge, as EMF does its own code, so members whose `@generated` tag the user removed are kept. The `plugin.xml` entries carry the generation key `bindery`: generation replaces them, unless the user removes the key from an entry.

**Prompts.** `com.humanfactor.bindery.ui` asks the user through two small interfaces, so the actions run without dialogs in tests and headless code:

- `EDocumentLocationChooser` chooses a document URI for New, Open, Save As..., Save On... and Open From..., by default with the namespace browser of the engines (SPI-01). It returns no URI when the user cancels.
- `EDocumentCloseConfirmer` asks what to do with a document's unsaved changes on Close: Save, Discard, or Cancel ([Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes)).

Warnings partway through an action are answered by a warning handler ([03-errors.md](03-errors.md#rules-for-every-error)); the dialog version names the button that goes on after the action, such as Replace for EDOC-103 or Upgrade for EDOC-202. The actions show errors in a message that follows the Message voice rules, with the URI, code, and cause under Details.

**Editors.** A generated editor implements `EDocumentEditor`: `getDocument()`, and `setDocument(document)`, which Save On... calls so the editor goes on with the new document. It opens its document through Bindery and uses the document's editing domain (SPI-06), and Save, Save As... and Close go through the base SPI. Close asks with the `EDocumentCloseConfirmer`; when the application shuts down, the workbench asks once for every editor with unsaved changes (02-engines.md, Application shutdown). If Save fails, Close is cancelled and the editor stays open. Revert reopens the document from its URI, discarding its changes. When the document's files change on disk, the editor reopens it too, after asking if the editor has unsaved changes. Its input is an `EDocumentEditorInput`, which holds the document's URI and, after Open From..., the open document, or a file's input when the user opens a model file from the workspace. Two inputs with the same URI are equal, so the workbench reuses an editor that already shows the document. An editor registers the content types (SPI-08) it opens with the extension point `com.humanfactor.bindery.ui.editors`. Open From... opens the document, then the editor registered for its content type; if there is none, it closes the document again and says so.

**Recent documents.** `com.humanfactor.bindery.ui` remembers the last ten documents an `EDocumentEditor` opened or saved, on any engine, by URI and display name, in the bundle's preferences. The File menu lists them after Open From..., most recent first, numbered 1 to 9 then 0 as mnemonics. Choosing one opens the document as Open From... does, or activates the editor that already shows it (EDOC-105). If it is no longer there (EDOC-101), the message says so and the entry leaves the list. Save As... and Save On... add the new URI; the old one stays.

**Commands.** `com.humanfactor.bindery.ui` contributes the commands Save On... (`com.humanfactor.bindery.ui.saveOn`) and Open From... (`com.humanfactor.bindery.ui.openFrom`) to the File menu, after Save As... and after Open, and to the main toolbar. Save On... is enabled when the active editor is an `EDocumentEditor`.
