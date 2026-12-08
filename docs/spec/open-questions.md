# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.
- [ ] **EMFStore large models.** Decide how the EMFStore engine meets OFF-07.
- [ ] **EMFStore change notification.** Decide whether EMFStore pushes changes while connected, as Vellum does.
- [ ] **EMFStore actions.** Check the Checkout, Share, Commit, Update, and Sync descriptions against EMFStore.

## Platform and dependencies

- [ ] **Upgrading on engines that don't load from files.** `UpgradingURIConverter` upgrades an XMI stream as it loads. CDO stores objects on the server under the package version they were committed with, so the converter doesn't apply. CDO replaces the objects in the transaction (02-engines.md, CDO engine). Decide how SPI-05 works for EMFStore. Vellum upgrades on checkout (02-engines.md, Vellum engine); confirm with EMFStore-NG that the server accepts a commit of the upgraded model, so upgraded Vellum documents need not open read-only.
- [ ] **Vellum blobs in memory (SH-05).** Vellum's `BlobService` reads and caches whole blobs as `byte[]`, and attached content not yet uploaded lives only in a 64 MiB in-memory cache, so large attachments sit in memory and unsent ones don't survive a restart. Decide with EMFStore-NG whether it streams and persists them.
- [ ] **Unreferenced attachment content (FS-04).** XMI Save never deletes attachment content, because finding content no value refers to means reading every value, and for a partitioned document every partition. Decide whether Bindery offers an explicit step that removes it, and when it runs.
