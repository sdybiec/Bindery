# Bindery Persistence Framework Specification

Draft 0.1 · December 2026 · Scott Dybiec

**One way to open, save and share EMF models, wherever they live.**

This folder is the source of truth for Bindery's design. Code follows the spec; when the two disagree, fix one of them in the same pull request.

| File | Covers |
| --- | --- |
| [00-overview.md](00-overview.md) | Purpose, engine types, architecture, terminology, platform, prior work, naming conventions |
| [01-base-spi.md](01-base-spi.md) | The eleven base SPI requirements (SPI-01 to SPI-11), edit and editor code generation |
| [02-engines.md](02-engines.md) | Filesystem, shared, offline and online engine requirements, closing with unsaved changes, capability matrix |
| [03-errors.md](03-errors.md) | Error catalog (EDOC codes) and message voice |
| [04-icons.md](04-icons.md) | Icon set: engine icons, action icons, state overlays |
| [05-browser.md](05-browser.md) | Bindery for browser apps: the EDocument API over Sapwood, and its XMI, Vellum and EMFStore engines (WEB-01 to WEB-09) |
| [06-keys.md](06-keys.md) | Agreed, partly built: business keys from `eKeys`, and conflicts between elements that share one |
| [07-admin.md](07-admin.md) | Administering stored documents: the reasons behind details, deletion and access |
| [08-replicas.md](08-replicas.md) | Replicas, read-only copies of stored documents that follow the server: the rules for every engine and the reasons behind them |
| [09-model-folders.md](09-model-folders.md) | Agreed, built in part: folders of documents, and links between them, the same on CDO, Vellum and EMFStore |
| [open-questions.md](open-questions.md) | Decisions still to make |
| [errors.json](errors.json) | Machine-readable error catalog, kept in step with 03-errors.md |
| [keys.json](keys.json) | Examples of business keys that the Java and TypeScript tests both run |
| [architecture.svg](architecture.svg) | The SPI layer diagram |

Requirement IDs (SPI-, FS-, SH-, OFF-, ON-) and error codes (EDOC-nnn) are stable: cite them in code comments, tests and commit messages.
