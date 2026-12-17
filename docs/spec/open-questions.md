# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.
- [ ] **EMFStore 1.9.0.** EMFStore's last release is 1.9.0 (May 2017). Its client bundles' requirements fall within what Eclipse 2025-09 provides; its server needs `javax.servlet` 3.x. Decide whether Bindery builds the EMFStore engine on it, or drops the engine.

## Platform and dependencies

- [ ] **Bindery in the browser.** Sapwood brings EMF to TypeScript (00-overview.md, Sapwood). Decide whether Bindery offers the EDocument API to browser apps over Sapwood, and if so: which actions and engines it covers (XMI files first, or Vellum first, since Vellum already has a browser client); whether it lives in Bindery, in Vellum or on its own; and how its conflict resolution (SH-09) follows Vellum's browser client. Revisit once Sapwood publishes its packages and EMFStore-NG's ADR 0022 passes its first phase.

- [ ] **Vellum blobs in memory (SH-05).** Vellum's `BlobService` reads and caches whole blobs as `byte[]`, and attached content not yet uploaded lives only in a 64 MiB in-memory cache, so large attachments sit in memory and unsent ones don't survive a restart. Decide with EMFStore-NG whether it streams and persists them.
- [ ] **Undo across eviction (FS-03).** With an eviction budget, the undo history keeps objects whose partitions Save lets Tessera evict, and Tessera checks this only under EMF Transaction, which Bindery doesn't use. Decide how Undo and Redo reach live objects: hold the history's partitions in memory up to a limit (a Tessera change: Tessera already does this under EMF Transaction), re-resolve each command's objects before Undo and Redo, or clear the history when a partition it touched is evicted. Decide after running Bindery's scripts through Tessera's eviction test kit.
- [ ] **Unreferenced attachment content (FS-04).** XMI Save never deletes attachment content, because finding content no value refers to means reading every value, and for a partitioned document every partition. Decide whether Bindery offers an explicit step that removes it, and when it runs.
