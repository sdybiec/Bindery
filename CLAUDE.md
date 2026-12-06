# Bindery

EMF Bindery is an Eclipse EMF persistence framework: one EDocument API that maps New, Open, Save, Save As..., Close, Save On... and Open From... onto four storage engines (XMI, Vellum, EMFStore, CDO).

## The spec is the source of truth

- Read `docs/spec/README.md` first, then only the spec file the task needs.
- Code follows the spec. If a task needs behavior the spec doesn't describe, or contradicts it, stop and say so; when the change is agreed, update the spec in the same pull request.
- Cite requirement IDs (SPI-01, FS-03, OFF-02, ON-09...) and error codes (EDOC-101...) in Javadoc, test names and commit messages.
- Undecided points are listed in `docs/spec/open-questions.md`. Don't settle them silently in code; ask.

## Naming (from docs/spec/00-overview.md)

- Product name in prose: Bindery (EMF Bindery where it could be confused). API and SPI types: `EDocument` prefix (`EDocument`, `EDocumentEngine`, `EDocumentException`). Never call the product EDocument.
- Engine implementations: `<Engine>DocumentEngine` (`XmiDocumentEngine`, `VellumDocumentEngine`, `EmfStoreDocumentEngine`, `CdoDocumentEngine`). Engine short IDs: `xmi`, `vellum`, `emfstore`, `cdo`.
- Bundles and Maven: group `com.humanfactor.bindery`; bundles `com.humanfactor.bindery.core`, `.ui`, `.codegen`, `.engine.<id>`, `.engine.<id>.ui`, `.feature`; tests add `.tests`. Artifact ID = bundle symbolic name. Java packages start with the bundle name.
- URI schemes: XMI `file:` and `platform:/resource`, Vellum `vellum:`, EMFStore `emfstore:`, CDO `cdo:`.

## Errors and messages

- Every persistence failure maps to an `EDOC-nnn` code from `docs/spec/03-errors.md`. Never invent a code; propose a new one in the spec first.
- `docs/spec/errors.json` is generated from `03-errors.md` with `tools/make_errors_json.py`. Generate the `EDocumentError` enum and message bundle from `errors.json` rather than retyping them.
- User-facing messages follow the Message voice rules in `03-errors.md`: say what happened to which document, by display name; no exception names, no "Oops", buttons named as verbs.

## Brand

- Logo files, colors and usage rules: `docs/brand/USAGE.md`. Eclipse 16 px icons: `docs/brand/png/bindery_16.png` and `bindery_16@2x.png`.
- Ink `#16213A`, thread `#C2410C` (dark theme `#F4F5F7` and `#FB923C`). One orange element per mark.

## Writing

- American spelling in code comments, docs and messages.
