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

- [ ] **Cambium dependency.** Cambium 1.0.0 is on Maven Central as OSGi bundles (`com.humanfactor.emf:emodel`, `com.humanfactor.emf.emodel.evolutionbuilder`, `com.humanfactor.emf.util.projectmap`), so a Tycho target platform can take them from a Maven location. Cambium also builds a p2 site, which is not hosted yet. Decide which Bindery uses, and pin 1.0.0: Cambium's private 4.2.x releases sort higher.
- [ ] **Asking before an upgrade (SPI-05, EDOC-202).** Cambium upgrades silently on load through `UpgradingURIConverter`. EDOC-202 asks the user first and offers to open read-only. Proposal: the engine calls `IModelUpgrader.needsUpgrade(contentType)` before loading and installs the converter only after the user agrees.
- [ ] **Upgrade errors (EDOC-203, EDOC-204).** Cambium's exceptions (`ModelEvolutionException`, `ModelValidationException`, `MigrationCancelledException`) carry a message but not the failing step that EDOC-203's `{step}` needs, and Cambium doesn't report a document newer than the newest known version (EDOC-204). Decide whether Cambium adds both, or Bindery works them out itself.
- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. Decide how SPI-05 works for CDO, and for Vellum and EMFStore depending on how they store documents.
- [ ] **Upgrading partitioned documents (FS-03).** Cambium migrates a whole document in memory. Upgrading a Tessera document one partition at a time is in Cambium's out-of-core design, but isn't built. Decide what Bindery does with a partitioned document that needs an upgrade until it is.
- [ ] **Tessera release.** Tessera 2.0 is still in development; its API is stable enough to build on, so Bindery vendors a build of it (FS-03). Decide when Bindery moves to a released 2.0.0 from Maven Central, and refresh the vendored build with `tools/vendor_tessera.py` when the Tessera API changes until then.
- [ ] **Partition descriptor format (FS-03).** Decide what the descriptor file holds (at least the partition folder and the root partition's ID; perhaps a format version for SPI-05), its file extension, and how the engine tells a descriptor from a plain XMI document when opening.
- [ ] **When a document becomes partitioned (FS-03).** Proposal: New and Save As... write a partitioned document when its content type has registered boundaries; Open never rewrites a plain XMI document as partitioned. Decide whether users can partition or unpartition an existing document, and whether Save On... to an XMI URI keeps partitioning.
- [ ] **Editing a partitioned document (FS-03, SPI-06).** Tessera evicts and saves partitions at the end of each operation, so commands should run inside `manager.operation()`. Decide whether the editing domain's command stack wraps each command, undo, and redo in an operation (see MonitorableCommandStack below).
- [ ] **Partition conflicts (FS-03).** Tessera throws `ConflictException` when a partition changed on disk since it was loaded. Decide which EDOC code it maps to: EDOC-403 (changed on disk) fits, but its message names the document, not the partition.
- [ ] **EMF Transaction.** EDocument builds its editing domains on EMF Transaction (`TransactionalEditingDomain`). SPI-06 names only `AdapterFactoryEditingDomain`. Decide whether Bindery requires, allows, or drops EMF Transaction.
- [ ] **MonitorableCommandStack.** SPI-06 names `MonitorableCommandStack`, which neither EMF nor EDocument defines; EDocument has `MonitoredCommandStack`. Decide whether Bindery defines this type in `com.humanfactor.bindery.core`, and what it adds to `BasicCommandStack`.

## EDocument behavior the spec doesn't describe

The EDocument framework has these features. Add each to the spec or decide to drop it before porting the code behind it.

- [ ] **Interaction providers.** EDocument keeps user prompts (choose a URI, confirm close, show an error) behind provider interfaces, with dialog, command-line, and fixed-URI versions. This lets the core run headless and in tests. Warnings are now answered by a warning handler ([03-errors.md](03-errors.md#rules-for-every-error)); decide whether the other prompts need providers.
- [ ] **Document events.** Listeners for created, opened, saved, about to close, closed, storage type changed, updated, and committed.
- [ ] **Object state.** `getObjectState` reports each element as new, clean, dirty, in conflict, or a proxy, for decorations on shared engines. Compare with the overlays in [04-icons.md](04-icons.md).
- [ ] **Autosave.** A state machine saves documents automatically.
- [ ] **Recent documents.** A File menu list of recently opened documents, across engines.
- [ ] **Credentials and connection settings.** How shared engines ask for a server address and sign-in, and whether credentials are remembered. Relates to EDOC-501 and EDOC-503.
