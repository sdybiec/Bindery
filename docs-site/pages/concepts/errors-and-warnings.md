# Errors and warnings

Every engine reports failures with the same catalog of codes (SPI-07), so your application handles a missing document, a lost connection or a conflict the same way on every engine. The [error reference](../reference/errors.md) lists every code.

## Three severities

| Severity | What happens | Example |
| --- | --- | --- |
| Error | The action stops, and throws `EDocumentException`. | [EDOC-101 Not found](../reference/errors.md#edoc-101) |
| Warning | The action asks first. It goes on if the warning handler answers Continue, and otherwise stops, changes nothing, and fails with the warning's code. | [EDOC-103 Already exists](../reference/errors.md#edoc-103) |
| Info | Only reports; nothing stops. | [EDOC-105 Already open](../reference/errors.md#edoc-105) |

## Handling errors

An `EDocumentException` carries an `EDocumentDiagnostic`, an EMF `Diagnostic` with everything about the failure:

| Method | Gives |
| --- | --- |
| `getError()` | The `EDocumentError` constant, such as `NOT_FOUND`; `getError().getCode()` is `"EDOC-101"` |
| `getError().isRetryable()` | Whether trying again can succeed although nothing changes in the document, for a Try Again button: true for EDOC-601, EDOC-603, EDOC-703 and EDOC-707. After EDOC-703 from Commit, Sync instead. |
| `getMessage()` | The message, filled in and following the message voice rules, such as "Orders was not found." |
| `getRecovery()` | What the user can do, such as "Choose another document" |
| `getURI()` | The document's full URI |
| `getEngineId()` | The engine: `xmi`, `vellum`, `emfstore` or `cdo` |
| `getException()` | The engine's own exception, if there was one |
| `getValues()` | The values that filled the message's placeholders |

Switch on the code, not on the message text, which may be translated:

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

The engine's own exception never becomes the message; it travels as the cause, for logs and the Details section of a dialog.

In an Eclipse UI, `com.humanfactor.emf.bindery.ui`'s dialogs show an `EDocumentException` for you, with the message, buttons named for the recovery, and the URI, code and cause under Details. For a conflict (EDOC-701, EDOC-702) or a duplicate key (EDOC-708) the dialog offers Resolve... ([Sharing and conflicts](../guides/sharing-and-conflicts.md)).

## Answering warnings

A warning is a question partway through an action, such as "A document already exists at Orders" during New, or "Orders uses version 2 of its metamodel. The current version is 3" during Open. Pass an `EDocumentWarningHandler` with the action's options, and the engine calls it before it changes anything:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#warnings -->
```java
EDocumentWarningHandler replaceExisting = warning -> {
    asked.add(warning.getError().getCode()); // EDOC-103 Already exists
    return warning.getError() == EDocumentError.ALREADY_EXISTS
            ? EDocumentWarningHandler.Decision.CONTINUE
            : EDocumentWarningHandler.Decision.CANCEL;
};
Library library = LibraryFactory.eINSTANCE.createLibrary();
EDocument document = EDocumentEngines.getDefault().create(uri, library,
        Map.of(EDocument.OPTION_WARNING_HANDLER, replaceExisting), monitor);
```

Without a handler, every warning cancels, so an action never does something the user wasn't asked about. `EDocumentWarningHandler.CONTINUE_ALL` and `CANCEL_ALL` are ready-made handlers for tests and batch jobs. The UI's warning dialog is a handler too, whose button names the action, such as Replace for EDOC-103 or Upgrade for EDOC-202.

The warnings engines ask:

| Code | Asked during | Continue means |
| --- | --- | --- |
| [EDOC-103 Already exists](../reference/errors.md#edoc-103) | Actions that would replace a document, such as New, Save As... and, on Vellum, Checkout and Share | Replace the existing document |
| [EDOC-112 Open in another window](../reference/errors.md#edoc-112) | Open on EMFStore in the browser, when another tab has the project open | Open the document read-only, as the server has it |
| [EDOC-202 Upgrade needed](../reference/errors.md#edoc-202) | Open | Upgrade the document with Cambium |
| [EDOC-206 Changes not carried](../reference/errors.md#edoc-206) | Open on Vellum, after the project was upgraded on the server | Open the local copy read-only, with the changes that couldn't be carried to the new version |
| [EDOC-303 Unresolved references](../reference/errors.md#edoc-303) | Open | Open with the references unresolved |
| [EDOC-403 Changed elsewhere](../reference/errors.md#edoc-403) | Save on XMI | Overwrite the changes made on disk |
| [EDOC-407 Other unsaved changes](../reference/errors.md#edoc-407) | Save, Update, Sync, Share and Discard on EMFStore, when other open documents of the project have unsaved changes that go with them | Save or discard those changes too |
| [EDOC-801 Feature not carried](../reference/errors.md#edoc-801) | Save On... | Copy without the feature, such as the version history |
| [EDOC-804 Linked documents](../reference/errors.md#edoc-804) | Actions that store a document on CDO, Vellum or EMFStore | Leave out the links to documents outside the project. A [link handler](../guides/moving-documents.md#links-to-other-documents-edoc-804) can also add those documents, on CDO and EMFStore |

[EDOC-702 Merge needed](../reference/errors.md#edoc-702) is a warning in the catalog, but no handler answers it: an Update or Sync that conflicts stops, leaves the local copy as it was, and lists the conflicts for the user to resolve ([Sharing and conflicts](../guides/sharing-and-conflicts.md)).

## Messages

Messages follow the catalog's message voice: they say what happened, to which document, by its display name, in at most two sentences, and leave the fix to the buttons. No exception names, no "Oops," no blame. If you write your own messages around Bindery's, the [rules](../../../docs/spec/03-errors.md#message-voice) are short and worth following.

`EDocumentMessages` fills message templates, including plurals such as `{count:reference/references}`, the same way in Java and in the browser packages.
