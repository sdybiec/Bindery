# Working with documents

## 8. Handle large models and attachments

### Partitioned documents with Tessera

Bindery's XMI engine recognizes a partition descriptor and opens the whole logical document through it (FS-03). For the showcase, `Large.library` has 2,000 books, split on the `Library.books` containment boundary. Open the descriptor, not an internal partition file.

| Filesystem artifact | Purpose |
| --- | --- |
| **`Large.library`** | Entry point; content type, partition folder and root partition ID. |
| **`Large.library.partitions/`** | Tessera partition files, indexes and journal; keep with the descriptor. |
| **`Classics.library`** | Small unpartitioned model in a single XMI file. |
| **`Classics.library.attachments/`** | Sibling content store; one file per digest. |

- **Make a partitioned copy:** Save As... uses the boundaries registered for the content type. Save preserves the format in which the document was opened.
- **Constrain memory:** `XmiDocumentEngine.OPTION_EVICTION_BUDGET` caps loaded saved partitions; unsaved or held partitions may exceed it. `OPTION_UNDO_PARTITIONS` limits the partitions retained for undo. Undo history may shorten; EDOC-307 means retry a change against a live element.
- **Exchange carefully:** Save As... with `OPTION_PARTITIONED` set to `false` materializes the whole model in one file. External references into old partition files are not rewritten automatically (EDOC-303).

More: [Large models](../guides/large-models.md).

### Attachments are model attributes, not loose editor files

`EDocumentAttachment` holds the SHA-256 digest, size, media type and optional file name (FS-04, SH-05). Content is stored separately: XMI in a sibling `.attachments` folder, Vellum as blobs referenced by `File` nodes, EMFStore through the project's file transfer, and CDO as binary resources in a hidden folder. Identical content is deduplicated in the relevant store.

Save writes new content before saving the model. Keep sibling folders with local files. Removing unused attachments is explicit (the Remove Unused Attachments command, or `removeUnused()`), works only on a clean, writable document, and clears Undo. XMI deletes unused files; Vellum removes unused `File` nodes as a change the next Commit sends (history can still retain the blobs). CDO and EMFStore do not offer this operation.

More: [Attachments](../guides/attachments.md).

## 9. Open older models safely

Bindery identifies the metamodel by its versioned EPackage namespace URI. Cambium supplies registered migration steps (SPI-05). What happens next depends on where the original document is stored.

| When Open finds an older content type | What happens |
| --- | --- |
| **XMI (plain or partitioned)** | EDOC-202 asks before migration. Upgrade creates an in-memory upgraded document; Save writes the new version. Cancel leaves the original alone. |
| **Online CDO** | Cambium upgrades a copy in memory and replaces the transaction's objects; Save commits the upgrade. Rollback or discard leaves server state unchanged. |
| **Vellum** | Shows an upgraded read-only copy. A repository operator must migrate the project server-side; clients cannot commit a changed metamodel. |
| **EMFStore** | With the optional migrator, an operator upgrades stored projects and history. Clients with the migrator upgrade local copies before the workspace starts. An unupgraded server is viewed through a read-only upgraded copy. |
| **CDO offline / browser** | CDO offline does not upgrade (EDOC-109); open online. The browser does not execute Cambium migrations; old XMI can be opened read-only at its own version where supported. |

### Recommended upgrade workflow

1. **Protect the original.** Back up the model and sidecars, or use repository backup procedures. Have the target metamodel and Cambium steps registered.
2. **Open and inspect.** Read the EDOC-202 version information. On XMI or online CDO, accept Upgrade only when ready, or reopen read-only to inspect without changing the original.
3. **Validate before persisting.** Review the model and its cross-document links. Save As... can write a new document if you want to preserve the old version. Save commits the new version in place where supported.

For partitioned XMI, eligible Cambium steps run partition by partition; steps requiring the whole model use more memory. The first upgrade save retains an old partition-folder backup. Repartitioning or CDO upgrades can change object addresses and IDs: inspect external references. EDOC-203 reports migration failure; EDOC-204 means the application is older than the document.

More: [Upgrading documents](../guides/upgrading.md); [Upgrade stored documents](../operate/upgrades.md), for operators.
