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
- **After an upgrade.** Open writes nothing. The upgraded document needs a save (`isSaveNeeded()` is true) until Save, Save As..., or Close with SAVE writes it at the new version, and reports `isUpgradeNeeded()` until then (SPI-05). A document opened read-only reports `isUpgradeNeeded()` but not `isSaveNeeded()`.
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
  - *One partition at a time.* If the upgrader is a Cambium evolution and Cambium's out-of-core driver (`PartitionedMigrationDriver`, in `com.humanfactor.emf.emodel.partitioning`) accepts every step from the document's version to the newest, Open copies the partition folder to `Orders.library.partitions.upgrading/`, and the driver upgrades the copy there, so memory follows the largest partition, not the whole model. The driver accepts steps that declare `@MigrationLocality` L0 or L1, and steps that declare L2 and implement Cambium's `MovePlanner`, which says which objects the step moves to which parents. It refuses steps that declare L3, steps that declare L2 without `MovePlanner`, and steps that declare nothing, unless the application has called `XmiUpgrading.setUndeclaredSteps` with L0 or L1 for that evolution's newest content type. The partitions keep their files and their objects keep their IDs, so references from other documents into them still resolve. An L2 step's moves are the exception: a moved object keeps its ID but moves to its new parent's partition file, and Tessera rewrites the references to it within the document, but references from other documents into the file it left report EDOC-303. A failure fails Open (EDOC-203, or EDOC-202 if cancelled) and deletes the copy. The first Save writes the edits made since Open into the upgrade folder and rewrites the descriptor with the new content type and that folder; Close without saving deletes the upgrade folder.
  - *Whole.* Otherwise Open loads every partition at the old version, with the old version's packages from Cambium, and Cambium upgrades the whole model in memory, so it needs memory for the whole model, as upgrading a plain document does. Open writes nothing. The first Save partitions the model again under the new version's boundaries into `Orders.library.partitions.upgrading/` and rewrites the descriptor with the new content type and that folder. Re-partitioning gives partitions new IDs, so references from other documents into the old partitions report EDOC-303.
  - *After the first Save.* Up to the rewritten descriptor, a failure leaves the original document intact. Then the old folder is renamed as a backup named after the old version, `Orders.library.partitions.1.0.0/` (with `-2` and so on if that is taken), the new folder takes the usual name, and the descriptor is rewritten again. If a rename fails, the document stays valid in the folder its descriptor names. Bindery does not delete backups; removing them is the user's choice. The namespace hides the upgrade folder, the driver's work folder and backups as it hides partition folders. Save As... of an upgraded document writes the new version to the new document and leaves the original descriptor and folder as they were.
  - Bindery does not upgrade each partition as Tessera loads it, because that leaves partitions of several versions on disk, and a document has one content type (SPI-08).
- **Editing.** Every command the editing domain's command stack executes, undoes, or redoes runs inside one Tessera operation (`manager.operation()`), so Tessera maintains the partitions at the end of each.
- **Errors.** A missing partition file is EDOC-304. A partition that changed on disk after the document read it is EDOC-403, whether Bindery finds the change before saving or Tessera reports it with a `ConflictException` while saving. Tessera cannot overwrite a conflicting partition, so a conflict Tessera reports cancels the save.
- **Close** releases the model from Tessera, after saving if asked to.
- **Tessera.** Bindery uses Tessera 2.1 as the OSGi bundle `com.humanfactor.emf.partitioning`, which the target platform takes from Maven Central (`com.humanfactor.emf:partitioning`, pinned to 2.1.0). Bundles require it with the range `[2.1.0,3.0.0)`, because Cambium's out-of-core driver 2.1 needs Tessera 2.1.

### Attachments (FS-04)

An attachment is unstructured content, such as an image, a PDF, or a binary blob, that belongs to an object in the model. The object holds it as the value of an attribute; the content itself is stored apart from the model, by the engine. The same values and API work with every engine (SH-05), so a model with attachments moves between engines with Save On... (SPI-09).

**The value.** An attachment value, `EDocumentAttachment`, is immutable and small: the content's digest (SHA-256, written as 64 lowercase hex digits), its size in bytes, its media type, and an optional suggested file name. The media type has no parameters, such as `image/png`. Two values with the same digest and size have the same content, which the engine stores once. Values are equal when all four parts are.

**Modeling.** A metamodel declares an attachment as an attribute whose type is the `Attachment` data type of the Bindery types package (`http://www.humanfactor.com/bindery/types/1.0.0`, in `com.humanfactor.bindery.core`), such as `Issue.screenshot : Attachment` or `Report.files : Attachment [0..*]`. The attachment belongs to its object: deleting the object drops it, and copying the object copies the value, not the content. A model that needs more about an attachment, such as a caption or an author, wraps it in its own class, such as `Figure { caption : String; image : Attachment }`. Any tool that reads such a model needs the Bindery types package, as with any package a model uses.

**API.** `EDocument.getAttachments()` returns the document's `EDocumentAttachments`:

- `create(content, mediaType, name)` reads `content` to the end, computes its digest, holds the content for the next Save, and returns a new value. With no media type, Bindery guesses one from the name's extension, or uses `application/octet-stream`. Creating a value does not change the model.
- `read(value)` returns the value's content as an `InputStream`, from the engine's store or from content created since the last Save. Content that is gone, or whose size differs from the value's, fails with EDOC-305.
- `contains(value)` says whether the engine has the value's content.

New takes the option `EDocumentAttachments.OPTION_CONTENT_SOURCE`, the `EDocumentAttachments` that holds the content of the attachment values in the new model; New stores that content with the document. Save On... sets it to the original document's attachments.

**Changing an attachment.** Content is never changed in place. To add or replace an attachment, create a value and set the attribute with an ordinary command, such as `SetCommand`; to remove one, unset the attribute. These are model edits like any other: Undo reverses them, they make `isSaveNeeded()` true, and a read-only document (`OPTION_READ_ONLY`) refuses them. `create` on a read-only document fails with EDOC-402.

**Text form.** The data type converts a value to and from text in one of two forms:

- a reference, `sha256:<digest>;size=<bytes>;type=<media type>;name=<name>`, with the name percent-encoded and left out when there is none;
- a `data:` URI, `data:<media type>;name=<name>;base64,<content>`, which carries the content itself.

