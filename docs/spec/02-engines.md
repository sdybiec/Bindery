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
  - *One partition at a time.* If the upgrader is a Cambium evolution and Cambium's out-of-core driver (`PartitionedMigrationDriver`, in `com.humanfactor.emf.emodel.partitioning`) accepts every step from the document's version to the newest, Open copies the partition folder to `Orders.library.partitions.upgrading/`, and the driver upgrades the copy there, so memory follows the largest partition, not the whole model. The driver accepts steps that declare `@MigrationLocality` L0 or L1. It refuses steps that declare L2 or L3, and steps that declare nothing, unless the application has called `XmiUpgrading.setUndeclaredSteps` with L0 or L1 for that evolution's newest content type. The partitions keep their files and their objects keep their IDs, so references from other documents into them still resolve. A failure fails Open (EDOC-203, or EDOC-202 if cancelled) and deletes the copy. The first Save writes the edits made since Open into the upgrade folder and rewrites the descriptor with the new content type and that folder; Close without saving deletes the upgrade folder.
  - *Whole.* Otherwise Open loads every partition at the old version, with the old version's packages from Cambium, and Cambium upgrades the whole model in memory, so it needs memory for the whole model, as upgrading a plain document does. Open writes nothing. The first Save partitions the model again under the new version's boundaries into `Orders.library.partitions.upgrading/` and rewrites the descriptor with the new content type and that folder. Re-partitioning gives partitions new IDs, so references from other documents into the old partitions report EDOC-303.
  - *After the first Save.* Up to the rewritten descriptor, a failure leaves the original document intact. Then the old folder is renamed as a backup named after the old version, `Orders.library.partitions.1.0.0/` (with `-2` and so on if that is taken), the new folder takes the usual name, and the descriptor is rewritten again. If a rename fails, the document stays valid in the folder its descriptor names. Bindery does not delete backups; removing them is the user's choice. The namespace hides the upgrade folder, the driver's work folder and backups as it hides partition folders. Save As... of an upgraded document writes the new version to the new document and leaves the original descriptor and folder as they were.
  - Bindery does not upgrade each partition as Tessera loads it, because that leaves partitions of several versions on disk, and a document has one content type (SPI-08).
- **Editing.** Every command the editing domain's command stack executes, undoes, or redoes runs inside one Tessera operation (`manager.operation()`), so Tessera maintains the partitions at the end of each.
- **Errors.** A missing partition file is EDOC-304. A partition that changed on disk after the document read it is EDOC-403, whether Bindery finds the change before saving or Tessera reports it with a `ConflictException` while saving. Tessera cannot overwrite a conflicting partition, so a conflict Tessera reports cancels the save.
- **Close** releases the model from Tessera, after saving if asked to.
- **Tessera.** Bindery uses Tessera 2.0 as the OSGi bundle `com.humanfactor.emf.partitioning`, which the target platform takes from Maven Central (`com.humanfactor.emf:partitioning`, pinned to 2.0.0). Bundles require it with the range `[2.0.0,3.0.0)`.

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

**Sign-in (SH-07).** A shared engine asks an `EDocumentCredentialProvider` for credentials when its server needs a sign-in (EDOC-501) or a session expires (EDOC-503); `EDocument.OPTION_CREDENTIAL_PROVIDER` passes one to New, Open and Save On.... The engine passes its ID, the server's display address and, when known, the last user name; the provider returns a user name and a secret, such as a password or token, or nothing when the user cancels, which fails the action with the error it answered. The provider in `com.humanfactor.bindery.ui` shows a sign-in dialog with a Remember password check box, cleared by default. Only a password the user chose to remember is kept, in Eclipse secure storage under the engine ID, server and user name, and it is offered before the dialog next time; a refused remembered password is deleted and the dialog shown. Session tokens are never stored. Without a provider, an engine fails with EDOC-501.

**Element state (SH-08).** `EDocument.getObjectState(EObject)` returns `NEW` (added since the last commit), `CLEAN`, `CHANGED` (changed since the last commit), `CONFLICT` (an Update left it to resolve), or `NOT_LOADED` (a proxy the engine has not fetched), as an `EDocumentObjectState`. Engines that don't track sharing, such as XMI, return null, and so may a shared engine for objects outside the document. Editors show the states with the element overlays in [04-icons.md](04-icons.md#element-overlays).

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

Vellum's mapping is below (Vellum engine, Actions). The EMFStore descriptions are a first pass and should be checked against EMFStore.

### Vellum engine

