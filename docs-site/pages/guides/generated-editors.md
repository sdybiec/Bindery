# Generated editors

EMF generates a tree editor for your model that reads and writes files through a resource set. Bindery's code generator, `com.humanfactor.emf.bindery.codegen`, writes a second editor beside it that opens, saves and closes the model through the EDocument API instead, so the same editor works with XMI files, Vellum, EMFStore and CDO. EMF's own templates are unchanged, and EMF's editor stays available under Open With.

## What you need

| Bundle | Where | What it does |
| --- | --- | --- |
| `com.humanfactor.emf.bindery.codegen` | The Eclipse IDE you generate code in | Adds a generator adapter to EMF's code generation |
| `com.humanfactor.emf.bindery.core` | Your model plug-in | The EDocument API, and the `Attachment` data type if your model uses it |
| `com.humanfactor.emf.bindery.ui` | Your editor plug-in, at run time | The document actions, dialogs and commands the generated editor uses |
| An engine bundle, such as `com.humanfactor.emf.bindery.engine.xmi` | Your application, at run time | Stores the documents ([Files (XMI)](xmi.md), [Vellum](vellum.md), [CDO](cdo.md), [EMFStore](emfstore.md)) |

The generator registers itself on EMF's `org.eclipse.emf.codegen.ecore.generatorAdapters` extension point, so once it is installed, Generate Editor Code and Generate All in the GenModel editor run it with no extra setting. It is not needed at run time.

## What the generator writes

For each package EMF generates an editor for, the generator writes:

- **`<Prefix>DocumentEditor`**, in the editor's presentation package, beside EMF's `<Prefix>Editor`, which it extends. It implements `EDocumentEditor` and hands its document work to `EDocumentEditorSupport` in `com.humanfactor.emf.bindery.ui`. For the example library model, that is `LibraryDocumentEditor`, which extends `LibraryEditor`.
- **In `plugin.xml`**, the editor, registered as the default editor for the model's file extensions, and its registration for the package's content type (SPI-08) with the `com.humanfactor.emf.bindery.ui.editors` extension point, which Open From... reads to find an editor for a document.
- **In `plugin.properties`**, the editor's name, and in the manifest, `com.humanfactor.emf.bindery.ui` among the required bundles.

This is what the generator wrote for the showcase's library model:

```xml
<extension point="org.eclipse.ui.editors">
   <!-- @generated bindery -->
   <editor
         id="com.humanfactor.emf.bindery.examples.library.presentation.LibraryDocumentEditorID"
         name="%_UI_LibraryDocumentEditor_label"
         icon="icons/full/obj16/LibraryModelFile.gif"
         extensions="library"
         class="com.humanfactor.emf.bindery.examples.library.presentation.LibraryDocumentEditor"
         contributorClass="com.humanfactor.emf.bindery.examples.library.presentation.LibraryActionBarContributor"
         default="true">
   </editor>
</extension>

<extension point="com.humanfactor.emf.bindery.ui.editors">
   <!-- @generated bindery -->
   <editor id="com.humanfactor.emf.bindery.examples.library.presentation.LibraryDocumentEditorID">
      <contentType nsURI="http://www.humanfactor.com/bindery/examples/library/1.0.0"/>
   </editor>
</extension>
```

Generating again is safe. The editor class is merged with JMerge, as EMF merges its own code: members tagged `@generated` are regenerated, and members whose tag you changed to `@generated NOT` are kept. The `plugin.xml` entries carry the generation key `bindery`; generation replaces them, unless you remove the key from an entry. If EMF hasn't written `plugin.xml` yet, the generator warns and leaves the plug-in files alone, and the next generation completes them.

The generated actions call only the base SPI (SPI-03, SPI-09, SPI-10). Commit, Update and Sync come from `com.humanfactor.emf.bindery.ui`, and an engine's own actions, such as CDO's Rollback, from that engine's UI bundle, not from the generator.

## What the editor does

The editor opens its document through the engine registry and edits it with the document's editing domain (SPI-06), so the Properties view, Undo and the dirty marker work as in EMF's editor.

| Action | In the generated editor |
| --- | --- |
| Open | Opens the document from the editor input's URI, on whichever engine owns its scheme |
| Save | `doSave` saves the document. If Save fails, the error dialog shows and the editor keeps its changes |
| Save As... | Asks for a new location in the namespace browser and saves the document there; the editor goes on with the new URI |
| Close | Asks Save, Discard or Cancel through an `EDocumentCloseConfirmer`. If Save fails, Close is cancelled. On shutdown, the workbench asks once for every editor with unsaved changes |
| Revert | Reopens the document from its URI, discarding its changes |
| Save On..., Open From... | Commands of `com.humanfactor.emf.bindery.ui` (below), which act on the active `EDocumentEditor` |

When the document's files change on disk, the editor reopens it, after asking if it has unsaved changes. Its tab shows the engine's icon with the document overlays, and its tree shows the element overlays of a shared engine (SH-08). A partitioned XMI document shows as one tree: its partition resources are left out.

### Options the editor passes

Every action the editor runs passes the options its `documentOptions()` method returns. As generated it returns none. To set an option, such as an eviction budget for large partitioned models, change the method by hand and mark it `@generated NOT` so the next generation keeps it:

