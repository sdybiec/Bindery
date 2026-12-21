# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.

- **State overlays (04-icons.md, State overlays).** `CdoOverlayProvider` draws only the lock overlays, never Out of date. `04-icons.md` lists an EMFStore UI bundle, `com.humanfactor.emf.bindery.engine.emfstore.ui`, that doesn't exist, so EMFStore documents get no overlays or commands.
- **Version history (ON-06, OFF-05).** The capability table in `02-engines.md` gives Vellum and EMFStore version history, but only `CdoDocument` overrides `getHistory()`; Vellum and EMFStore documents return null.
- **EDOC-105 Already open.** The catalog has the code for every engine, but no desktop engine raises it; only the browser's `@humanfactor/bindery-web` does. Either the desktop engines refuse opening an open document with it, or the catalog says it's browser only.
- **Vellum commit comment (ON-06, OFF-01).** `02-engines.md` (Commit comments) has Save and Commit take `EDocument.OPTION_COMMIT_COMMENT`, ignored only by engines without history. Vellum's Commit and Sync ignore it and always record "Committed by Bindery"; CDO and EMFStore use it.
