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

- [ ] **Out-of-core upgrades of partitioned documents (FS-03, SPI-05).** Cambium 1.1's `emodel-partitioning` upgrades a Tessera model one partition at a time, so memory follows the largest partition, not the whole model. It is a plain jar, not in Cambium's Eclipse features, and depends on Tessera 1.1.2, while Bindery uses Tessera 2.0. It also refuses steps that don't declare their locality, and needs an ID on every partition root. Decide whether Cambium ships it as an OSGi bundle on Tessera 2.0, and whether Bindery then uses it for every partitioned upgrade or only above a size, keeping the whole-model upgrade for evolutions whose steps aren't all local.
- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. Decide how SPI-05 works for CDO, and for Vellum and EMFStore depending on how they store documents.
- [ ] **Tessera release.** Tessera 2.0 is still in development; its API is stable enough to build on, so Bindery vendors a build of it (FS-03). Decide when Bindery moves to a released 2.0.0 from Maven Central, and refresh the vendored build with `tools/vendor_tessera.py` when the Tessera API changes until then.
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