```java
/**
 * @generated NOT
 */
protected Map<String, Object> documentOptions() {
    Map<String, Object> options = new HashMap<String, Object>();
    options.put(XmiDocumentEngine.OPTION_EVICTION_BUDGET, 64);
    return options;
}
```

The editor adds its own warning handler, credential provider, adapter factory and the display's thread for other users' changes to these options; those win over yours. It also names a folder in the workspace for unsaved CDO edits (`EDocument.OPTION_RECOVERY_FOLDER`), unless your options name another, or `null` for none. See [Large models](large-models.md) for choosing a budget.

## The UI bundle

`com.humanfactor.emf.bindery.ui` is what the generated editor runs on. You can also use its parts in hand-written editors and views.

| Type | What it is |
| --- | --- |
| `EDocumentEditor` | The interface a Bindery editor implements: `getDocument()`, and `setDocument(document)`, which Save On... calls so the editor goes on with the new document |
| `EDocumentEditorSupport` | Everything the generated editor delegates to; `forEditor(editor, adapterFactories, documentOptions)` makes one with the workbench's dialogs |
| `EDocumentActions` | New, Open, Save, Save As..., Save On..., Open From... and Close on the base SPI, with no editor attached |
| `EDocumentLocationChooser` | Chooses a document URI; the workbench version is the namespace browser of every engine (SPI-01) |
| `EDocumentCloseConfirmer` | Asks Save, Discard or Cancel on Close |
| `EDocumentSignIn` | The credential provider shared engines use in the workbench (SH-07): a sign-in dialog with a Remember password check box, cleared by default |
| `dialogs.EDocumentDialogs` | The workbench versions of the above, the warning handler, and `showError(shell, failure, document)`, which offers Resolve... for conflicts |
| `dialogs.EDocumentConflictDialog` | Resolve Conflicts: Keep Mine or Keep Theirs for each element in conflict (SH-09) |
| `dialogs.EDocumentKeyConflictDialog` | Duplicate Keys: Keep All, Keep Mine, Keep Theirs or Combine for elements that share a key (SH-10) |

`EDocumentLocationChooser` and `EDocumentCloseConfirmer` are small interfaces so that the actions run without dialogs in tests and headless code.

The bundle also contributes these commands to the File menu and the Bindery toolbar:

| Command | ID | Where |
| --- | --- | --- |
| Open From... | `com.humanfactor.emf.bindery.ui.openFrom` | File menu after Open, and the toolbar |
| Save On... | `com.humanfactor.emf.bindery.ui.saveOn` | File menu after Save As..., and the toolbar; enabled when the active editor is an `EDocumentEditor` |
| Remove Unused Attachments | `com.humanfactor.emf.bindery.ui.removeUnused` | File menu after Save On..., shown when the document's engine offers it |
| Commit, Update, Sync | `com.humanfactor.emf.bindery.ui.commit`, `.update`, `.sync` | File menu after Save On..., and the toolbar; shown for documents on a server ([Sharing and conflicts](sharing-and-conflicts.md#commands-in-the-eclipse-ui)) |

It also contributes the view Document History, which lists the versions of the active editor's document and opens any of them read-only ([Sharing and conflicts](sharing-and-conflicts.md#document-history-view-on-06)).

The File menu also lists the last ten documents a Bindery editor opened or saved, on any engine, after Open From.... See [Moving documents](moving-documents.md) for Save On... and Open From....

## Attachments in your model

To give a class an attachment, such as an image or a PDF, declare an attribute whose type is the `Attachment` data type of the Bindery types package, `BinderyTypesPackage` (`http://www.humanfactor.com/bindery/types/1.0.0`, in `com.humanfactor.emf.bindery.core`). In the `.ecore` file the type is referred to by its platform URI:

```xml
<eStructuralFeatures xsi:type="ecore:EAttribute" name="cover"
    eType="ecore:EDataType platform:/plugin/com.humanfactor.emf.bindery.core/model/types.ecore#//Attachment"/>
<eStructuralFeatures xsi:type="ecore:EAttribute" name="files" unique="false" upperBound="-1"
    eType="ecore:EDataType platform:/plugin/com.humanfactor.emf.bindery.core/model/types.ecore#//Attachment"/>
```

Then list Bindery's GenModel, `platform:/plugin/com.humanfactor.emf.bindery.core/model/types.genmodel`, among your GenModel's used gen packages, so the generated code calls `BinderyTypesPackage` rather than generating the type again. If you create the GenModel with EMF's wizard, choose that GenModel as a referenced generator model; for an existing GenModel, load it with Load Resource... and add its package to the GenModel's used gen packages. The showcase's library GenModel stores the reference as a relative path:

```xml
<usedGenPackages href="../../../plugin/com.humanfactor.emf.bindery.core/model/types.genmodel#//types"/>
```

Your model plug-in then requires `com.humanfactor.emf.bindery.core`. The types package has no edit code of its own, so the edit and editor plug-ins need nothing more. The generated getter returns an `EDocumentAttachment`; [Attachments](attachments.md) shows how to create and read the content.

## See also

- [Getting started in Eclipse](../getting-started/eclipse.md)
- [Attachments](attachments.md)
- [Large models](large-models.md)
- [Moving documents](moving-documents.md)
- Specification: [Edit and editor code generation](../../../docs/spec/01-base-spi.md#edit-and-editor-code-generation)
