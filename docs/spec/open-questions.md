# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

- [ ] **Error catalog.** Review the draft codes, messages, and engine coverage in [03-errors.md](03-errors.md).
- [ ] **Close behavior.** Confirm the proposed behaviors in [Closing with unsaved changes](02-engines.md#closing-with-unsaved-changes) for the filesystem and offline engines.

## Platform and dependencies

- [ ] **Vellum in the browser.** Bindery's browser API has an XMI engine (05-browser.md). Its Vellum engine, on `@vellum/sapwood` (EMFStore-NG ADR 0022), waits until `@vellum/client` is published. Decide then where it lives (Bindery's `web/` package, or a package in EMFStore-NG that Bindery's API loads), and how SH-09 conflict resolution looks in a browser app. Upgrading in the browser waits on ADR 0022 §9.5.

