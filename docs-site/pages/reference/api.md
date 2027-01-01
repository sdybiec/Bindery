# API reference

The API reference is generated from the source on every build of the published site.

| Reference | Covers |
| --- | --- |
| [Java API (Javadoc)](../api/java/index.html) | The core API (`com.humanfactor.emf.bindery.core`), business keys (`com.humanfactor.emf.bindery.keys`), the UI bundle, the code generator, and every engine |
| [`@humanfactor/bindery-web` (TypeDoc)](../api/web/index.html) | The browser API and its XMI engine |
| [`@humanfactor/bindery-web-vellum` (TypeDoc)](../api/web-vellum/index.html) | The browser Vellum engine |
| [`@humanfactor/bindery-web-emfstore` (TypeDoc)](../api/web-emfstore/index.html) | The browser EMFStore engine |

## Where to start in the Java API

| Type | What it's for |
| --- | --- |
| `EDocumentEngines` | The registry of engines: New (`create`), Open (`open`) and Save On... (`saveOn`) by URI |
| `EDocument` | An open document: its root, editing domain, attachments, Save, Save As..., Close, and the optional sharing parts |
| `EDocumentEngine` | One engine: its ID, name, namespace and display names |
| `EDocumentException`, `EDocumentDiagnostic`, `EDocumentError` | Errors and their codes |
| `EDocumentWarningHandler` | Answers the warnings an action asks |
| `EDocumentListener` | Hears saves, closes, updates, commits and lock changes |
| `EDocumentAttachments`, `EDocumentAttachment` | Attachment content and values |
| `EDocumentConflicts`, `EDocumentConflict` | Conflicts on the sharable engines, and resolving them |
| `EDocumentKeyConflict` | Elements with the same business key, to decide before a Commit (SH-10) |
| `XmiDocumentEngine`, `VellumDocumentEngine`, `EmfStoreDocumentEngine`, `CdoDocumentEngine` | Each engine's options and settings |
| `VellumDocument`, `EmfStoreDocument`, `CdoDocument` | Each engine's extra actions, such as Commit and Update |

## Building it yourself

`docs-site/api.sh` builds both references into `docs-site/.api/`, where the site serves them under `api/`. It needs a Maven build of Bindery first, for the Java classpath, and installs each browser package's dependencies itself:

```bash
mvn -B -DskipTests install
docs-site/api.sh
```
