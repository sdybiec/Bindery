# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.


Still to design:

- **Saying why changes weren't carried across a Vellum upgrade (SPI-05, EDOC-202).** When Open can't carry a local copy's uncommitted changes to the upgraded project, it asks EDOC-202 as for any older document, with the reason only as the diagnostic's cause, which the question's dialog doesn't show. Whether that needs an error code of its own, or the dialog should show a warning's cause, needs deciding.
- **Browser history from before a Vellum upgrade (ON-06, SPI-05).** The browser reads every past version with the document's metamodel, so one from before a model upgrade opens with the values of renamed features missing. The desktop opens such a version upgraded, from the metamodel Vellum records with each version, which `@emf-vellum/client` doesn't give yet. Whether the browser should refuse such a version, or open it with its own metamodel once the client gives it, needs deciding.
- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Business keys on CDO ([06-keys.md](06-keys.md)).** Whether a check in the repository can refuse a duplicate without races, which a prototype will show, and where CDO and EMFStore keep a project's key settings.
- **Deleting a CDO document that others refer to both ways (ADM-02).** CDO's client refuses to commit the deletion while another document's reference to it has an opposite, so it fails with EDOC-111, whatever the repository's settings. The user has to remove those references first, and Bindery doesn't say which documents hold them. Whether Bindery should name them, or clear them as part of the deletion (which changes other documents), needs deciding.
