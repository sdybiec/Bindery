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

- [ ] **Answering warnings.** Warnings such as EDOC-103, EDOC-202 and EDOC-801 let an action continue after the user agrees. Decide how the caller gives that answer partway through an action: a callback the caller passes in, an option set before retrying, or the interaction providers below. Until then, an engine that meets a warning stops the action, changes nothing, and throws an `EDocumentException` with the warning's code. The XMI engine does this for EDOC-103 and EDOC-403, and does not yet report EDOC-303.
- [ ] **Save On... and the original.** Decide whether the original document stays open after Save On... (SPI-09), and whether its editor switches to the new document. `EDocument.saveOn` returns the new document and leaves this undecided.

## Platform and dependencies

- [ ] **Cambium dependency.** Cambium 1.0.0 is on Maven Central as OSGi bundles (`com.humanfactor.emf:emodel`, `com.humanfactor.emf.emodel.evolutionbuilder`, `com.humanfactor.emf.util.projectmap`), so a Tycho target platform can take them from a Maven location. Cambium also builds a p2 site, which is not hosted yet. Decide which Bindery uses, and pin 1.0.0: Cambium's private 4.2.x releases sort higher.
- [ ] **Asking before an upgrade (SPI-05, EDOC-202).** Cambium upgrades silently on load through `UpgradingURIConverter`. EDOC-202 asks the user first and offers to open read-only. Proposal: the engine calls `IModelUpgrader.needsUpgrade(contentType)` before loading and installs the converter only after the user agrees.
- [ ] **Upgrade errors (EDOC-203, EDOC-204).** Cambium's exceptions (`ModelEvolutionException`, `ModelValidationException`, `MigrationCancelledException`) carry a message but not the failing step that EDOC-203's `{step}` needs, and Cambium doesn't report a document newer than the newest known version (EDOC-204). Decide whether Cambium adds both, or Bindery works them out itself.
- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. Decide how SPI-05 works for CDO, and for Vellum and EMFStore depending on how they store documents.
- [ ] **Upgrading partitioned documents (FS-03).** Cambium migrates a whole document in memory. Upgrading a Tessera document one partition at a time is in Cambium's out-of-core design, but isn't built. Decide what Bindery does with a partitioned document that needs an upgrade until it is.
- [ ] **EMF Transaction.** EDocument builds its editing domains on EMF Transaction (`TransactionalEditingDomain`). SPI-06 names only `AdapterFactoryEditingDomain`. Decide whether Bindery requires, allows, or drops EMF Transaction.
- [ ] **MonitorableCommandStack.** SPI-06 names `MonitorableCommandStack`, which neither EMF nor EDocument defines; EDocument has `MonitoredCommandStack`. Decide whether Bindery defines this type in `com.humanfactor.bindery.core`, and what it adds to `BasicCommandStack`.

## EDocument behavior the spec doesn't describe

The EDocument framework has these features. Add each to the spec or decide to drop it before porting the code behind it.

- [ ] **Interaction providers.** EDocument keeps user prompts (choose a URI, confirm close, show an error) behind provider interfaces, with dialog, command-line, and fixed-URI versions. This lets the core run headless and in tests.
- [ ] **Document events.** Listeners for created, opened, saved, about to close, closed, storage type changed, updated, and committed.
- [ ] **Object state.** `getObjectState` reports each element as new, clean, dirty, in conflict, or a proxy, for decorations on shared engines. Compare with the overlays in [04-icons.md](04-icons.md).
- [ ] **Autosave.** A state machine saves documents automatically.
- [ ] **Recent documents.** A File menu list of recently opened documents, across engines.
- [ ] **Credentials and connection settings.** How shared engines ask for a server address and sign-in, and whether credentials are remembered. Relates to EDOC-501 and EDOC-503.
