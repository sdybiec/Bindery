# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.
- [ ] **Resolving conflicts in the UI (SH-09).** The engines resolve conflicts through `getConflicts().resolve`, but no spec describes a view or dialog that lists them and lets the user choose Keep Mine or Keep Theirs. Until one is decided, an Update or Sync that conflicts shows EDOC-702, and its editor marks the elements in conflict. Decide what the UI offers, and whether it opens on its own after EDOC-702.
- [ ] **EMFStore 1.9.0.** EMFStore's last release is 1.9.0 (May 2017). Its client bundles' requirements fall within what Eclipse 2025-09 provides; its server needs `javax.servlet` 3.x. Decide whether Bindery builds the EMFStore engine on it, or drops the engine.

## Platform and dependencies

- [ ] **Bindery in the browser.** Sapwood brings EMF to TypeScript (00-overview.md, Sapwood). Decide whether Bindery offers the EDocument API to browser apps over Sapwood, and if so: which actions and engines it covers (XMI files first, or Vellum first, since Vellum already has a browser client); whether it lives in Bindery, in Vellum or on its own; and how its conflict resolution (SH-09) follows Vellum's browser client. Revisit once Sapwood publishes its packages and EMFStore-NG's ADR 0022 passes its first phase.

- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. CDO replaces the objects in the transaction (02-engines.md, CDO engine). Vellum upgrades on checkout (02-engines.md, Vellum engine); confirm with EMFStore-NG that the server accepts a commit of the upgraded model, so upgraded Vellum documents need not open read-only.
- [ ] **Vellum blobs in memory (SH-05).** Vellum's `BlobService` reads and caches whole blobs as `byte[]`, and attached content not yet uploaded lives only in a 64 MiB in-memory cache, so large attachments sit in memory and unsent ones don't survive a restart. Decide with EMFStore-NG whether it streams and persists them.
- [ ] **Unreferenced attachment content (FS-04).** XMI Save never deletes attachment content, because finding content no value refers to means reading every value, and for a partitioned document every partition. Decide whether Bindery offers an explicit step that removes it, and when it runs.