Engines write references. A value read in the `data:` form is held like content created by `create`, and the next Save stores its content and writes it as a reference.

**XMI storage.** A document `Orders.library` keeps its attachment content in the sibling folder `Orders.library.attachments/`, one file per digest, named by the digest. The folder exists once the document has saved content, and the namespace does not list it. A partitioned document uses the same folder, beside its partition folder, so partitioning, unpartitioning and upgrades (SPI-05) leave the content where it is.

- **Open** reads nothing from the folder; content is read when the application asks for it.
- **Save** first writes the content created since the last Save that the folder doesn't already have, each to a temporary file renamed to its digest once it is complete, then saves the model. If content cannot be written, or the document was never given it, such as for a value copied from another document, Save fails with EDOC-404 and does not save the model, so a saved model never refers to content that isn't on disk. Save deletes nothing: content that no value refers to any more stays in the folder.
- **Save As...** copies the folder as last saved to the new document's folder, keeping files that folder already has, then saves as above. The original's folder is left as it was. If the folder cannot be copied, Save As... fails with EDOC-401.
- **Other files.** A file that a one-file document references and saves with it keeps its values' content in its own folder, as it would as a document of its own.
- **Save On... (SPI-09)** gives the target engine the content of every attachment value in the model. Content the target cannot store fails Save On... with EDOC-404 on the target, and the original is unchanged.
- **Export.** The option `XmiDocumentEngine.OPTION_INLINE_ATTACHMENTS`, on Save As... and Save On... to XMI, writes every value in the `data:` form instead, for a single self-contained file to hand to another tool. It applies when the result is one file; a partitioned result keeps references. The document keeps the content apart, and its next Save without the option writes the folder and references. Base64 makes such a file about a third larger than its content, and it is written in memory, so it suits small attachments.

**Shared engines (SH-05).** Each shared engine keeps attachment content in a store keyed by the same digest, so identical content is stored once per repository, and keeps a local cache of the content it has read. Vellum's content-addressed `BlobStore` (EMFStore-NG specification, §14.6) uses the same digest. Vellum names the content a model uses with `File` nodes beside the model, and CDO keeps it under a reserved folder of the namespace (Vellum engine, CDO engine), so content that only model attributes refer to is kept.

**Files in the namespace.** Attachments belong to objects. A file kept beside documents in a shared engine's namespace (SH-04), such as Vellum's `File` nodes, is a different thing, and is not an attachment in this sense.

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
| SH-07 | Asks for sign-in through the credential provider, and remembers a password only when the user chooses to. |
| SH-08 | Reports each element's sharing state, so editors can mark new, changed, and conflicting elements. |
| SH-09 | Reports each conflict's values, mine and theirs, and resolves conflicts element by element, or together where one change of theirs conflicts with changes to several elements. |

**Sign-in (SH-07).** A shared engine asks an `EDocumentCredentialProvider` for credentials when its server needs a sign-in (EDOC-501) or a session expires (EDOC-503); `EDocument.OPTION_CREDENTIAL_PROVIDER` passes one to New, Open and Save On.... The engine passes its ID, the server's display address and, when known, the last user name; the provider returns a user name and a secret, such as a password or token, or nothing when the user cancels, which fails the action with the error it answered. The provider in `com.humanfactor.bindery.ui` shows a sign-in dialog with a Remember password check box, cleared by default. Only a password the user chose to remember is kept, in Eclipse secure storage under the engine ID, server and user name, and it is offered before the dialog next time; a refused remembered password is deleted and the dialog shown. Session tokens are never stored. Without a provider, an engine fails with EDOC-501.

**Element state (SH-08).** `EDocument.getObjectState(EObject)` returns `NEW` (added since the last commit), `CLEAN`, `CHANGED` (changed since the last commit), `CONFLICT` (an Update left it to resolve), or `NOT_LOADED` (a proxy the engine has not fetched), as an `EDocumentObjectState`. Engines that don't track sharing, such as XMI, return null, and so may a shared engine for objects outside the document. Editors show the states with the element overlays in [04-icons.md](04-icons.md#element-overlays).

**Conflicts (SH-09).** `EDocument.getConflicts()` returns an `EDocumentConflicts`, or null for engines that don't share. Its `getConflicts()` lists each element in conflict as an `EDocumentConflict`: the element, whether another user deleted it, and for each feature both users changed, the feature with my value and theirs (`EDocumentConflict.FeatureConflict`). An element whose list is empty was changed by both users in different features. `linked()` names the other elements in conflict resolved together with it, where one change of theirs conflicts with my changes to each of them and so is taken for all or none; choosing `KEEP_THEIRS` for one of them keeps theirs for all. It is empty where the engine resolves the element alone, as CDO does every element. `resolve(choices)` resolves them all at once, each element by an `EDocumentConflict.Resolution`: `KEEP_THEIRS` drops my changes to it, and `KEEP_MINE`, the default for an element `choices` doesn't name (except one another user deleted, which is `KEEP_THEIRS`), takes theirs and reapplies my changes on top, so where both users changed a feature my value wins, and elsewhere both changes stay. My changes to elements not in conflict are kept. An element another user deleted can only be `KEEP_THEIRS`. Resolving empties the command stack, as Rollback does, and leaves the changes uncommitted, so the user commits next.

Offline and online engines differ mainly in how they meet SH-02 and SH-06. Vellum and EMFStore merge conflicts after the fact and collaborate in near real time only while online. CDO prevents conflicts at commit time and pushes changes to every connected user.

## Offline sharable engines (Vellum, EMFStore)

An offline sharable engine lets users keep working while disconnected and reconcile their changes later. There are two: Vellum and EMFStore. Each extends the base SPI and the shared features with the requirements below. The CDO engine's offline mode meets OFF-01 and OFF-02 too, on CDO's server, which meets OFF-04 and OFF-05 (CDO engine, Offline mode).

| ID | Requirement |
| --- | --- |
| OFF-01 | Adds actions beyond NOSSC: Checkout, Share, Commit, Update, and Sync. |
| OFF-02 | Detects conflicts, helps users resolve them, and merges changes. |
| OFF-03 | Organizes documents into workspaces and projects. |
| OFF-04 | Authenticates users and controls their access to documents. |
| OFF-05 | Keeps every document's version history. |
| OFF-06 | Provides a client library for building offline-first rich clients and thin clients. |
| OFF-07 | Handles large models with its own mechanism rather than Tessera. Vellum's is defined in [EMFStore-NG](https://github.com/sdybiec/EMFStore-NG). EMFStore keeps a whole project in memory, so its engine loads the whole document and fetches large updates in pages (EMFStore engine). |

