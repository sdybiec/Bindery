# Engines

## Filesystem engine (XML/XMI)

The filesystem engine stores each document as XMI files on disk. It is the default engine and the only one every installation must provide.

| ID | Requirement |
| --- | --- |
| FS-01 | Uses EMF's native XML/XMI serialization. |
| FS-02 | Is the default engine and is always available. |
| FS-03 | Supports partitioning with Tessera, so large models can be split across files for better scalability. |
| FS-04 | Lets users attach unstructured data, such as blobs and images, to documents. |

The namespace (SPI-01) is the file system's own directory tree, and document URIs use the `file:` or `platform:/resource` schemes.

### Upgrading (SPI-05)

- **Upgraders.** The engine asks the Cambium upgraders in `XmiUpgrading`: one `EModelEvolutionModelUpgrader` for each evolution in Cambium's global registry, which in Eclipse Cambium fills from its `emodel_evolution` and `emodel_migrator` extension points, plus any registered with `XmiUpgrading.register`.
- **Asking first.** Before loading, Open reads the document's content type (SPI-08): the root element's namespace, from the first lines of a plain file, or the content type a partition descriptor records. If an upgrader's `needsUpgrade` says it is older, Open asks the warning handler (EDOC-202, with `{from}` and `{to}` as the version segments of the two nsURIs). Cancel fails Open with EDOC-202 before Cambium runs. Continue has Cambium upgrade the document in memory as it loads, reporting progress to Open's monitor.
- **Opening read-only.** EDOC-202's other recovery is Open again with `EDocument.OPTION_READ_ONLY`. The document is upgraded in memory without asking, so the generated editor shows it, and it is never written over the original. Save As... writes the upgraded version to a new document, which is not read-only.
- **After an upgrade.** Open writes nothing. The upgraded document needs a save (`isSaveNeeded()` is true) until Save, Save As..., or Close with SAVE writes it at the new version.
- **Referenced documents.** A file the document references that needs an upgrade is upgraded in memory without asking, because it is not the document being opened. It is read-only in the document's editing domain and is never written: it belongs to another document, which is upgraded when it is opened itself.
- **Newer versions (EDOC-204).** The engine asks each upgrader's `classify`. A content type Cambium classifies as `NEWER`, newer than any version its evolution knows, fails Open with EDOC-204, with `{version}` the content type's version segment; `UNKNOWN` is not Cambium's to judge, and loading reports a metamodel that isn't installed (EDOC-201).
- **Failures.** If Cambium fails, Open fails with EDOC-203, and `{detail}` carries Cambium's reason, which ends with the step that failed, such as `(step 1.0.0 -> 1.1.0, com.acme.MigratorV1_0_0)`. A model that fails Cambium's validation after the upgrade gives the number of problems instead. Cancelling the upgrade's progress monitor fails Open with EDOC-202, as declining at the question does.
- **References to other documents.** Cambium upgrades a document's XMI stream under the document's own URI, and writes each reference it cannot resolve inside the document back as it read it, translated to the new version. An upgraded document therefore keeps its references to other documents. A partitioned document is upgraded under a name beside its new folder, so its relative references resolve from there too.
- **Logging.** Cambium logs through the SLF4J API, which the target platform provides without a provider. Bindery leaves the choice of provider to the application or Eclipse product; without one, SLF4J prints one warning and drops Cambium's messages. Nothing a user needs is only logged: every failure reaches the caller as an EDOC code.

### Partitioning (FS-03)

A partitioned document is stored as a descriptor file and a folder of partitions beside it:

