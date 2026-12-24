# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.

- **Vellum: Open can lose saved changes (OFF-01, EDOC-705).** 02-engines.md says a local copy with saved changes opens as last saved, and that a copy from another history keeps its changes. With the server reachable and its history different from the copy's, Open instead shows a fresh checkout and reports nothing, and the next Save overwrites the saved changes. Found by the prototypes for [07-admin.md](07-admin.md) ("Fix first"). To decide: fail Open with EDOC-705, or open the copy and refuse only Commit, Update and Sync, as happens after an offline Open.
- **Vellum: a missing project isn't EDOC-101.** Open with a local copy, Update, Commit and Sync report EDOC-301 or EDOC-401 when the project was deleted on the server. With a local copy that has saved changes, Open can't show them.
- **CDO: a document deleted by another user (SPI-11).** The open document loses its root and any unsaved changes, `EDocumentListener` has no event that says it was deleted, and Save reports EDOC-701 if there were changes. The spec doesn't say what should happen.

Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Business keys ([06-keys.md](06-keys.md)).** How engines use `eKeys` to find elements that share a key, and what users can do about them. The page is a proposal and lists the decisions to make.
