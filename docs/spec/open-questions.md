# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for each engine.
- [ ] **Generated actions.** Decide whether generated editors also add Save On... and Open From... to menus and toolbars, now that both are in the base SPI.
- [ ] **Vellum actions.** Check the Checkout, Share, Commit, Update, and Sync descriptions against EMFStore-NG.
- [ ] **EMFStore large models.** Decide how the EMFStore engine meets OFF-07.
- [ ] **EMFStore change notification.** Decide whether EMFStore pushes changes while connected, as Vellum does.
- [ ] **EMFStore actions.** Check the Checkout, Share, Commit, Update, and Sync descriptions against EMFStore.
- [ ] **License.** Choose a license for the repository; EPL-2.0 is the usual choice for Eclipse projects. Before porting any file from EDocument, check its license: some carry third-party headers (CDO, EMFStore, IBM, BestSolution, Nuxeo), and the Nuxeo files may not be under EPL.

## EDocument API

- [ ] **Save On... and the original.** Decide whether the original document stays open after Save On... (SPI-09), and whether its editor switches to the new document. `EDocument.saveOn` returns the new document and leaves this undecided.

## Platform and dependencies

- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. Decide how SPI-05 works for CDO, and for Vellum and EMFStore depending on how they store documents.
- [ ] **Attachments on Vellum (SH-05).** Vellum's blob garbage collector keeps a blob only while a `File` node in some retained version refers to it (EMFStore-NG, `vellum-rcp-file-attachments.md` §7), so content that only a model attribute of the `Attachment` type refers to would be collected. Decide with EMFStore-NG how its reachability learns those values. Vellum's `BlobService` also reads and caches whole blobs as `byte[]`, so large attachments sit in memory until it streams.
- [ ] **Attachments on CDO (SH-05).** CDO stores large objects as `CDOBlob` values, identified by a digest (SHA-1 by default) and size, with a client cache keyed by them. Decide whether the CDO engine keeps Bindery attachment content as `CDOBlob`s in a repository table keyed by Bindery's digest, with the attribute holding the reference text, or asks CDO models to use CDO's own `Blob` type, which ties the metamodel to CDO. A spike should settle it when the CDO engine starts, including whether its garbage collection keeps content the table refers to.
- [ ] **Unreferenced attachment content (FS-04).** XMI Save never deletes attachment content, because finding content no value refers to means reading every value, and for a partitioned document every partition. Decide whether Bindery offers an explicit step that removes it, and when it runs.
- [ ] **EMF Transaction.** EDocument builds its editing domains on EMF Transaction (`TransactionalEditingDomain`). SPI-06 names only `AdapterFactoryEditingDomain`. Decide whether Bindery requires, allows, or drops EMF Transaction.
- [ ] **MonitorableCommandStack.** SPI-06 names `MonitorableCommandStack`, which neither EMF nor EDocument defines; EDocument has `MonitoredCommandStack`. Decide whether Bindery defines this type in `com.humanfactor.bindery.core`, and what it adds to `BasicCommandStack`. For a partitioned document, the stack also runs each command in a Tessera operation (FS-03).

## EDocument behavior the spec doesn't describe

The EDocument framework has these features. Add each to the spec or decide to drop it before porting the code behind it.

- [ ] **Interaction providers.** EDocument keeps user prompts (choose a URI, confirm close, show an error) behind provider interfaces, with dialog, command-line, and fixed-URI versions. This lets the core run headless and in tests. Warnings are now answered by a warning handler ([03-errors.md](03-errors.md#rules-for-every-error)); decide whether the other prompts need providers.
- [ ] **Document events.** Listeners for created, opened, saved, about to close, closed, storage type changed, updated, and committed.
- [ ] **Object state.** `getObjectState` reports each element as new, clean, dirty, in conflict, or a proxy, for decorations on shared engines. Compare with the overlays in [04-icons.md](04-icons.md).
- [ ] **Autosave.** A state machine saves documents automatically.
- [ ] **Recent documents.** A File menu list of recently opened documents, across engines.
- [ ] **Credentials and connection settings.** How shared engines ask for a server address and sign-in, and whether credentials are remembered. Relates to EDOC-501 and EDOC-503.
