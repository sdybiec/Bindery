# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.

## Platform and dependencies

- [ ] **Bindery in the browser.** Sapwood brings EMF to TypeScript (00-overview.md, Sapwood). Decide whether Bindery offers the EDocument API to browser apps over Sapwood, and if so: which actions and engines it covers (XMI files first, or Vellum first, since Vellum already has a browser client); whether it lives in Bindery, in Vellum or on its own; and how its conflict resolution (SH-09) follows Vellum's browser client. Sapwood's packages are published (`@emf-sapwood/*` 0.1.0); revisit once EMFStore-NG's ADR 0022 passes its first phase.

- [ ] **Vellum blobs in memory (SH-05).** Vellum's `BlobService` reads and caches whole blobs as `byte[]`, and attached content not yet uploaded lives only in a 64 MiB in-memory cache, so large attachments sit in memory and unsent ones don't survive a restart. Decide with EMFStore-NG whether it streams and persists them.