- **Descriptor.** The descriptor file is the document. Its URI is the document URI, and it is what the namespace lists and what New, Open, Save As..., and Close act on. It is a small XMI file whose root element, in the namespace `http://www.humanfactor.com/bindery/partitioned/1.0.0`, records the document's content type (SPI-08), the partition folder relative to the descriptor, and the ID of the root partition. The descriptor needs no particular file extension: it keeps the name the document was given.
- **Recognizing a descriptor.** Open reads the root element's namespace from the first lines of the file, as EMF's `RootXMLContentHandlerImpl` does, and opens the file as a partitioned document when it is the descriptor namespace, and as plain XMI otherwise.
- **Partition folder.** A document `Orders.library` keeps its partitions in the sibling folder `Orders.library.partitions/`, named after the whole file name so that `Orders.library` and `Orders.xmi` never share one. Tessera lays the folder out as it does any base folder (`partitions/{id}.xmi` and its index files). The namespace does not list partition folders.
- **Boundaries.** Where a model splits is set per content type. A content type registers its partition boundaries, the containment references Tessera fragments on, through the `partitioning` extension point of `com.humanfactor.bindery.engine.xmi`. A content type without boundaries is never partitioned. Each boundary reference must be generated with `containmentProxies="true"`.
- **When a document is partitioned.** New and Save As... write a partitioned document when the content type has registered boundaries, and a plain XMI document when it has none or the option `XmiDocumentEngine.OPTION_PARTITIONED` is `false`. Open never rewrites a plain XMI document as partitioned, and Save keeps a document in the form it was opened in. Save As... is therefore how a plain document of a partitionable content type becomes partitioned, and Save On... to an XMI URI partitions too, because it creates the target with New.
- **Save As....** Copies the partition folder as last saved to the new document's folder, then writes the unsaved changes there and writes the new descriptor. The original descriptor and folder are left as they were.
- **Unpartitioning.** Save As... and Save On... with `OPTION_PARTITIONED` set to `false` write the whole model to one XMI file. Save As... loads every partition, so it needs memory for the whole model; the open document then follows the new file with the same objects and command history, and the original descriptor and folder are left as they were.
- **References from other documents.** Partitioning or unpartitioning moves objects to other files, and Bindery cannot find the documents that refer to them. Their references into the old files are not rewritten and report EDOC-303 when those documents open.
- **Upgrading (SPI-05).** A partitioned document that needs a Cambium upgrade is upgraded after the user agrees (EDOC-202), one partition at a time when Cambium allows it, and whole otherwise. Either way, Open leaves the document's descriptor and folder as they were.
  - *One partition at a time.* If the upgrader is a Cambium evolution and Cambium's out-of-core driver (`PartitionedMigrationDriver`, in `com.humanfactor.emf.emodel.partitioning`) accepts every step from the document's version to the newest, Open copies the partition folder to `Orders.library.partitions.upgrading/`, and the driver upgrades the copy there, so memory follows the largest partition, not the whole model. The driver accepts steps that declare `@MigrationLocality` L0 or L1. It refuses steps that declare L2 or L3, and steps that declare nothing, unless the application has called `XmiUpgrading.setUndeclaredSteps` with L0 or L1 for that evolution's newest content type. The partitions keep their files and their objects keep their IDs, so references from other documents into them still resolve. A failure fails Open (EDOC-203, or EDOC-202 if cancelled) and deletes the copy. The first Save writes the edits made since Open into the upgrade folder and rewrites the descriptor with the new content type and that folder; Close without saving deletes the upgrade folder.
  - *Whole.* Otherwise Open loads every partition at the old version, with the old version's packages from Cambium, and Cambium upgrades the whole model in memory, so it needs memory for the whole model, as upgrading a plain document does. Open writes nothing. The first Save partitions the model again under the new version's boundaries into `Orders.library.partitions.upgrading/` and rewrites the descriptor with the new content type and that folder. Re-partitioning gives partitions new IDs, so references from other documents into the old partitions report EDOC-303.
  - *After the first Save.* Up to the rewritten descriptor, a failure leaves the original document intact. Then the old folder is renamed as a backup named after the old version, `Orders.library.partitions.1.0.0/` (with `-2` and so on if that is taken), the new folder takes the usual name, and the descriptor is rewritten again. If a rename fails, the document stays valid in the folder its descriptor names. Bindery does not delete backups; removing them is the user's choice. The namespace hides the upgrade folder, the driver's work folder and backups as it hides partition folders. Save As... of an upgraded document writes the new version to the new document and leaves the original descriptor and folder as they were.
  - Bindery does not upgrade each partition as Tessera loads it, because that leaves partitions of several versions on disk, and a document has one content type (SPI-08).
- **Editing.** Every command the editing domain's command stack executes, undoes, or redoes runs inside one Tessera operation (`manager.operation()`), so Tessera maintains the partitions at the end of each.
- **Errors.** A missing partition file is EDOC-304. A partition that changed on disk after the document read it is EDOC-403, whether Bindery finds the change before saving or Tessera reports it with a `ConflictException` while saving. Tessera cannot overwrite a conflicting partition, so a conflict Tessera reports cancels the save.
- **Close** releases the model from Tessera, after saving if asked to.
- **Tessera.** Bindery uses Tessera 2.0 as the OSGi bundle `com.humanfactor.emf.partitioning`, which the target platform takes from Maven Central (`com.humanfactor.emf:partitioning`, pinned to 2.0.0). Bundles require it with the range `[2.0.0,3.0.0)`.

