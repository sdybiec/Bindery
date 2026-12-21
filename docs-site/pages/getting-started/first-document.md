# Your first document

This page creates, opens, edits, saves and closes a document. The code comes from `GuideTourTest` in the showcase's tests, which runs it on every build, against the showcase's Library model: a generated EMF model of libraries, books and authors.

## Find the engines

`EDocumentEngines.getDefault()` is the registry of engines. In an Eclipse application, each engine registers itself for its URI schemes through the `com.humanfactor.emf.bindery.core.engines` extension point, so the XMI engine owns `file:` and `platform:` addresses as soon as its bundle is installed. The scheme of a document's URI picks its engine ([Document addresses](../concepts/addresses.md)).

Outside OSGi, as in plain Java tests, create your own registry and register engines on it with `EDocumentEngines.register(engine, schemes...)`.

## Create a document

New takes the URI to create and the root element, and stores the document at once:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#create -->
```java
Library library = LibraryFactory.eINSTANCE.createLibrary();
library.setName("Orders");

EDocumentEngines engines = EDocumentEngines.getDefault();
EDocument document = engines.create(uri, library, Map.of(), monitor);
```

`uri` here is a file URI, such as `URI.createFileURI("/home/me/orders.library")`, so the XMI engine writes it. Give a `vellum:`, `emfstore:` or `cdo:` URI and the same call creates the document on that server instead.

Every action takes an options map and an EMF `Monitor` for progress and cancellation. `Map.of()` takes every default; [Options](../reference/options.md) lists the rest.

## Open, edit, save and close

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

A few things to notice:

- **The root.** `getRoot()` is the document's root element, held by its root resource (SPI-04). You don't handle resources yourself, even when an engine splits a large document across several.
- **Commands.** Every document has an EMF editing domain whose command stack is an `EDocumentCommandStack` (SPI-06). Changes made through commands can be undone, and they make `isSaveNeeded()` true. An EMF editor's own actions already work this way.
- **Close.** `close` says what to do with unsaved changes: `UnsavedChanges.SAVE` or `UnsavedChanges.DISCARD`. Close never discards changes you didn't ask it to. What "saved" means depends on the engine: on Vellum and EMFStore, Save keeps the changes on this computer and Commit sends them to the server ([Actions](../concepts/actions.md)).

## When something goes wrong

Every action reports a failure as an `EDocumentException` carrying a code from the [error catalog](../reference/errors.md):

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#errors -->
```java
try {
    EDocument document = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
    document.close(UnsavedChanges.DISCARD, Map.of(), monitor);
} catch (EDocumentException e) {
    EDocumentDiagnostic diagnostic = e.getDiagnostic();
    switch (e.getError()) {
    case NOT_FOUND -> show.accept(diagnostic.getMessage()); // "missing was not found."
    case UNREADABLE -> show.accept(diagnostic.getMessage() + " " + diagnostic.getRecovery());
    default -> throw e;
    }
}
```

[Errors and warnings](../concepts/errors-and-warnings.md) covers warnings too: the questions an action asks partway through, such as whether to replace a document that already exists.

## Next

- [Actions](../concepts/actions.md): what New, Open, Save, Save As..., Close, Save On... and Open From... do on each engine.
- [Generated editors](../guides/generated-editors.md): get a document editor for your model without writing this code at all.
- [Attachments](../guides/attachments.md): store images and files with a document.
