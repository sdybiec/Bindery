# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.

- **Version history (ON-06, OFF-05).** The capability table in `02-engines.md` gives Vellum version history, but `VellumDocument` doesn't override `getHistory()`, so Vellum documents return null. It waits on a Vellum change that adds commit times to its history, which `EDocumentCommit` needs.
- **Vellum commit comment (ON-06, OFF-01).** `02-engines.md` (Commit comments) has Save and Commit take `EDocument.OPTION_COMMIT_COMMENT`, ignored only by engines without history. Vellum's Commit and Sync ignore it and always record "Committed by Bindery"; CDO and EMFStore use it.

Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