### Attachments (FS-04)

An attachment is a named piece of unstructured data, such as an image, a PDF, or a binary blob, stored with a document and kept out of its model. The model refers to an attachment by its name, in an ordinary string attribute; Bindery neither reads nor rewrites those references.

**API.** `EDocument.getAttachments()` returns the document's `EDocumentAttachments`. Shared engines offer the same API (SH-05), so code that uses attachments works with any engine.

- `getNames()` lists the attachments, in name order, including changes not yet saved.
- `contains(name)`, `getMediaType(name)` and `getSize(name)` describe one.
- `read(name)` returns its content as an `InputStream`: the saved content, or the content written since the last Save.
- `write(name, mediaType, content)` adds an attachment or replaces one, reading `content` to the end. With no media type, Bindery guesses one from the name's extension, or uses `application/octet-stream`.
- `remove(name)` removes one.

**Names.** A name is 1 to 255 characters and may not contain `/ \ : * ? " < > |` or control characters, start with a dot or a space, end with a dot or a space, or be `.` or `..`, so it is a valid file name on every platform. Names are unique ignoring case: `Logo.png` replaces `logo.png`. A name that breaks these rules is an `IllegalArgumentException`, a programming error rather than an EDOC code.

**Unsaved changes.** `write` and `remove` are unsaved changes: they make `isSaveNeeded()` true, Save writes them, and Close with Discard drops them. They are not commands, so Undo doesn't reverse them. `write` copies the content to a scratch file at once, so the caller's stream can close and large attachments never sit in memory. On a read-only document (`OPTION_READ_ONLY`), attachments can be read, and `write` and `remove` fail with EDOC-402.

**Storage.** A document `Orders.library` keeps its attachments in the sibling folder `Orders.library.attachments/`, one file per attachment under its name, beside a manifest `.manifest.xmi` that records each attachment's name and media type. The folder exists only while the document has attachments. The namespace does not list it. A partitioned document uses the same folder, beside its partition folder, so partitioning, unpartitioning and upgrades (SPI-05) leave attachments where they are.

**Open.** Open reads the manifest. An attachment the manifest names whose file is gone asks the warning handler (EDOC-305), once for each missing attachment. Continue opens the document without it, and the next Save drops it from the manifest; Cancel fails Open. A file in the folder that the manifest doesn't name is not an attachment, and Bindery leaves it alone.

**Save.**
1. Each new or replaced attachment is written to a temporary file in the folder. If one fails, Save fails with EDOC-404 for that attachment, deletes the temporary files, and leaves everything on disk as it was.
2. The model is saved as usual.
3. Each temporary file is renamed over the attachment it replaces, removed attachments are deleted, and the manifest is rewritten. If a step fails, Save fails with EDOC-404 for that attachment, and the document still needs a save.

Bindery writes the attachments it holds and does not detect an attachment changed on disk by another program.

**Save As....** Copies the attachment folder as last saved to the new document's folder, then saves the unsaved changes there, as above. The original's attachments are left as they were.

**Save On... (SPI-09).** The target engine stores each attachment through its own `EDocumentAttachments`. An attachment it cannot store fails Save On... with EDOC-404 on the target, and the original is unchanged.

## Shared engine features

All sharable engines (Vellum, EMFStore, and CDO) meet the requirements below in addition to the base SPI.

| ID | Requirement |
| --- | --- |
| SH-01 | Lets several users share and synchronize documents. |
| SH-02 | Detects and handles conflicting changes. |
| SH-03 | Provides a client library for reaching its shared document services. |
| SH-04 | Extends the SPI-01 namespace to hold blobs and document metadata alongside model instances. |
| SH-05 | Lets users attach unstructured data, such as blobs and images, to documents. |
| SH-06 | Supports near real-time collaboration while connected. |

Offline and online engines differ mainly in how they meet SH-02 and SH-06. Vellum and EMFStore merge conflicts after the fact and collaborate in near real time only while online. CDO prevents conflicts at commit time and pushes changes to every connected user.

## Offline sharable engines (Vellum, EMFStore)

An offline sharable engine lets users keep working while disconnected and reconcile their changes later. There are two: Vellum and EMFStore. Each extends the base SPI and the shared features with the requirements below.

