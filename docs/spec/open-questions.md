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

## Platform and dependencies

- [ ] **Java version.** Decide whether bundles require JavaSE-17 or JavaSE-21 (`Bundle-RequiredExecutionEnvironment`). The README badge says 21.
- [ ] **Cambium integration.** Decide how Bindery consumes Cambium (p2 repository or Maven artifact) and which Cambium API the engines call for SPI-05.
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
