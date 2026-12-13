# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.
- [ ] **EMFStore 1.9.0.** EMFStore's last release is 1.9.0 (May 2017). Its client bundles' requirements fall within what Eclipse 2025-09 provides; its server needs `javax.servlet` 3.x. Decide whether Bindery builds the EMFStore engine on it, or drops the engine.

## Platform and dependencies

- [ ] **Vellum blobs in memory (SH-05).** Vellum's `BlobService` reads and caches whole blobs as `byte[]`, and attached content not yet uploaded lives only in a 64 MiB in-memory cache, so large attachments sit in memory and unsent ones don't survive a restart. Decide with EMFStore-NG whether it streams and persists them.
- [ ] **Unreferenced attachment content (FS-04).** XMI Save never deletes attachment content, because finding content no value refers to means reading every value, and for a partitioned document every partition. Decide whether Bindery offers an explicit step that removes it, and when it runs.
