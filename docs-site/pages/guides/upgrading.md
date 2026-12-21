# Upgrading documents

When your metamodel moves to a new version, documents saved with the old one still have to open. Bindery upgrades them with [Cambium](https://github.com/sdybiec/EMF-Model-Evolution) (SPI-05): Open notices the older version, asks first, and has Cambium upgrade the model. Where the upgrade is written back depends on the engine: XMI and CDO write it from the client on the next Save, while Vellum and EMFStore projects are migrated on the server by an operator.

## How Open decides

A document's content type is its root package's nsURI, version included (SPI-08), such as `http://www.example.com/library/1.1.0`. A Cambium upgrade therefore changes the content type.

| Stored version | Open |
| --- | --- |
| Current | Opens as usual |
| Older, and an upgrader knows the way | Asks the warning handler ([EDOC-202](../reference/errors.md#edoc-202)), then upgrades in memory |
| Newer than every version Cambium knows | Fails with [EDOC-204](../reference/errors.md#edoc-204) |
| A metamodel that isn't installed | Fails with [EDOC-201](../reference/errors.md#edoc-201) |

EDOC-202 is a warning: "Orders uses version 1.0.0 of its metamodel. The current version is 1.1.0." `{from}` and `{to}` are the version segments of the two nsURIs. Continue has Cambium upgrade the document as it loads, reporting progress to Open's monitor. Cancel, or no warning handler, fails Open with EDOC-202 before Cambium runs; cancelling the upgrade's progress monitor counts as declining too. If Cambium fails, Open fails with [EDOC-203](../reference/errors.md#edoc-203), and `{detail}` carries Cambium's reason, ending with the step that failed.

```java
Map<String, Object> options = Map.of(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning ->
        askUser(warning.getMessage()) ? EDocumentWarningHandler.Decision.CONTINUE
                : EDocumentWarningHandler.Decision.CANCEL);
EDocument document = EDocumentEngines.getDefault().open(uri, options, monitor);
```

`askUser` stands for your own prompt. A generated editor's dialog names the button Upgrade.

## Opening an upgraded copy read-only

EDOC-202's other recovery is to open the document again with `EDocument.OPTION_READ_ONLY` set to `true`. The document is then upgraded in memory without asking, so the user can see it in the current version, and it is never written over the original: `isReadOnly()` is true and Save fails with [EDOC-402](../reference/errors.md#edoc-402). Save As... writes the upgraded model to a new document, which is not read-only.

## `isUpgradeNeeded()`

`EDocument.isUpgradeNeeded()` is true while the stored document is still at the older version and the model in memory is upgraded. Editors show the Upgrade needed overlay while it is.

- After an Open that upgraded the document, it stays true until Save, Save As..., or Close with `SAVE` writes the new version. The upgraded document also reports `isSaveNeeded()`, because changes no command made are marked with `markSaveNeeded()` (SPI-06).
- For a document opened read-only, it stays true as long as the document is open, since Save can't write it; `isSaveNeeded()` is false.
- Engines that never upgrade on Open report false.

## Per engine

| Engine | Where the upgrade happens | What Save does |
| --- | --- | --- |
| XMI | In the client, as Open reads the file | Writes the document at the new version |
| CDO | In the client: Cambium upgrades an XMI copy, and the upgraded objects replace the old ones in the document's transaction | Commits the upgrade. Rollback, or Close with Discard, rolls it back, and `isUpgradeNeeded()` is false again. |
| Vellum | On the server, by an operator | Nothing: the client shows an upgraded copy, read-only |
| EMFStore | On the server, by an operator, with the migrator Bindery contributes | Nothing: the client shows an upgraded copy, read-only |

**XMI.** The engine asks the upgraders in `XmiUpgrading`: one for each Cambium evolution in Cambium's global registry, plus any you add with `XmiUpgrading.getDefault().register(upgrader)`. A file the document references that needs an upgrade is upgraded in memory without asking, and stays read-only. A partitioned document is upgraded one partition at a time when Cambium's out-of-core driver accepts every step, so memory follows the largest partition, and whole otherwise; in both cases Open leaves the descriptor and partition folder as they were, and the first Save writes the new version and keeps the old folder as a backup. See [Files (XMI)](xmi.md) and [Large models](large-models.md).

**CDO.** The repository keeps every version's package. The upgraded objects have new object IDs, so references from other documents into the old ones report [EDOC-303](../reference/errors.md#edoc-303). Read-only shows the upgraded objects without replacing anything, and Save As... commits them to a new document. Offline mode doesn't upgrade: an older document fails Open offline with [EDOC-109](../reference/errors.md#edoc-109), so open it online.

**Vellum and EMFStore.** A client can't commit an upgraded model: Vellum's server refuses a commit from a different metamodel than the project records, and EMFStore would send the whole upgrade as change operations. So until an operator migrates the project on the server, Open asks first (EDOC-202, unless the document opens read-only), then shows an upgraded copy, read-only, with `isUpgradeNeeded()` true. Update shows newer versions, upgraded in turn. To work in the new version before the server is migrated, Save As... to a new project on the same server: it stores the upgraded copy there at the current version, and the document then shows that project. Both engines use the XMI engine's upgraders (`XmiUpgrading`); `EmfStoreDocumentEngine` also takes others in its constructor. EMFStore keeps a local copy that was there before, with its uncommitted changes; Vellum keeps none for the upgraded copy.

Migrating Vellum and EMFStore projects on the server is an operator's task: see [Upgrade stored documents](../operate/upgrades.md).

## Not yet supported

- **The browser** doesn't upgrade. A document older than the registered package's version fails to open with EDOC-202; with the `readOnly` option it opens read-only at its own version instead. See [Bindery in the browser](../browser/index.md).
- **CDO offline mode** doesn't upgrade (EDOC-109, above).

The rules are in [01-base-spi.md](../../../docs/spec/01-base-spi.md) (SPI-05) and in each engine's Upgrading section of [02-engines.md](../../../docs/spec/02-engines.md).
