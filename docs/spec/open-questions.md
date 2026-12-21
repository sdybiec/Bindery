# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies



## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.

- **CDO offline Commit from the UI (ON-09, OFF-01).** `CdoCommandHandler.Commit` commits only when `isSaveNeeded()`. A CDO offline document whose changes are saved but not yet sent (`isCommitNeeded()`) has nothing to save, so the Commit command does nothing and those changes can't be committed from the UI.
- **Version history (ON-06, OFF-05).** The capability table in `02-engines.md` gives Vellum and EMFStore version history, but only `CdoDocument` overrides `getHistory()`; Vellum and EMFStore documents return null.
- **What the feature installs.** `com.humanfactor.emf.bindery.feature` installs the core, UI, XMI, CDO, CDO UI, Vellum and Vellum UI bundles. `00-overview.md` says it installs the core, UI and XMI engine, and the README's Building section names CDO but not Vellum. The CDO offline and EMFStore bundles are in the p2 repository but not the feature.
- **How a genmodel names the types package (FS-04, Modeling).** `02-engines.md` has a model's GenModel list `platform:/plugin/com.humanfactor.emf.bindery.core/model/types.genmodel` among its used gen packages. The showcase's `library.genmodel` uses a relative href (`../../../plugin/com.humanfactor.emf.bindery.core/model/types.genmodel#//types`). Either works with EMF's generator inside Eclipse; the spec should say which to use, or that both are fine.
- **Stale Javadoc (FS-04).** `XmiDocumentEngine`'s class Javadoc says "Not yet here: attachments (FS-04)", but the XMI engine keeps attachments.
- **EDOC-105 Already open.** The catalog has the code for every engine, but no desktop engine raises it; only the browser's `@humanfactor/bindery-web` does. Either the desktop engines refuse opening an open document with it, or the catalog says it's browser only.
- **Vellum commit comment (ON-06, OFF-01).** `02-engines.md` (Commit comments) has Save and Commit take `EDocument.OPTION_COMMIT_COMMENT`, ignored only by engines without history. Vellum's Commit and Sync ignore it and always record "Committed by Bindery"; CDO and EMFStore use it.

The spec says nothing on these, so the code decided them; record or change each:

- **`removeUnused()` on a closed or read-only document (FS-04).** It throws `IllegalStateException`, not an EDOC code.
- **Logging failures.** The UI shows failures in dialogs but never writes them to Eclipse's Error Log, so an operator has no record of them (operator troubleshooting on the doc site says so).

Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
