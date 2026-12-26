# Developer integration

## 12. Use the Java EDocument API

In Eclipse, `EDocumentEngines.getDefault()` discovers engines through the `com.humanfactor.emf.bindery.core.engines` extension point. In standalone Java, create a registry and register engine instances for their URI schemes (`EDocumentEngines.register(engine, schemes...)`). Install and register the model's packages before opening a document.

### Example: open and edit a document

The following is from `GuideTourTest` in the showcase's tests, which runs it on every build against the Library model package with the XMI engine installed. It demonstrates command-based editing, saving and closing. For the showcase's classics, `uri` would be `URI.createPlatformResourceURI("/Showcase/Classics.library", true)`.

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

Types: `EDocument`, `EDocumentEngines` and `EDocument.UnsavedChanges` (Bindery core); `URI`, `Monitor`, `BasicMonitor` and `Command` (EMF common); `EditingDomain` and `SetCommand` (EMF edit); `Library` and `LibraryPackage` (the showcase's Library model); `Map` (`java.util`). Handle `EDocumentException`; the fragment assumes the document exists. `Map.of()` omits warning and credential options, so unexpected warnings cancel rather than proceeding.

### Common API operations

| Operation | Method / intent |
| --- | --- |
| **Create / open** | `engines.create(uri, root, options, monitor)`; `engines.open(uri, options, monitor)`. Open of a URI the registry has open returns that document; New and Save On... to it fail with EDOC-105. `engines.getOpen(uri)` finds it. |
| **Root / edit** | `getRoot()`, `getRootResource()`, `getEditingDomain()`, `getCommandStack()`. |
| **Save / transfer** | `save(...)`, `saveAs(uri, ...)`; `saveOn(uri, ...)`, or `engines.saveOn(document, uri, ...)`, returns the target `EDocument`. |
| **State / support** | `isSaveNeeded()`, `isReadOnly()`, `isUpgradeNeeded()`, `getAttachments()`, `getFeatures()`. |
| **Listen** | `addListener(EDocumentListener)`; registry listeners (`EDocumentEnginesListener`) for the document lifecycle (SPI-11). Marshaling to the UI thread is the application's responsibility. |

More: [Your first document](../getting-started/first-document.md); [Documents and engines](../concepts/documents-and-engines.md); [Errors and warnings](../concepts/errors-and-warnings.md); [API reference](../reference/api.md).

## 13. Generate and configure an Eclipse editor

### Use EMF's generation workflow

1. **Install core, UI and codegen.** Include the XMI engine and any additional persistence engine and UI bundles the application needs in the target and product.
2. **Generate your EMF edit and editor plug-ins.** The Bindery generator adapter creates `<Prefix>DocumentEditor` extending EMF's `<Prefix>Editor`; it delegates to `EDocumentEditorSupport`, registers the default editor and content type, and updates the manifest and plug-in metadata.
3. **Customize safely.** JMerge preserves members whose `@generated` tag is removed; generated `plugin.xml` entries use the generation key `bindery`. For memory budgets, specialize `documentOptions()` and preserve the change across regeneration (`@generated NOT`).
4. **Register storage configuration.** Use `com.humanfactor.emf.bindery.engine.xmi.partitioning` for content types and containment boundaries. Generate the containment reference with `containmentProxies="true"`. Add shared server and repository roots, credential and warning providers, and workspace folders as appropriate.

### Know which capabilities are optional

| API / option | When to use |
| --- | --- |
| **`OPTION_READ_ONLY`** | Open for inspection; Save in place fails (EDOC-402). |
| **`OPTION_WARNING_HANDLER`** | Answer warnings, such as replacing an existing target or upgrading. Default cancels. |
| **`OPTION_CREDENTIAL_PROVIDER`** | Supply shared server credentials; use secure storage only with consent (SH-07). |
| **`OPTION_EDITING_DOMAIN_FACTORY`** | Use a custom editing domain and command stack conforming to the SPI; supply one stack per document (SPI-06). |
| **`getLocks()`, `getHistory()`, `getBranches()`, `getQueries()`, `getConflicts()`, `getSynchronization()`** | Check for null before using optional capabilities. Expose UI only where the engine supports the feature. |

### Package your product

Bindery's feature, `com.humanfactor.emf.bindery.feature`, installs the core, the UI, XMI, CDO and CDO UI, Vellum and Vellum UI. The p2 repository also has codegen, the CDO offline fragment, and EMFStore with its migration and UI bundles, which applications add on their own. GitHub Pages serves `main`'s p2 repository at `https://sdybiec.github.io/Bindery/p2/`. Core and codegen are eligible for Maven Central publication; other bundles need p2. The Central workflow refuses SNAPSHOT versions; do not assume a released artifact is available.

More: [Generated editors](../guides/generated-editors.md); [Options](../reference/options.md); [Install Bindery in an application](../operate/install.md).