| ID | Requirement |
| --- | --- |
| OFF-01 | Adds actions beyond NOSSC: Checkout, Share, Commit, Update, and Sync. |
| OFF-02 | Detects conflicts, helps users resolve them, and merges changes. |
| OFF-03 | Organizes documents into workspaces and projects. |
| OFF-04 | Authenticates users and controls their access to documents. |
| OFF-05 | Keeps every document's version history. |
| OFF-06 | Provides a client library for building offline-first rich clients and thin clients. |
| OFF-07 | Handles large models with its own mechanism rather than Tessera. Vellum's is defined in [EMFStore-NG](https://github.com/sdybiec/EMFStore-NG); EMFStore's is to be decided. |

### Extended actions

| Action | What it does |
| --- | --- |
| Checkout | Copies a shared document into the local workspace |
| Share | Publishes a local document to the server for the first time |
| Commit | Sends local changes to the server as a new version |
| Update | Brings the server's newer changes into the local copy |
| Sync | Runs Update, then Commit |

The action descriptions above are a first pass and should be checked against Vellum's actual behavior.

## Online sharable engine (CDO)

An online sharable engine assumes a reliable connection to its server and gives ACID-like transactions. It extends the base SPI and the shared features with the requirements below.

| ID | Requirement |
| --- | --- |
| ON-01 | Groups each user's edits into a transaction that commits or rolls back as one unit. |
| ON-02 | Locks objects, optimistically or pessimistically, and refuses conflicting commits. |
| ON-03 | Pushes each committed change to every connected client in near real time. |
| ON-04 | Loads objects from the server only when they are needed, so large models need no partitioning. |
| ON-05 | Runs queries on the server, so clients can find elements without loading the whole model. |
| ON-06 | Lets users read a document as it stood at any past commit, and work on branches. |
| ON-07 | Implements Open and Close by opening and closing server sessions and views. |
| ON-08 | Authenticates users and controls their access to documents. |
| ON-09 | Adds Commit and Rollback beyond NOSSC. Save also commits the current transaction. |

ON-01 through ON-07 reflect what CDO typically provides. Requirements the framework does not plan to expose should be removed.

## Closing with unsaved changes

Close never discards changes silently. When a document has unsaved changes, Close asks the user to Save, Discard, or Cancel, and each engine carries out the choice as below. These behaviors are proposed and need confirmation.

| Engine | Unsaved means | Save, then close | Discard, then close | Locks | If saving fails |
| --- | --- | --- | --- | --- | --- |
| Filesystem (XMI) | Edits not yet written to disk, in any Tessera partition or attachment | Writes every changed partition and attachment, then unloads | Unloads; files on disk are unchanged | None held | Close is cancelled; the document stays open with its changes |
| Offline (Vellum, EMFStore) | Edits not yet saved to the local workspace | Saves to the local workspace; does not commit to the server | Reverts to the last local save | None held; conflicts are merged later | Close is cancelled; the document stays open with its changes |
| Online (CDO) | Edits in the open transaction | Commits the transaction, releases its locks, and closes the view | Rolls back the transaction, releases its locks, and closes the view | Released by the commit or rollback | Close is cancelled; the user can retry, resolve the conflict, or use Save On... to keep the edits in a local file |

- **Offline local saves.** Changes saved locally but not yet committed stay in the workspace after Close and show as pending the next time the document opens. Close never commits to the server.
- **CDO without a connection.** If the connection drops, the open transaction cannot commit. Save On... (SPI-09) to a local XMI file keeps the edits.
- **Application shutdown.** Shutting down runs Close on every open document, with one prompt that lists each document with unsaved changes.

## Capability matrix

| Capability | Filesystem (XMI) | Offline (Vellum) | Offline (EMFStore) | Online (CDO) |
| --- | --- | --- | --- | --- |
| Base SPI (SPI-01 to SPI-10) | Yes | Yes | Yes | Yes |
| Moving documents between engines (Save On..., Open From...) | Yes | Yes | Yes | Yes |
| Generated NOSSC menus and toolbars | Yes | Yes | Yes | Yes |
| Large-model strategy | Tessera partitioning | Its own mechanism (EMFStore-NG) | To be decided | On-demand loading |
| Multi-user sharing | No | Yes | Yes | Yes |
| Works disconnected | Yes | Yes | Yes | No |
| Conflict handling | None | Merge after the fact | Merge after the fact | Refused at commit |
| Blobs and images | Yes | Yes | Yes | Yes |
| Version history | No | Yes | Yes | Yes, through audit views |
| Authentication and access control | File permissions only | Yes | Yes | Yes |
| Change notification | No | While connected | To be decided | Yes |
| Actions beyond NOSSC | No | Checkout, Share, Commit, Update, Sync | Checkout, Share, Commit, Update, Sync | Commit, Rollback |
