# Open questions

Resolve each in a pull request that updates the affected spec file and removes the item here.

## Platform and dependencies

## Spec and code disagree

Found while writing the doc site (pull request 96). The doc site describes what the code does. For each, either the code changes to match the spec or the spec changes to match the code.


Still to design:

- **EMFStore engine icon (04-icons.md, Engine icons).** `com.humanfactor.emf.bindery.engine.emfstore.ui` gives EMFStore documents their overlays and commands, but no EMFStore engine icon is drawn in `docs/brand/icons`, so EMFStore documents show the product mark. The drawing, added to `tools/brand/export_icons.mjs` for that bundle, needs choosing.
- **Saved browser changes after a model upgrade ([05-browser.md](05-browser.md), EMFStore engine, Local copies).** What happens to changes a browser saved without a connection when the project's model is upgraded before they are committed. Today they are kept but can't be committed. They could be upgraded with the project, or committed first by an app that still has the old model.
- **Business keys on CDO ([06-keys.md](06-keys.md)).** Where CDO and EMFStore keep a project's key settings.
- **Folders of documents ([09-model-folders.md](09-model-folders.md)).** How Vellum and EMFStore projects show folders of documents as CDO does, and what happens to references to other documents when a document is stored on a shared engine (SPI-09). Bindery asks about such references (DIR-05), and on CDO and EMFStore can add the referenced documents. Folders work on CDO and EMFStore; those on Vellum are agreed and not built. What Save does when the document links to an element that another open document hasn't saved is decided: it asks to save both.
