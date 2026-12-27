# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.


Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Business keys on CDO ([06-keys.md](06-keys.md)).** Where CDO and EMFStore keep a project's key settings.
- **Deleting a CDO document that others refer to both ways (ADM-02).** CDO's client refuses to commit the deletion while another document's reference to it has an opposite, so it fails with EDOC-111, whatever the repository's settings. The user has to remove those references first, and Bindery doesn't say which documents hold them. Whether Bindery should name them, or clear them as part of the deletion (which changes other documents), needs deciding.
- **References from a Vellum document to another document (SPI-09).** The Vellum engine doesn't keep them: New, and so Save On... to Vellum, stores a reference to an element of another document as one to an element the project doesn't have, and the document then shows null for it, with no warning. It comes from the client kit's mapping (`EmfModelMapper`). Whether Vellum should store such references as addresses, as XMI does, or New and Save On... should warn first, needs deciding.