### Extended actions

| Action | What it does |
| --- | --- |
| Checkout | Copies a shared document into the local workspace |
| Share | Publishes a local document to the server for the first time |
| Commit | Sends local changes to the server as a new version |
| Update | Brings the server's newer changes into the local copy |
| Sync | Runs Update, then Commit |

Vellum's mapping is below (Vellum engine, Actions). EMFStore's is in EMFStore engine, and the CDO engine's offline mode's in CDO engine, Offline mode.

### Vellum engine

`VellumDocumentEngine` uses the EMF client of [EMFStore-NG](https://github.com/sdybiec/EMFStore-NG) (`EmfWorkspace` and `EmfWorkspaceProject` in `repository-clientkit-emf`).

**URIs (SPI-02).** A Vellum document's URI is `vellum://<server>/<project>/<model>`: the server's host, and port if not 8080, then the project ID and the model, each segment percent-encoded. For now a document is a whole project holding one model, and the model segment is the project ID, as in `vellum://models.example.com/orders/orders`; any other model segment fails with EDOC-101. Projects that hold several models in folders aren't opened yet; when they are, the model segment becomes the model's path in the project's structure tree, and URIs written today keep naming the same document. The engine reaches `vellum://<server>` at `http://<server>`; an application can give the engine a `VellumDocumentEngine.Connector` to connect another way, such as over HTTPS. The namespace (SPI-01) lists each server's projects as documents. Its roots are the servers, `vellum://<server>`, that the application names with `VellumDocumentEngine.addServer` or that a document was created or opened on. Vellum's own `vellum:` form, which names no server, is converted to and from it inside the engine and never reaches Bindery's API. The display name is the model's name.

**Metamodel.** The engine declares the root's package namespace URI to EMFStore-NG (`EmfWorkspace.declaring`). New records it with the project on the server, and every Commit and Sync carries it, so the server refuses a commit from a different metamodel than the one the project records; Save then fails with EDOC-401, naming the refusal. Open looks the recorded URI up in the package registry; a project whose metamodel isn't installed fails with EDOC-201. A project shared without a recorded metamodel accepts any.

**Local workspace.** The engine keeps each document's local copy in its workspace folder, one folder per server and project. An application can choose the folder; by default it is the engine bundle's data area. Next to each copy, a record names the version the copy holds and its history, or that the copy was never shared, written after the copy so that a copy whose writing was cut off is never used. Beside them, `attachments/pending` holds attachment content the server hasn't received and `attachments/cache` content it has, one file per digest.

**Actions.** Each action maps onto Vellum's client as below. The document's local copy is a pair of files in the local workspace: the model as last saved, and beside it the operations it holds that the server hasn't received (`keepWithPending`). Save writes that pair and commits nothing, so it works without the server, and saved changes stay pending until Commit. Close with Discard writes nothing, so the next Open resumes the copy as last saved. Edits made since the last Save are lost if the application stops without closing, as with the XMI engine. Vellum's `revert()` discards every uncommitted operation, saved or not, so Close never uses it.

| Action | Vellum |
| --- | --- |
| New | Shares a new project seeded with the root element (`EmfWorkspace.share`). With sharing on New off, creates the project in the local workspace only (`EmfWorkspace.createLocal`) |
| Open | Resumes the local copy if there is one, with its saved changes pending (`resume`), or checks out the model (`checkout`); with checking out on Open off, a model with no local copy fails with EDOC-108. With the server reachable, a local copy with no saved changes is first brought up to date with the project's latest version, as Update would, so other users' commits appear without asking; a copy with saved changes opens as last saved, and Update or Sync brings the rest in, since a conflict found on Open would have to be resolved before the user had seen the model. A local copy that was never shared opens without the server. Without the server, the local copy opens as last saved, and the first Commit, Update or Sync confirms with the server that the copy's history is the server's before it sends anything; a copy from another history fails with EDOC-705, sends nothing, and keeps its changes |
| Save | Writes the local copy and its pending operations (`keepWithPending`); commits nothing |
| Save As... | Shares a copy of the model, with its unsaved and uncommitted changes, as a new project on the same server, or, after asking (EDOC-103), commits it as an existing project's next version. The document then shows the new project; the original's local copy keeps its last save. Another server's URI fails with EDOC-102: that is Save On... |
| Close, Discard | Releases the copy without writing it (`close()`); the local copy keeps the last save, with its changes pending |
| Checkout | Checks out a model from the server into the local workspace and opens it (`checkout`). A local copy already there is replaced after asking (EDOC-103) |
| Share | Publishes a document that exists only locally to the server as its project's first version (`share`), with its attachment content. If the server already has the project, asks (EDOC-103), then commits the document as that project's next version. Commit, Update and Sync of a document that isn't shared fail with EDOC-706 |
| Commit | Saves, then sends the pending changes as a new version (`commit`); a stale base is rejected, and the user runs Update first |
| Update | Brings in the server's newer versions (`update`); a conflict leaves the copy untouched and lists the conflicts to resolve (SH-09) |
| Sync | Update, then Commit, while the server holds the project (`sync`) |

**Element state (SH-08).** The engine works out each element's state from the operations the server hasn't received, saved or not: an element a pending operation created is `NEW`, one a pending operation changed is `CHANGED`, and the rest are `CLEAN`, so states survive Save, Close and Open and clear on Commit. An element the last Update or Sync conflicted over is `CONFLICT` until the conflicts are resolved or the copy moves on (Commit, Update, Sync); this isn't kept with the local copy, so after Close and Open the next Update finds the conflicts again. An element is never `NOT_LOADED`, because the engine loads the whole model.

**Change notification.** While connected, an open document watches its project: EMFStore-NG's server announces every new version of a project on its version-event stream (`RepositoryHttpClient.subscribeVersionEvents`), and once the stream connects the document asks the project's head once (`headOf`), so a version committed while it was closed or offline is seen too. When the server has announced a version of the project's branch that the local copy isn't based on, such as another user's commit, the document shows the Out of date overlay ([04-icons.md](04-icons.md)), `VellumDocument.isOutOfDate()` is true, and its listeners hear `serverChanged` (SPI-11) as it becomes so. The document doesn't change: the user runs Update or Sync, which brings the version in and clears the overlay; the document's own Commit doesn't set it. Watching is best effort and starts on a background thread after New, Open and Save As..., and again after any action that reached the server: a document that was never shared, a server that can't be reached or whose version-event stream is off, or a sign-in not yet made leaves the document not watching, without an error, and the overlay off. Close stops watching.

**Conflict resolution (SH-09).** An Update or Sync that conflicts leaves the copy untouched, fails with EDOC-702, and records what it conflicted over: EMFStore-NG works out the merge it would run, without applying it, and `getConflicts()` lists each element whose pending changes conflict, whether another user deleted it, and for each feature both users changed, my value and the server's newest. `{count}` in EDOC-702 is the number of those elements. `resolve(choices)` merges the server's newer versions in through EMFStore-NG, keeping theirs for each element resolved `KEEP_THEIRS` and mine, on top of theirs, for the rest; an element another user deleted stays deleted either way, and only `KEEP_THEIRS` may be chosen for it. EMFStore-NG decides changes that conflict with the same incoming change together, because taking that change rejects all of them; `linked()` names the elements decided together with each, and choosing `KEEP_THEIRS` for one of them keeps theirs for all. Resolving needs the server, saves the local copy, empties the command stack, tells listeners `updated`, and leaves my kept changes pending for the next Commit. If another user committed in the meantime, conflicts with their changes are resolved as `KEEP_MINE`.

**Upgrading (SPI-05).** A Vellum project is upgraded on the server, not by a client. Every Commit declares the document's metamodel, and the server refuses one that isn't the project's (metamodel skew), so a client can't commit an upgraded model. An operator migrates the project instead: EMFStore-NG's `migrate <project> <branch> <migration>` admin command runs a Cambium migration that the server's embedder registered on the launched node (`node.admin().withMigration(name, strategy)`, with a `CambiumMigrationStrategy` from one version to the next). It re-baselines the project at the new version and records the new metamodel, so clients at that version open and commit it as usual, and clients still at the old one are refused. When Open finds a project, or a local copy, stored under an older version than the one this application has, the server hasn't been migrated yet. The engine asks first (EDOC-202) unless the document opens read-only, checks the project out under the older version's packages, which the Cambium upgrader supplies, and upgrades an XMI copy of it. The document shows the upgraded copy, read-only (`isUpgradeNeeded()` is true), and keeps no local copy. Update shows the newer versions, upgraded in turn. Save As... to a new project on the same server stores the upgraded copy there at the current version, and the document then shows that project. Cancel at the question, or cancelling the upgrade's progress, fails Open with EDOC-202 and changes nothing; a version newer than the upgrader knows fails it with EDOC-204, and a failed upgrade with EDOC-203. The upgraders are the XMI engine's (`XmiUpgrading`).

**Attachments (SH-05).** The engine keeps each attachment's content as a Vellum blob, which Vellum names by the same SHA-256 digest, so identical content is stored once. Each digest the model uses is named by a `File` node beside the model (`EmfWorkspaceProject.files()`), which keeps the blob through Vellum's blob garbage collection; the node isn't part of the model, so the attribute holds the value's reference text (FS-04, Text form) and models move between engines with Save On.... Save names each new digest with a node and keeps the content in the local workspace, so it works without the server; Commit and Sync upload that content first, then commit. Reading content the local workspace doesn't have fetches it from the server and keeps a copy. New, Save As... and Save On... into Vellum store the model's content too, New as a second version after the project it shares. Save fails with EDOC-404 if some value's content isn't at hand. Removing content no value refers to is the open question on unreferenced attachment content.

**Checkout and Share.** By default Open checks a model out when there is no local copy, and New shares the new project, so most applications need no Checkout or Share commands. An application that wants either step to be the user's own choice turns it off with an engine option, for one call or as the engine's setting: `OPTION_CHECKOUT_ON_OPEN` and `OPTION_SHARE_ON_NEW`, both `true` by default. With checking out on Open off, Open of a model with no local copy fails with EDOC-108, and `checkout(uri)` checks it out. With sharing on New off, New makes a project that exists only in the local workspace, without the server: Save, Close and Open work on its local copy, and Commit, Update and Sync fail with EDOC-706 until `share()` publishes it. New asks first (EDOC-103) if a local copy is already there.

**Commands.** `com.humanfactor.bindery.engine.vellum.ui` adds Commit, Update and Sync to the File menu, after Save On..., and to the Bindery toolbar, shown while the active editor's document is an open Vellum document that isn't read-only. Each runs the action of the same name; Commit does nothing when there is nothing to save or send. A failure shows the error dialog (SPI-07): an Update or Sync that conflicts shows EDOC-702 with Resolve..., which opens Resolve Conflicts ([01-base-spi.md](01-base-spi.md), Resolving conflicts), and until the conflicts are resolved its editor marks the elements in conflict (SH-08) and the document with the Conflict overlay. It also defines Checkout, which asks for a model on a Vellum server and checks it out, and Share, enabled for an open document that isn't shared, each with its icon; it places neither in a menu or toolbar, and an application that turns off checking out on Open or sharing on New adds them where it wants. The bundle also contributes the Vellum engine icon and the Pending commit and Conflict overlays ([04-icons.md](04-icons.md)).

**Client library.** The engine requires EMFStore-NG's client bundles, built from the EMFStore-NG commit that `releng/emfstore-ng.ref` pins until Vellum releases (00-overview.md, Platform). Its tests start EMFStore-NG's server in process (`ServerLauncher`) and connect to it over HTTP.

### EMFStore engine

`EmfStoreDocumentEngine` is not built yet; whether Bindery builds it on EMFStore 1.9.0, the last release (2017), is still open ([open-questions.md](open-questions.md)). These decisions hold for when it is.

**Actions.** The extended actions map onto EMFStore 1.9's client API: Checkout is `ESRemoteProject.checkout`, Share is `ESLocalProject.shareProject`, Commit is `ESLocalProject.commit`, and Update is `ESLocalProject.update`, which merges conflicting changes through EMFStore's update callback. EMFStore refuses a commit from a copy that is behind the server, so Sync runs Update, then Commit, as the table says.

**Large models (OFF-07).** EMFStore keeps a whole project in memory and cannot load part of one, so the engine loads the whole document, and Update and Checkout fetch large change sets in pages (`ESPagedUpdateConfig`). Documents too large for memory belong on Vellum or CDO.

**Change notification.** EMFStore's server never pushes changes. While connected, the engine asks the server whether a newer version exists (`ESLocalProject.isUpdated`) at an interval an engine option sets, five minutes by default, and the document shows the Out of date overlay ([04-icons.md](04-icons.md)) when one does. It never updates on its own: the user runs Update or Sync, and listeners then hear `updated` (SPI-11).

**Upgrading (SPI-05).** EMFStore's server upgrades every stored project when it starts, through a pluggable migrator. Bindery supplies a Cambium-based migrator for the server, so projects reach clients at the current version. A client does not upgrade and commit, because EMFStore would send the whole upgrade as change operations. If Open still finds an older version, the server has no migrator for it: the engine reports EDOC-202 and offers only the upgraded copy, read-only, as Vellum does.

## Online sharable engine (CDO)

An online sharable engine assumes a reliable connection to its server and gives ACID-like transactions. It extends the base SPI and the shared features with the requirements below.

| ID | Requirement |
| --- | --- |
| ON-01 | Groups each user's edits into a transaction that commits or rolls back as one unit. |
| ON-02 | Refuses commits that conflict with changes already committed, and reports locks other users hold. |
| ON-03 | Pushes each committed change to every connected client in near real time. |
| ON-04 | Loads objects from the server only when they are needed, so large models need no partitioning. |
| ON-05 | Runs queries on the server, loading only the elements they match. |
| ON-06 | Lists each document's past commits and opens it as of any of them, read-only, and works on branches: opening a document on one, creating, switching and merging them. |
| ON-07 | Implements Open and Close by opening and closing server sessions and views. |
| ON-08 | Authenticates users and controls their access to documents. |
| ON-09 | Adds Commit and Rollback beyond NOSSC. Save also commits the current transaction. |
| ON-10 | Reports which user holds a lock on each element, and lets the user lock and unlock elements. |

ON-05 and ON-06 were withdrawn until an application needed them, and are reinstated under their own IDs now that one does.

### CDO engine

`CdoDocumentEngine` uses CDO's Net4j client (`org.eclipse.emf.cdo.net4j`), from CDO 4.28 in the Eclipse 2025-09 release, which the target platform takes from the release repository. It reaches servers over Net4j's TCP transport, on CDO's port 2036 unless the URI names another; an application can give the engine a `CdoDocumentEngine.Connector` to connect another way, such as over SSL. A server that can't be reached fails with EDOC-601.

**URIs (SPI-02).** A CDO document's URI is `cdo://<server>/<repository>/<path>`: the server's host, and port if not the default, then the repository name and the resource's path in the repository's resource tree, each segment percent-encoded. The namespace (SPI-01, SH-04) is that tree: CDO folders are folders, and CDO resources are documents. Its roots are the repositories, `cdo://<server>/<repository>`, that the application names with `CdoDocumentEngine.addRepository` or that a document was created or opened in. The namespace's calls take no options, so a server that asks for a sign-in is answered by the credential provider that New or Open was last given. The display name is the resource's name.

**Sessions and transactions (ON-01, ON-07).** The engine keeps one session per server, repository and user, opened by the first document that needs it and closed with the last. Each open document has its own transaction, so its edits commit or roll back as one unit. Objects load from the server as they are reached (ON-04), so a large CDO document needs no partitioning.

| Action | CDO |
| --- | --- |
| New | Creates the resource in a new transaction, adds the root element, and commits |
| Open | Opens a transaction and loads the resource |
| Save | Commits the transaction (ON-09) |
| Save As... | Copies the model, with its uncommitted changes, into a new resource in the same repository and commits it; the copies get new object IDs. The document then shows the copy, and its uncommitted changes to the original are discarded. Another repository's URI fails with EDOC-102: that is Save On... |
| Commit | The same as Save |
| Rollback | Rolls back the transaction: every uncommitted change is discarded |
| Close | As in [Closing with unsaved changes](#closing-with-unsaved-changes): Save commits, Discard rolls back; then the transaction closes |

**Conflicts and locks (ON-02, SH-02).** The engine uses CDO's optimistic control. A commit that conflicts with changes another user committed first is refused with EDOC-701, and the transaction keeps its changes, so the user can Rollback, or reload and reapply them. Bindery takes no locks on its own; the user takes them (ON-10). A commit refused because another user holds a lock on an element it changes fails with EDOC-704, and the Locked by someone else overlay shows locks that others hold; Locked by you shows the user's own. Each view has CDO's lock notifications on, so Save sees others' locks as they change and fails with EDOC-704 at once rather than after CDO's lock timeout; the transaction keeps its changes. When CDO reports a lock taken or released, the document's listeners hear `locksChanged` (SPI-11). `{element}` is the element's item label, as the editor shows it (EMF's reflective label for a model without item providers), and `{user}` the user ID the holder's session signed in with, or "another user" if it has none.

**Locks (ON-10).** `EDocument.getLocks()` returns an `EDocumentLocks`, or null for engines without locks. `getLockState(element)` is `NONE`, `YOURS` or `OTHERS`, from the lock notifications the view receives, without asking the server, and `getLockHolder(element)` the user ID that holds another user's lock, or "another user" if it has none. `lock(elements, monitor)` takes a CDO write lock on each element, not its contents, waiting up to five seconds for one another user holds, then failing with EDOC-704 and taking none. `unlock(elements)` releases the user's locks on them. Commit and Rollback release every lock the document holds, and so does Close. Listeners hear `locksChanged` as for others' locks.

**Conflict resolution (SH-09).** The engine resolves conflicts by keeping the transaction's change set, rolling the transaction back, which takes the repository's current state, and applying the change set again without the changes to elements resolved `KEEP_THEIRS`. Elements the user created come back as the same objects, so references to them and their adapters stay valid, and the user's locks are kept through the rollback. Each element the changes are applied to again records the repository's revision as its clean state, as an edit would, so it can be edited, undone and committed afterward like any other. If another commit arrives first, it does this once more, then refuses with EDOC-701.

**History (ON-06).** `EDocument.getHistory()` returns an `EDocumentHistory`, or null for engines without one and for a CDO repository that keeps no audits (CDO's `supportingAudits`). `getCommits(monitor)` lists, newest first, each commit that added, changed or deleted an element of the document, on the document's branch and, before the branch was created, on the branches it came from. Each is an `EDocumentCommit`: an identifier, the time, the user ID that committed it, or "" if it had none, and its comment, or "" if it had none. `getCommits(element, monitor)` lists those that added or changed `element` itself, not its contents. `getChanged(commit, monitor)` returns the document's elements that the commit added or changed, as they are now; elements deleted since are left out. `open(commit, options, monitor)` opens a second document, read-only (SPI-03), showing the model as the commit left it, through a CDO audit view on the same session; the caller closes it. Such a document has no branches, its history stops at its commit, and Open of the same URI still returns the document as it is now (EDOC-105). `getCounterpart(element, other)` returns the element of another document opened on the same model (this one, or one `open` returned) with the same identity, or null if it has none there, so an application can compare a past state with now.

**Commit comments (ON-06).** Save and Commit take the option `EDocument.OPTION_COMMIT_COMMENT`, a string, which the commit records and `EDocumentCommit.comment()` returns. Engines without history ignore it.

**Branches (ON-06).** `EDocument.getBranches()` returns an `EDocumentBranches`, or null for engines without branches and for a CDO repository that keeps no branches (CDO's `supportingBranches`). A branch is named by its path, such as `MAIN` or `MAIN/release`, as CDO names it. New and Open take the option `EDocument.OPTION_BRANCH`, a branch path, and open the document on that branch rather than `MAIN`; a branch the repository doesn't have fails with EDOC-106. As for any Open, a document already open is returned as it is (EDOC-105), whichever branch it is on.

- `getBranch()` is the path of the branch the document is on, and `getBranches(monitor)` the paths of every branch in the repository, `MAIN` first, then in path order.
- `createBranch(name, from, monitor)` creates a branch under the document's branch, from its current state, or, when `from` is a past commit of `getCommits`, under the branch that commit was made on, as the commit left it, and returns its path. The document stays on its branch. A name the branch already has fails with EDOC-107.
- `switchTo(branch, monitor)` shows the document as it is on another branch; the document must have no uncommitted changes. Listeners hear `updating`, then the notifications of the elements that differ, then `updated` (SPI-11), as for other users' commits, and the command stack is emptied. A branch the repository doesn't have fails with EDOC-106, and one without the document with EDOC-101; either leaves the document on its branch.
- `merge(branch, monitor)` merges another branch's current state into the document's uncommitted changes, with CDO's per-feature merger, so the user reviews the result and commits it, or rolls it back. Changes made on one branch only are taken. Where both changed the same feature of an element, or the other branch deleted an element this one changed, the merge keeps this branch's value and reports the element in `getConflicts()` (SH-09): its features with this branch's value as mine and the other's as theirs, or as deleted, in which case it stays where it was in its parent. An element this branch deleted that the other changed stays deleted. Listeners hear `updating` and `updated` around the merge, the command stack is emptied, and the reported elements are `CONFLICT` (SH-08) until they are resolved. `resolve(choices)` sets each element resolved `KEEP_THEIRS` to the other branch's values, or removes it if that branch deleted it; `KEEP_MINE` keeps this branch's, and for a merge it may be chosen for a deleted element. Commit and Rollback end the merge: Commit keeps this branch's value for any element not yet resolved, and Rollback discards the whole merge. A branch the repository doesn't have fails with EDOC-106.

**Server queries (ON-05).** `EDocument.getQueries()` returns an `EDocumentQueries`, or null for engines without server queries and for a read-only document showing an upgraded copy (SPI-05), whose elements aren't on the server. `query(expression, context, parameters, monitor)` runs an OCL expression on the server with CDO's OCL query handler and returns the elements of the document it evaluates to, in no particular order, loading only those. The expression is evaluated with `context`, an element of the document, as `self`, or with no `self` when `context` is null, and `parameters` gives the values of the variables it names. It sees the document as the user does: its branch, or its past commit (ON-06), with the uncommitted changes, which the query sends to the server. Elements of other documents in the repository, and results that aren't elements, such as a count, are left out. An expression the server can't parse or evaluate, and a server without CDO's OCL query handler (`org.eclipse.emf.cdo.server.ocl`), fail with EDOC-306.

**Connection lost (EDOC-602).** A dropped connection leaves each open document as it was: the transaction stays open with its uncommitted changes, and loaded objects can still be read and edited. The next call that needs the server, such as Save, loading an object not yet loaded, or the namespace, connects again once through the engine's `Connector`, signs in again, and reopens the session's transactions, after which other users' commits reach the documents again. If the server still can't be reached, the call fails at once with EDOC-602 rather than waiting, and the document stays open with its changes, so the user can Retry, or Save On... a local file. Signing in again asks the credential provider that New or Open was given, offering the user name that last signed in, because Bindery keeps no password. Rollback and Close with Discard work without the server: the server released the dropped session's locks with it. The engine builds this on the recovering session that CDO's `org.eclipse.emf.cdo.net4j` bundle exports to its friends, which Bindery uses as internal API; CDO's own reconnecting session is TCP-only and retries in a loop inside the call.

**Changes from other users (ON-03, SH-06).** Sessions receive each commit as it happens (CDO passive updates in `CHANGES` mode), so CDO notifies the adapters of each loaded element of every feature the commit changed, as an EMF notification, and of elements another user deleted. The document's listeners hear `updating` before those notifications and `updated` after (SPI-11), all on CDO's thread, and an element whose incoming change conflicts with an uncommitted change is `CONFLICT` (SH-08). If CDO fails while it notifies, it stops and reports the failure on the view; listeners still hear `updated`, and the notifications it didn't send are lost. CDO 4.28 fails this way on a change to a single-valued reference whose type is a class of a dynamic model, without Java classes.

**Element state (SH-08).** `NEW` and `CHANGED` are CDO's new and dirty states, `CONFLICT` is its conflict state, and `NOT_LOADED` is a proxy the transaction has not fetched; other loaded objects are `CLEAN`.

**Commands.** `com.humanfactor.bindery.engine.cdo.ui` adds Commit and Rollback to the File menu, after Save On..., and to the Bindery toolbar, shown while the active editor's document is an open CDO document that isn't read-only. Commit commits, as Save does. Rollback first asks "Discard the uncommitted changes to Orders?" with Roll Back and Cancel, since nothing brings the changes back; with no uncommitted changes, both do nothing. A failure shows the error dialog (SPI-07); a refused commit (EDOC-701) that left elements in conflict offers Resolve... ([01-base-spi.md](01-base-spi.md), Resolving conflicts). The bundle also contributes the CDO engine icon and the lock overlays ([04-icons.md](04-icons.md)).

**Sign-in (ON-08, SH-07).** The session's credentials come from the credential provider; a refused sign-in is EDOC-501.

**Upgrading (SPI-05).** CDO keeps each object under the package version it was committed with, and the repository keeps every version's package. When Open finds a document under an older version of its metamodel, the engine asks first (EDOC-202), as the XMI engine does. Cambium then upgrades an XMI copy of the document in memory, and the upgraded objects replace the old ones in the document's transaction, so the document needs a save and reports `isUpgradeNeeded()`. Save commits the upgrade; Rollback, and Close with Discard, roll it back and leave the document as it was, and `isUpgradeNeeded()` is then false. Read-only (`OPTION_READ_ONLY`) shows the upgraded objects without asking or replacing anything, and Save As... commits them to the new document. A newer version fails Open with EDOC-204, a failed upgrade with EDOC-203, and cancelling the upgrade's progress with EDOC-202, as in the XMI engine. The upgraded objects have new object IDs, so references from other documents into the old ones report EDOC-303, as after the XMI engine's whole upgrade.

**Attachments (SH-05).** The engine keeps each attachment's content as a CDO binary resource named by its SHA-256 digest in the reserved folder `.bindery/attachments` of the repository, which the namespace hides. CDO stores identical content once. The attribute holds the value's reference text (FS-04, Text form), so models need nothing CDO-specific and move between engines with Save On.... CDO deletes no stored content, even when no binary resource refers to it any more; removing content no value refers to is the open question on unreferenced attachment content.

**The Bindery types package.** The engine registers the Bindery types package in each session, so attachment values convert with Bindery's factory. The package has its own class and resource, as a generated package does, because CDO replaces the factory of a dynamic package with its own.

#### Offline mode

`com.humanfactor.bindery.engine.cdo.offline` adds an offline mode to the CDO engine, on CDO's workspaces (`org.eclipse.emf.cdo.workspace`, from CDO 4.28). With it installed, New and Open given `CdoDocumentEngine.OPTION_OFFLINE` (`true`) open a `cdo://` document in offline mode: it works on a local copy of the repository, so it can be edited, saved, closed and opened again without the server, and Commit, Update and Sync reach the server when the user chooses (OFF-01, OFF-02). The URI is the same in both modes, and online stays the default. Without the bundle, asking for offline mode fails with EDOC-109.

**Repository setup.** A repository used offline must make object IDs on the client (CDO's `idGenerationLocation` is `CLIENT`, so its IDs are UUIDs) and keep audits and branches (`supportingAudits` and `supportingBranches`), because the local copy makes the IDs of objects created offline and compares itself with the server's history. Checking out any other repository fails with EDOC-109 and changes nothing. Online mode works with either setup.

**Local copy.** The engine keeps one local copy per server and repository, checked out from the repository's `MAIN` branch: a CDO repository on the user's machine, stored by CDO's DB store in an H2 database, with the base CDO compares it with. It lives in the engine's offline folder, one folder per server and repository; an application can choose the folder with `CdoDocumentEngine.setOfflineFolder`, and by default it is a folder in the CDO engine bundle's data area, since the offline fragment's code runs in that bundle. Every offline document of one repository uses the same local copy, so Commit sends, and Update merges, the saved changes of all of them together, and the server records one commit. Offline mode works on `MAIN` only: `OPTION_BRANCH` naming another branch fails with EDOC-109.

| Action | Offline mode |
| --- | --- |
| New | Creates the resource in the local copy, adds the root element, and commits locally; the server gets it with the next Commit. Checks the repository out first if there's no local copy |
| Open | Resumes the local copy, without the server, or checks the repository out first (`checkout`); with `OPTION_CHECKOUT_ON_OPEN` `false`, a repository with no local copy fails with EDOC-108. A document not in the local copy fails with EDOC-101. Open doesn't bring in other users' commits: Update does, and the Out of date overlay says when there are some |
| Save | Commits the document's transaction to the local copy; sends nothing to the server |
| Save As... | As online, within the local copy |
| Commit | Saves, then sends the local copy's saved changes to the server as one commit (`checkin`), with `EDocument.OPTION_COMMIT_COMMENT`. A local copy behind the server is refused with EDOC-703, and nothing is sent: the user runs Update first. Does nothing when there's nothing to save or send |
| Update | Saves, then brings the server's newer commits on `MAIN` into the local copy, merged with its saved changes by CDO's per-feature merger (`update`). Changes to different features of one element both stay. A conflict leaves the local copy untouched, fails with EDOC-702, and lists the conflicts to resolve (SH-09) |
| Sync | Update, then Commit |
| Rollback | Rolls back the document's transaction: edits made since the last Save are discarded, and saved changes stay |
| Checkout | `CdoDocumentEngine.checkout(uri, options, monitor)` checks the repository out into a new local copy and opens the document. A local copy already there is replaced after asking (EDOC-103), losing its saved changes |
| Share | Not needed: a document created offline is in the local copy, and Commit publishes it. `share` commits |
| Close | As in [Closing with unsaved changes](#closing-with-unsaved-changes): Save commits locally, Discard rolls back; the local copy keeps the last save |

Commit, Update, Sync and Checkout connect to the server for the action and disconnect after it; a server that can't be reached fails with EDOC-601, and the local copy is unchanged. They sign in through the credential provider New or Open was given (SH-07). The password the user gives is kept in memory while the local copy is open, so later actions don't ask again, and forgotten when it closes or the server refuses it; it is never stored. Online, `CdoDocument.update` does nothing and `sync` commits, since an online document takes other users' commits as they happen (ON-03). Attachments (SH-05) are binary resources in the local copy and reach the server with Commit.

**Element state (SH-08).** An element added since the last Commit is `NEW`, and one changed since then, saved or not, is `CHANGED`, so states survive Save, Close and Open and clear on Commit. An element the last Update or Sync conflicted over is `CONFLICT` until the conflicts are resolved or the local copy moves on (Commit, Update, Sync). `NOT_LOADED` is a proxy the transaction hasn't fetched from the local copy.

**Conflict resolution (SH-09).** After an Update that conflicts, `getConflicts()` lists each element both the local copy and the server changed in the same feature, with my value and the server's newest, and each element I changed that another user deleted. An element I deleted that another user changed isn't a conflict: it stays deleted. `resolve(choices)` runs Update again: an element resolved `KEEP_THEIRS` takes the server's version, and one resolved `KEEP_MINE` takes the server's version with my changes on top, so my value wins where both changed a feature. An element another user deleted can only be `KEEP_THEIRS`. `linked()` is always empty. Resolving saves the result in the local copy, uncommitted, empties the command stack, and the user commits next. If the server has newer commits that conflict again, `resolve` fails with EDOC-702 and lists the new conflicts.

**Out of date.** While an offline document is open and the server can be reached, the engine watches the repository with a second session that receives other users' commits as they happen (CDO passive updates). When the server has a commit on `MAIN` that the local copy hasn't taken, `CdoDocument.isOutOfDate()` is true, the document shows the Out of date overlay ([04-icons.md](04-icons.md)), and its listeners hear `serverChanged` (SPI-11). The document doesn't change until Update or Sync, which clears the overlay; the local copy's own Commit doesn't set it. Watching is best effort: it starts when the local copy opens, on a background thread that never asks for a sign-in, so it signs in only with a password already given; an unreachable server, or one that needs a sign-in the user hasn't given yet, only means no overlay.

**Not offered offline.** Locks (ON-10), history (ON-06), branches (ON-06) and server queries (ON-05) belong to the online mode: `getLocks()`, `getHistory()`, `getBranches()` and `getQueries()` return null for an offline document. Upgrading (SPI-05) happens online: a document stored under an older version of its metamodel fails Open offline with EDOC-109.

**Commands.** `com.humanfactor.bindery.engine.cdo.ui` shows Commit and Rollback for offline documents as for online ones. Update and Sync for offline CDO documents are left to applications for now.

**Client library.** The offline bundle requires CDO's workspace, server and DB store bundles and H2, all from the Eclipse 2025-09 release, which online-only applications don't need. Its tests start a CDO server in process, set up for offline work, and connect to it over Net4j's JVM transport.

## Closing with unsaved changes

Close never discards changes silently. When a document has unsaved changes, Close asks the user to Save, Discard, or Cancel, and each engine carries out the choice as below. The CDO rows are confirmed; the others are proposed and need confirmation.

| Engine | Unsaved means | Save, then close | Discard, then close | Locks | If saving fails |
| --- | --- | --- | --- | --- | --- |
| Filesystem (XMI) | Edits not yet written to disk, in any Tessera partition or attachment | Writes every changed partition and attachment, then unloads | Unloads; files on disk are unchanged | None held | Close is cancelled; the document stays open with its changes |
| Offline (Vellum, EMFStore) | Edits not yet saved to the local workspace | Saves to the local workspace; does not commit to the server | Reverts to the last local save | None held; conflicts are merged later | Close is cancelled; the document stays open with its changes |
| Offline mode (CDO) | Edits in the open transaction, not yet committed to the local copy | Commits the transaction to the local copy; does not commit to the server | Rolls back the transaction; the local copy keeps the last save | None held; conflicts are merged later | Close is cancelled; the document stays open with its changes |
| Online (CDO) | Edits in the open transaction | Commits the transaction, releases any locks it holds, and closes it | Rolls back the transaction, releases any locks it holds, and closes it | The user's own (ON-10) are released by the commit or rollback | Close is cancelled; the user can retry, resolve the conflict, or use Save On... to keep the edits in a local file |

- **Offline local saves.** Changes saved locally but not yet committed stay in the workspace after Close and show as pending the next time the document opens. Close never commits to the server.
- **CDO without a connection.** If the connection drops, the open transaction keeps its edits but cannot commit until the server can be reached again; Save, and Close with SAVE, fail with EDOC-602. Save On... (SPI-09) to a local XMI file keeps the edits (CDO engine, Connection lost).
- **Application shutdown.** Shutting down runs Close on every open document, with one prompt that lists each document with unsaved changes.

## Capability matrix

| Capability | Filesystem (XMI) | Offline (Vellum) | Offline (EMFStore) | Offline mode (CDO) | Online (CDO) |
| --- | --- | --- | --- | --- | --- |
| Base SPI (SPI-01 to SPI-11) | Yes | Yes | Yes | Yes | Yes |
| Moving documents between engines (Save On..., Open From...) | Yes | Yes | Yes | Yes | Yes |
| Generated NOSSC menus and toolbars | Yes | Yes | Yes | Yes | Yes |
| Large-model strategy | Tessera partitioning | Its own mechanism (EMFStore-NG) | Whole model in memory; paged updates | On-demand loading from the local copy | On-demand loading |
| Multi-user sharing | No | Yes | Yes | Yes | Yes |
| Works disconnected | Yes | Yes | Yes | Yes | No |
| Conflict handling | None | Merge after the fact | Merge after the fact | Merge after the fact | Refused at commit |
| Blobs and images | Yes | Yes | Yes | Yes | Yes |
| Version history | No | Yes | Yes | On the server, through the online mode | Yes, through audit views (ON-06) |
| Branches | No | Not specified | Not specified | `MAIN` only | Yes (ON-06) |
| Queries run on the server | No | Not specified | No | No | Yes, in OCL (ON-05) |
| Authentication and access control | File permissions only | Yes | Yes | Yes | Yes |
| Element state (SH-08) | No | Yes | Yes | Yes | Yes |
| Conflict details and resolution (SH-09) | No | Yes | Not yet | Yes | Yes |
| Element locks (ON-10) | No | No | No | No | Yes |
| Change notification | No | Pushed while connected; Out of date overlay | Polls while connected; Out of date overlay | Pushed while connected; Out of date overlay | Yes |
| Actions beyond NOSSC | No | Checkout, Share, Commit, Update, Sync | Checkout, Share, Commit, Update, Sync | Checkout, Commit, Update, Sync, Rollback | Commit, Rollback |