`VellumDocumentEngine` uses the EMF client of [EMFStore-NG](https://github.com/sdybiec/EMFStore-NG) (`EmfWorkspace` and `EmfWorkspaceProject` in `repository-clientkit-emf`).

**URIs (SPI-02).** A Vellum document's URI is `vellum://<server>/<project>/<model>`: the server's host, and port if not 8080, then the project ID and the model, each segment percent-encoded. For now a document is a whole project holding one model, and the model segment is the project ID, as in `vellum://models.example.com/orders/orders`; any other model segment fails with EDOC-101. Projects that hold several models in folders aren't opened yet; when they are, the model segment becomes the model's path in the project's structure tree, and URIs written today keep naming the same document. The engine reaches `vellum://<server>` at `http://<server>`; an application can give the engine a `VellumDocumentEngine.Connector` to connect another way, such as over HTTPS. The namespace (SPI-01) lists each server's projects as documents. Its roots are the servers, `vellum://<server>`, that the application names with `VellumDocumentEngine.addServer` or that a document was created or opened on. Vellum's own `vellum:` form, which names no server, is converted to and from it inside the engine and never reaches Bindery's API. The display name is the model's name.

**Metamodel.** The engine declares the root's package namespace URI to EMFStore-NG (`EmfWorkspace.declaring`). New records it with the project on the server, and every Commit and Sync carries it, so the server refuses a commit from a different metamodel than the one the project records; Save then fails with EDOC-401, naming the refusal. Open looks the recorded URI up in the package registry; a project whose metamodel isn't installed fails with EDOC-201. A project shared without a recorded metamodel accepts any.

**Local workspace.** The engine keeps each document's local copy in its workspace folder, one folder per server and project. An application can choose the folder; by default it is the engine bundle's data area. Next to each copy, a record names the version the copy holds and its history, written after the copy so that a copy whose writing was cut off is never used. Beside them, `attachments/pending` holds attachment content the server hasn't received and `attachments/cache` content it has, one file per digest.

**Actions.** Each action maps onto Vellum's client as below. The document's local copy is a pair of files in the local workspace: the model as last saved, and beside it the operations it holds that the server hasn't received (`keepWithPending`). Save writes that pair and commits nothing, so it works without the server, and saved changes stay pending until Commit. Close with Discard writes nothing, so the next Open resumes the copy as last saved. Edits made since the last Save are lost if the application stops without closing, as with the XMI engine. Vellum's `revert()` discards every uncommitted operation, saved or not, so Close never uses it.

| Action | Vellum |
| --- | --- |
| New | Shares a new project seeded with the root element (`EmfWorkspace.share`) |
| Open | Resumes the local copy if there is one, with its saved changes pending (`resume`), or checks out the model (`checkout`). Without the server, the local copy opens as last saved, and the first Commit, Update or Sync confirms with the server that the copy's history is the server's before it sends anything; a copy from another history fails with EDOC-705, sends nothing, and keeps its changes |
| Save | Writes the local copy and its pending operations (`keepWithPending`); commits nothing |
| Save As... | Shares a copy of the model, with its unsaved and uncommitted changes, as a new project on the same server, or, after asking (EDOC-103), commits it as an existing project's next version. The document then shows the new project; the original's local copy keeps its last save. Another server's URI fails with EDOC-102: that is Save On... |
| Close, Discard | Releases the copy without writing it (`close()`); the local copy keeps the last save, with its changes pending |
| Checkout | Checks out a model from the server into the local workspace |
| Share | Publishes a local document to the server for the first time (`share`) |
| Commit | Saves, then sends the pending changes as a new version (`commit`); a stale base is rejected, and the user runs Update first |
| Update | Brings in the server's newer versions (`update`); a conflict leaves the copy untouched and opens conflict resolution |
| Sync | Update, then Commit, while the server holds the project (`sync`) |

**Element state (SH-08).** The engine works out each element's state from the operations the server hasn't received, saved or not: an element a pending operation created is `NEW`, one a pending operation changed is `CHANGED`, and the rest are `CLEAN`, so states survive Save, Close and Open and clear on Commit. An element is never `CONFLICT`, because an Update that conflicts leaves the copy untouched (EDOC-702) until conflict resolution is offered, and never `NOT_LOADED`, because the engine loads the whole model.

**Upgrading (SPI-05).** When Open finds a model stored under an older version of its metamodel, the engine asks first (EDOC-202), as the XMI engine does, then upgrades the checked-out copy with Cambium through Vellum's upgrade-on-checkout hook (`WorkspaceActions.upgradeOnCheckout`), which upgrades the model's XMI stream. Until EMFStore-NG confirms that the server accepts a commit of an upgraded model rather than refusing it for metamodel skew, the upgraded document opens read-only ([open-questions.md](open-questions.md)); after that, it opens writable and needs a save.

**Attachments (SH-05).** The engine keeps each attachment's content as a Vellum blob, which Vellum names by the same SHA-256 digest, so identical content is stored once. Each digest the model uses is named by a `File` node beside the model (`EmfWorkspaceProject.files()`), which keeps the blob through Vellum's blob garbage collection; the node isn't part of the model, so the attribute holds the value's reference text (FS-04, Text form) and models move between engines with Save On.... Save names each new digest with a node and keeps the content in the local workspace, so it works without the server; Commit and Sync upload that content first, then commit. Reading content the local workspace doesn't have fetches it from the server and keeps a copy. New, Save As... and Save On... into Vellum store the model's content too, New as a second version after the project it shares. Save fails with EDOC-404 if some value's content isn't at hand. Removing content no value refers to is the open question on unreferenced attachment content.

**Client library.** The engine requires EMFStore-NG's client bundles, built from the EMFStore-NG commit that `releng/emfstore-ng.ref` pins until Vellum releases (00-overview.md, Platform). Its tests start EMFStore-NG's server in process (`ServerLauncher`) and connect to it over HTTP.

## Online sharable engine (CDO)

An online sharable engine assumes a reliable connection to its server and gives ACID-like transactions. It extends the base SPI and the shared features with the requirements below.

| ID | Requirement |
| --- | --- |
| ON-01 | Groups each user's edits into a transaction that commits or rolls back as one unit. |
| ON-02 | Refuses commits that conflict with changes already committed, and reports locks other users hold. |
| ON-03 | Pushes each committed change to every connected client in near real time. |
| ON-04 | Loads objects from the server only when they are needed, so large models need no partitioning. |
| ON-07 | Implements Open and Close by opening and closing server sessions and views. |
| ON-08 | Authenticates users and controls their access to documents. |
| ON-09 | Adds Commit and Rollback beyond NOSSC. Save also commits the current transaction. |

ON-05 (queries run on the server) and ON-06 (past commits and branches) are withdrawn: CDO provides them, but Bindery does not expose them until an application needs them. Their IDs are not reused.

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

**Conflicts and locks (ON-02, SH-02).** The engine uses CDO's optimistic control. A commit that conflicts with changes another user committed first is refused with EDOC-701, and the transaction keeps its changes, so the user can Rollback, or reload and reapply them. Bindery takes no locks itself. A commit refused because another user, through another application, holds a lock on an element it changes fails with EDOC-704, and the Locked by someone else overlay shows locks that others hold; Locked by you shows locks the application took through CDO. Each view has CDO's lock notifications on, so Save sees others' locks as they change and fails with EDOC-704 at once rather than after CDO's lock timeout; the transaction keeps its changes. When CDO reports a lock taken or released, the document's listeners hear `locksChanged` (SPI-11). `{element}` is the element's item label, as the editor shows it (EMF's reflective label for a model without item providers), and `{user}` the user ID the holder's session signed in with, or "another user" if it has none.

**Connection lost (EDOC-602).** A dropped connection leaves each open document as it was: the transaction stays open with its uncommitted changes, and loaded objects can still be read and edited. The next call that needs the server, such as Save, loading an object not yet loaded, or the namespace, connects again once through the engine's `Connector`, signs in again, and reopens the session's transactions, after which other users' commits reach the documents again. If the server still can't be reached, the call fails at once with EDOC-602 rather than waiting, and the document stays open with its changes, so the user can Retry, or Save On... a local file. Signing in again asks the credential provider that New or Open was given, offering the user name that last signed in, because Bindery keeps no password. Rollback and Close with Discard work without the server: the server released the dropped session's locks with it. The engine builds this on the recovering session that CDO's `org.eclipse.emf.cdo.net4j` bundle exports to its friends, which Bindery uses as internal API; CDO's own reconnecting session is TCP-only and retries in a loop inside the call.

**Changes from other users (ON-03, SH-06).** Sessions receive each commit as it happens (CDO passive updates). The document's listeners hear `updated` (SPI-11), and an element whose incoming change conflicts with an uncommitted change is `CONFLICT` (SH-08).

**Element state (SH-08).** `NEW` and `CHANGED` are CDO's new and dirty states, `CONFLICT` is its conflict state, and `NOT_LOADED` is a proxy the transaction has not fetched; other loaded objects are `CLEAN`.

**Commands.** `com.humanfactor.bindery.engine.cdo.ui` adds Commit and Rollback to the File menu, after Save On..., and to the Bindery toolbar, shown while the active editor's document is an open CDO document that isn't read-only. Commit commits, as Save does. Rollback first asks "Discard the uncommitted changes to Orders?" with Roll Back and Cancel, since nothing brings the changes back; with no uncommitted changes, both do nothing. A failure shows the error dialog (SPI-07). The bundle also contributes the CDO engine icon and the lock overlays ([04-icons.md](04-icons.md)).

**Sign-in (ON-08, SH-07).** The session's credentials come from the credential provider; a refused sign-in is EDOC-501.

**Upgrading (SPI-05).** CDO keeps each object under the package version it was committed with, and the repository keeps every version's package. When Open finds a document under an older version of its metamodel, the engine asks first (EDOC-202), as the XMI engine does. Cambium then upgrades an XMI copy of the document in memory, and the upgraded objects replace the old ones in the document's transaction, so the document needs a save and reports `isUpgradeNeeded()`. Save commits the upgrade; Rollback, and Close with Discard, roll it back and leave the document as it was, and `isUpgradeNeeded()` is then false. Read-only (`OPTION_READ_ONLY`) shows the upgraded objects without asking or replacing anything, and Save As... commits them to the new document. A newer version fails Open with EDOC-204, a failed upgrade with EDOC-203, and cancelling the upgrade's progress with EDOC-202, as in the XMI engine. The upgraded objects have new object IDs, so references from other documents into the old ones report EDOC-303, as after the XMI engine's whole upgrade.

**Attachments (SH-05).** The engine keeps each attachment's content as a CDO binary resource named by its SHA-256 digest in the reserved folder `.bindery/attachments` of the repository, which the namespace hides. CDO stores identical content once. The attribute holds the value's reference text (FS-04, Text form), so models need nothing CDO-specific and move between engines with Save On.... CDO deletes no stored content, even when no binary resource refers to it any more; removing content no value refers to is the open question on unreferenced attachment content.

**The Bindery types package.** The engine registers the Bindery types package in each session, so attachment values convert with Bindery's factory. The package has its own class and resource, as a generated package does, because CDO replaces the factory of a dynamic package with its own.

## Closing with unsaved changes

Close never discards changes silently. When a document has unsaved changes, Close asks the user to Save, Discard, or Cancel, and each engine carries out the choice as below. The CDO row is confirmed; the others are proposed and need confirmation.

| Engine | Unsaved means | Save, then close | Discard, then close | Locks | If saving fails |
| --- | --- | --- | --- | --- | --- |
| Filesystem (XMI) | Edits not yet written to disk, in any Tessera partition or attachment | Writes every changed partition and attachment, then unloads | Unloads; files on disk are unchanged | None held | Close is cancelled; the document stays open with its changes |
| Offline (Vellum, EMFStore) | Edits not yet saved to the local workspace | Saves to the local workspace; does not commit to the server | Reverts to the last local save | None held; conflicts are merged later | Close is cancelled; the document stays open with its changes |
| Online (CDO) | Edits in the open transaction | Commits the transaction, releases any locks it holds, and closes it | Rolls back the transaction, releases any locks it holds, and closes it | Bindery takes none; any the application took are released by the commit or rollback | Close is cancelled; the user can retry, resolve the conflict, or use Save On... to keep the edits in a local file |

- **Offline local saves.** Changes saved locally but not yet committed stay in the workspace after Close and show as pending the next time the document opens. Close never commits to the server.
- **CDO without a connection.** If the connection drops, the open transaction keeps its edits but cannot commit until the server can be reached again; Save, and Close with SAVE, fail with EDOC-602. Save On... (SPI-09) to a local XMI file keeps the edits (CDO engine, Connection lost).
- **Application shutdown.** Shutting down runs Close on every open document, with one prompt that lists each document with unsaved changes.

## Capability matrix

| Capability | Filesystem (XMI) | Offline (Vellum) | Offline (EMFStore) | Online (CDO) |
| --- | --- | --- | --- | --- |
| Base SPI (SPI-01 to SPI-11) | Yes | Yes | Yes | Yes |
| Moving documents between engines (Save On..., Open From...) | Yes | Yes | Yes | Yes |
| Generated NOSSC menus and toolbars | Yes | Yes | Yes | Yes |
| Large-model strategy | Tessera partitioning | Its own mechanism (EMFStore-NG) | To be decided | On-demand loading |
| Multi-user sharing | No | Yes | Yes | Yes |
| Works disconnected | Yes | Yes | Yes | No |
| Conflict handling | None | Merge after the fact | Merge after the fact | Refused at commit |
| Blobs and images | Yes | Yes | Yes | Yes |
| Version history | No | Yes | Yes | Yes, through audit views |
| Authentication and access control | File permissions only | Yes | Yes | Yes |
| Element state (SH-08) | No | Yes | Yes | Yes |
| Change notification | No | While connected | To be decided | Yes |
| Actions beyond NOSSC | No | Checkout, Share, Commit, Update, Sync | Checkout, Share, Commit, Update, Sync | Commit, Rollback |
