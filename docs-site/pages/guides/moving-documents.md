# Moving documents between engines

Save On... (SPI-09) copies an open document to another engine, such as from an XMI file to a Vellum server, and Open From... (SPI-10) opens a document from any configured engine. Because every engine speaks the same API, a generated editor offers both for every document, and your code calls them the same way whatever the source and target are.

## Save On...

`EDocument.saveOn(target, options, monitor)` stores the document on whichever engine owns the target URI's scheme, and returns the document there:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#save-on -->
```java
Map<String, Object> options = new HashMap<>(demoSignIn()); // signs in as the server asks (SH-07)
options.put(EDocument.OPTION_WARNING_HANDLER, EDocumentWarningHandler.CONTINUE_ALL);
EDocument shared = local.saveOn(vellum, options, monitor);
// local is closed now; go on with shared, which lives on the Vellum server.
```

Every engine's `saveOn` hands the work to `EDocumentEngines.saveOn(source, target, options, monitor)`, which you can also call directly. It:

1. Finds the target engine by the URI's scheme. No engine for it fails with [EDOC-104](../reference/errors.md#edoc-104); an engine that doesn't accept the URI fails with [EDOC-102](../reference/errors.md#edoc-102).
2. Asks the warning handler about each feature the copy leaves behind ([EDOC-801](../reference/errors.md#edoc-801), below).
3. Asks about links to other documents, if the target is a shared engine ([EDOC-804](../reference/errors.md#edoc-804), below).
4. Copies the root element and calls the target engine's New with it, passing your options plus `EDocumentAttachments.OPTION_CONTENT_SOURCE` set to the original's attachments, so the target stores the content of every attachment value (FS-04, SH-05).
5. Closes the original, discarding its changes, which the target now has. The original's stored document is left as it was.

What happens to the original:

| Outcome | The original |
| --- | --- |
| Save On... succeeds | Closed, its stored document unchanged. Go on with the returned document, as after Save As...; a generated editor does this through `EDocumentEditor.setDocument`. |
| Save On... fails | Still open, with its changes |
| The copy is made, but the original can't close | Still open; Save On... still returns the target. Check `isOpen()`. |

The target is created by its engine's New, with that engine's rules. For example, Save On... to an XMI URI writes a partitioned document when the content type registers partition boundaries, and `XmiDocumentEngine.OPTION_PARTITIONED` set to `false` writes one file; `XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS` writes attachment content into the file. On a shared target, pass `EDocument.OPTION_CREDENTIAL_PROVIDER` for the sign-in (SH-07). If something is already stored at the target URI, New asks first ([EDOC-103](../reference/errors.md#edoc-103)).

To copy within one engine, use Save As.... A shared engine's Save As... stays on the document's own server or repository: Vellum, EMFStore and CDO fail Save As... to another one with EDOC-102, because that is Save On....

## What a copy leaves behind (EDOC-801)

Save On... copies the model and the attachments' content only. `EDocument.getFeatures()` returns what else the document holds, as `EDocumentFeature` values. So far there is one, `VERSION_HISTORY`, which a shared Vellum or EMFStore document and every CDO document report: the copy starts its own history, and the old one stays with the original whichever engine you move to.

Before copying, Save On... asks the warning handler about each feature, with EDOC-801: "XMI can't keep the version history of Orders." Continue goes ahead; Cancel, or no handler at all, fails Save On... with EDOC-801 and leaves the original as it was.

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#save-on-feature -->
```java
EDocumentWarningHandler askUser = warning -> {
    // EDOC-801: "XMI can't keep the version history of history-..."
    asked.add(warning.getMessage());
    return EDocumentWarningHandler.Decision.CONTINUE;
};
EDocument copy = onCdo.saveOn(target, Map.of(EDocument.OPTION_WARNING_HANDLER, askUser), monitor);
```

`EDocumentWarningHandler.CONTINUE_ALL` answers Continue to every warning, for batch jobs that have already decided. In an Eclipse application, the warning dialog names the button that goes on.

## Links to other documents (EDOC-804)

If the document links to elements of other documents, such as an order that refers to a product in another file, those links would break on a server that doesn't hold the other documents. So storing it on CDO, Vellum or EMFStore asks first, with [EDOC-804](../reference/errors.md#edoc-804): "Orders links to 2 documents outside shop." New, Save As... and Share ask too, and so does a Save, Commit or Sync after you add such a link (DIR-05).

| Answer | What happens |
| --- | --- |
| Add Documents (`ADD`), on CDO and EMFStore | Copies of the linked documents are stored together with the document, with their attachments, and the links lead to the copies. The originals stay as they were. |
| Save Without Links (`LEAVE_OUT`) | The document is stored without those links |
| Cancel (`CANCEL`) | The action fails with EDOC-804, and nothing is stored |

In Eclipse a dialog lists the documents. In your own code, pass an `EDocumentLinkHandler`:

```java
EDocumentLinkHandler addAll = (question, documents) ->
        documents.stream().allMatch(EDocumentLinkHandler.LinkedDocument::canBeAdded)
                ? EDocumentLinkHandler.Decision.ADD
                : EDocumentLinkHandler.Decision.CANCEL;
options.put(EDocumentLinkHandler.OPTION_LINK_HANDLER, addAll);
```

Without a link handler, the warning handler is asked, and Continue leaves the links out. **A script with neither stops with EDOC-804** where it used to lose or break the links without saying so.

Copies keep their places relative to the document: `../shared/Products.library` goes to `/shared/Products` beside `/sales/Orders`, or to `Products (2)` if that name is taken. A document that can't be added, such as a missing file or a partitioned document that isn't open, is listed with the reason, and links to it are left out.

## When Save On... fails (EDOC-802)

A failure reports the target engine's own error, such as EDOC-103 for an existing document the user chose not to replace, [EDOC-404](../reference/errors.md#edoc-404) when the target can't store an attachment's content, or EDOC-601 when its server can't be reached. If the target engine stops with an unexpected runtime exception, Save On... reports [EDOC-802](../reference/errors.md#edoc-802), "Orders could not be moved to CDO: ...", with the exception as its cause. In every case the original stays open and unchanged, so the user can retry.

## Open From...

`EDocumentEngines.open(uri, options, monitor)` opens a document on whichever engine owns the URI (SPI-10). That is all Open From... needs in code; the difference from Open is in the UI, where Open From... offers every configured engine's namespace instead of only the local one.

In `com.humanfactor.emf.bindery.ui`, `EDocumentActions.openFrom(monitor)` asks the `EDocumentLocationChooser` for a URI on any engine and opens it, returning `null` if the user cancels. The Open From... command (`com.humanfactor.emf.bindery.ui.openFrom`) then opens the editor registered for the document's content type (SPI-08) with the extension point `com.humanfactor.emf.bindery.ui.editors`; if none is registered, it closes the document again and says so. A document that is already open is returned as it is ([EDOC-105](../reference/errors.md#edoc-105)).

Save On... (`com.humanfactor.emf.bindery.ui.saveOn`) and Open From... sit in the File menu, after Save As... and after Open, and in the main toolbar. `EDocumentActions.saveOn(document, monitor)` offers every engine except the document's own.

## Registry events

`EDocumentEngines.addListener` takes an `EDocumentEnginesListener`. For a Save On... through the registry, it hears `created` for the target and `closed` for the original; for Open From..., `opened` (SPI-11).

## In the browser

The browser API has the same Save On..., through `EDocumentEngines.saveOn(document, uri, options)` or `document.saveOn(uri, options, targetEngine)`, with one difference: the original stays open, unchanged, and the copy opens as its own document. A Vellum document asks through `confirm` before leaving its version history behind (EDOC-801). See [Bindery in the browser](../browser/index.md).

The rules are in [01-base-spi.md](../../../docs/spec/01-base-spi.md) (SPI-09, SPI-10, SPI-11) and [03-errors.md](../../../docs/spec/03-errors.md), Moving between engines.
