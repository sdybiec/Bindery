# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.


Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Business keys on CDO ([06-keys.md](06-keys.md)).** Where CDO and EMFStore keep a project's key settings.
- **Deleting a CDO document that others refer to both ways (ADM-02).** CDO's client refuses to commit the deletion while another document's reference to it has an opposite, so it fails with EDOC-111, whatever the repository's settings. The user has to remove those references first, and Bindery doesn't say which documents hold them. Whether Bindery should name them, or clear them as part of the deletion (which changes other documents), needs deciding.
- **Folders of documents ([09-model-folders.md](09-model-folders.md)).** How Vellum and EMFStore projects show folders of documents as CDO does, and what happens to references to other documents when a document is stored on a shared engine (SPI-09). Today Vellum loses such a reference, and CDO and EMFStore store the address of the file on the user's computer, all without a warning. Bindery will offer to add the referenced documents to the project. The design is agreed and its prototypes have run. One question is left: what Save does when the document links to an element that another open document hasn't saved.
