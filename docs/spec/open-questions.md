# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.

None at the moment.

Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Opening Vellum versions from before a migration (ON-06, SPI-05).** Vellum's `migrate` re-baselines a project at a newer version of its metamodel with a version of no operations, and the versions before it stay in the history, stored under the older version. `EDocumentHistory.open` reads a past version with the metamodel the project records now, without upgrading (02-engines.md, Vellum engine, History), so such a version doesn't open as it was. Whether it should be checked out under the older version's packages and shown upgraded, as Open does for a project not yet migrated (Vellum engine, Upgrading), or refused, needs deciding.
