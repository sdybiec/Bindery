# Overview

Bindery is a persistence framework for EMF that maps the familiar New, Open, Save, Save As..., and Close actions (NOSSC) onto EMF Resource persistence engines. Its goal is to make EMF models simpler to reach and work with, for one user or for many sharing the same models.

Bindery is the product name. In the Java API, a persisted model is an EDocument, and the classes and the SPI keep that name. [Naming conventions](#naming-conventions) says where each name is used.

Every engine implements one base Service Provider Interface (SPI). There are three engine types, and each adds capabilities on top of the base:

| Engine type | Implementations | Connection model | Required |
| --- | --- | --- | --- |
| Filesystem | XML/XMI | Local only | Yes, the default |
| Offline sharable | Vellum, EMFStore, and the CDO engine's offline mode | Works disconnected, syncs later | No |
| Online sharable | CDO | Assumes a reliable connection | No |

Applications are written against the base SPI. They opt into sharing features only when they need them, so an editor built for files can later be pointed at Vellum, EMFStore, or CDO without rewriting its NOSSC handling.

Requirements in this specification carry IDs (SPI-, FS-, SH-, OFF-, ON-, WEB-, ADM-, REP-) so other documents can cite them.

## Architecture

The SPI is layered. Every engine implements the base SPI, so editors and applications that call only the base work on any engine. The sharable engines (Vellum, EMFStore, and CDO) also implement a shared layer for multi-user work, then add their own requirements on top.

![Every engine implements the base SPI; sharable engines add a shared layer](architecture.svg)

The filesystem engine extends the base SPI directly. Vellum, EMFStore, and CDO extend it through the shared layer.

## Terminology

| Term | Meaning |
| --- | --- |
| EDocument | A persisted EMF model a user opens, edits, and saves as one unit, identified by a URI |
| Persistence engine | An implementation of the EDocument SPI on top of a storage technology (file system, Vellum, EMFStore, CDO) |
| SPI | The Service Provider Interface every engine implements |
| NOSSC | The base action set: New, Open, Save, Save As..., Close |
| Root resource | The one EMF Resource that holds the document's root element; other resources (such as Tessera partitions) hang off it |
| Content type | The versioned nsURI of the document's metamodel, used to pick editors and Cambium migrations |
| Namespace | The hierarchical, directory-like structure an engine uses to name and find documents |
| Cambium | The model-migration component that upgrades instances to newer metamodel versions ([EMF-Model-Evolution](https://github.com/sdybiec/EMF-Model-Evolution), formerly `com.humanfactor.emf.emodel`) |
| Tessera | The model-partitioning component that splits large XMI documents across files |
| EMFStore-NG | Vellum's former name, and its repository's (now `sdybiec/Vellum`); not the same as EMFStore |

## Platform

Bindery targets Eclipse 2025-09 and Java 21. Every bundle declares `Bundle-RequiredExecutionEnvironment: JavaSE-21`.

The target platform, `releng/bindery.target`, takes Cambium 2.3.2 (`com.humanfactor.emf:emodel` and its out-of-core driver, `com.humanfactor.emf:emodel-partitioning`) from Maven Central through one Maven location pinned to that version, because Cambium's private 4.2.x releases sort higher. Cambium's one required dependency, the SLF4J API, comes from the Eclipse release, not from Maven; its GenModel and OSGi framework imports are optional, and the target leaves codegen out. The same location has Cambium's evolution builder (`com.humanfactor.emf.emodel.evolutionbuilder`), which only the tests use. Bundles require `com.humanfactor.emf.emodel` and `com.humanfactor.emf.emodel.partitioning` with the range `[2.3.2,3.0.0)`: 2.3.2 is the first release that can upgrade a feature map with text or other attribute values (SPI-05). Tessera (`com.humanfactor.emf:partitioning`) comes from Maven Central as 2.6.0, the first release with the fixes eviction needs (02-engines.md, Partitioning), through its own Maven location in the target pinned to that version. A change Bindery needs in Tessera is made there first, and the target moves to the Tessera release that has it. When Cambium's p2 site is hosted, the target can take Cambium from there instead. The Vellum engine's client, Vellum's bundles (`com.humanfactor.emf:repository-clientkit-emf` and the bundles it requires, and for the tests `repository-server` and H2), comes from Maven Central as Vellum 1.13.0, through a second Maven location in the target pinned to that version. A change Bindery needs in Vellum is made there first, and the target moves to the Vellum release that has it. The client and server of the EMFStore fork (`org.eclipse.emf.emfstore.client`, `org.eclipse.emf.emfstore.server`), and its Cambium migration bundle, come from the p2 site of the fork's release 2.16.1, `https://sdybiec.github.io/org.eclipse.emf.emfstore.core/releases/2.16.1/` (02-engines.md, EMFStore engine). That address has only this release, so a later one doesn't change Bindery's build. What the bundles need comes from the Eclipse release. A change Bindery needs in the fork is made there first, and the target moves to the release that has it.

## Sapwood

Sapwood is EMF for TypeScript: Ecore models, XMI and change recording in the browser and in Node.js. Bindery's desktop doesn't run on Sapwood, but documents and messages cross between them, so Bindery checks that they stay in step:

- **Documents.** The XMI engine's tests write three documents with the same model to `target/sapwood-interop`: one with attachments in reference form, one with them inline (FS-04), and one partitioned with Tessera (FS-03), with their metamodels. `tools/sapwood/interop.mjs` reads them with Sapwood's published packages, `@emf-sapwood/core` and `@emf-sapwood/xmi` at the version `tools/sapwood/package.json` pins, and fails unless every file loads with no errors, Sapwood writes it back byte for byte, and the model reads as Bindery wrote it, across partitions too. CI runs it on Linux. Moving to a newer Sapwood is a change to that version.
- **What a Sapwood app needs.** Two things the check works around, which any Sapwood app reading Bindery's documents also needs. Sapwood's `ResourceSet` doesn't look up registered packages when it resolves a reference, as EMF's does, so references to Ecore's own types (`http://www.eclipse.org/emf/2002/Ecore#//EString`) in a metamodel file stay proxies until the app resolves them through the package registry, before registering the package. Sapwood has no conversion for Bindery's `Attachment` data type, so the app registers one on the types package's factory that keeps the text form the file holds.
- **Errors and icons.** The `web/` package (`@humanfactor/bindery-web`, npm) has the error catalog as TypeScript, generated from `errors.json` by `tools/make_errors_ts.py`, with message filling that matches `EDocumentMessages` (03-errors.md, Localizable messages), and the icons of 04-icons.md as SVG, which `tools/brand/export_icons.mjs` writes there too. CI checks that the catalog matches `errors.json` and runs the package's tests.

The same package offers browser apps the EDocument API over Sapwood, with an XMI engine, `web-vellum/` adds a Vellum engine on Vellum's Sapwood binding, and `web-emfstore/` an EMFStore engine on the EMFStore fork's browser client ([05-browser.md](05-browser.md)).

## Maven Central

The p2 repository the build writes is how Bindery is installed into Eclipse. Bundles that plain Java and Maven builds can use are also published to Maven Central, under the group `com.humanfactor.emf` with each bundle's symbolic name as its artifact ID (Bundles and build artifacts), each with a sources jar, a javadoc jar and a GPG signature for every file. The published jar is the bundle itself, manifest included, so the same jar also works in OSGi.

- **Which bundles.** `releng/central/bundles.txt` lists them. A bundle is listed only when every requirement in its manifest (`Require-Bundle` and `Import-Package`) is either another listed bundle or an artifact on Maven Central, so that a Maven build can resolve its POM. Optional requirements that aren't on Central are left out of the POM. Today that is the core and the code generation bundle. The UI needs EMF Edit UI, and the XMI engine and the engines built on it need Tessera, neither of which is on Central. The CDO and EMFStore engines need CDO and EMFStore, which aren't on Central either. These bundles are in the p2 repository only.
- **The POMs.** `releng/central/pom.py` writes each published bundle's POM from its manifest, in place of the one Tycho makes, which leaves out requirements it can't trace to a Maven artifact. Requirements map to artifacts through `releng/central/dependencies.properties`, at the versions in the target's Eclipse release; a listed bundle maps to its own artifact at the version being published. Optional requirements are optional dependencies. The POM has packaging `jar`, no parent, and the name, description, URL, license, developers and SCM that Central requires, which it takes from the root `pom.xml`.
- **Checks.** CI runs `pom.py check`, which fails when a listed bundle has a requirement that maps to nothing. Publishing first runs `pom.py check --online`, which also fails when a mapped artifact isn't on Central.
- **Publishing.** The `central` profile in `pom.xml` adds the sources and javadoc jars, the POM and the signatures, and uploads the listed bundles to the Central Portal as one deployment, named `Bindery <version>`. `.github/workflows/central.yml` runs it, only when started by hand. It refuses a `-SNAPSHOT` version and skips bundles already on Central at that version. Unless told to publish at once, the deployment waits in the Portal, once validated, until someone publishes it there. Versions on Central are permanent.

## npm

The browser packages, `@humanfactor/bindery-web` (`web/`), `@humanfactor/bindery-web-vellum` (`web-vellum/`) and `@humanfactor/bindery-web-emfstore` (`web-emfstore/`), are published to npm, so apps outside a checkout of Bindery can depend on them by version.

- **What is published.** `releng/npm/stage.mjs` builds each package into `target/npm/<folder>`: its sources compiled to JavaScript in `dist/`, with type declarations and source maps that carry their sources, and for `web/` the icons, beside its README and the license. The published `package.json` exports `dist/`. In the repository the packages keep running from their TypeScript sources, for their tests and for apps that link them from a checkout, and stay marked private, so nothing publishes them from there by mistake.
- **Versions.** The packages are published together, at the one version their `package.json` files state; the script refuses when any differs. In the repository each dependency is pinned to one version (each Package in 05-browser.md). The published package asks for a compatible one (`^`), so an app's own copy of Sapwood, Vellum and the EMFStore client is the one used: two copies of Sapwood's core don't work together. `web-vellum/` and `web-emfstore/` link `web/` from the repository; their published packages depend on `@humanfactor/bindery-web` at the same version.
- **Checks.** CI builds the packages, installs their tarballs into an empty project with everything else from npm, imports them in Node, and type-checks an app against their declarations (`stage.mjs --smoke`).
- **Publishing.** `.github/workflows/npm.yml` runs the tests and the same checks, then publishes `web/`, then `web-vellum/` and `web-emfstore/`, with provenance, only when started by hand. It skips a package already on npm at that version. Versions on npm are permanent.

## License

Bindery is made available under the Eclipse Public License 2.0 (`LICENSE`). Every source file starts with the EPL-2.0 header and its `SPDX-License-Identifier`, generated files included, and every bundle declares `Bundle-License: EPL-2.0`. Before porting a file from EDocument, check its license: some carry third-party headers (CDO, EMFStore, IBM, BestSolution, Nuxeo), and a file whose license isn't compatible with EPL-2.0 isn't ported.

## Prior work

Bindery starts from the earlier EDocument framework ([sdybiec/EDocument](https://github.com/sdybiec/EDocument)). Bindery is a new codebase laid out as this specification describes. Code is ported from EDocument one piece at a time, and each piece is checked against the spec and given tests as it comes in. Nothing is carried over wholesale.

- Model migration comes from Cambium. EDocument's `com.humanfactor.emf.upgrade` bundle is not ported; Cambium replaces it.
- EDocument's autosave is not ported. A preference that saves documents automatically may be specified later as a requirement of its own.
- EDocument behavior that this specification does not describe is listed in [open-questions.md](open-questions.md) until it is added here or dropped.

## Naming conventions

Bindery is the product, EDocument is the API, and each engine is named after its storage technology. The rules below keep names consistent across code, builds, and documentation. Where code already exists, its names win and this section is updated to match.

### Tagline

**One way to open, save and share EMF models, wherever they live.**

Use it word for word as the GitHub repository description, the Maven and p2 descriptions, the Eclipse Marketplace summary, and the first line of the README.

### Product and component names

| Name | Use it for | Example |
| --- | --- | --- |
| Bindery | The product, in documentation and conversation | "Bindery saves the document to CDO." |
| EMF Bindery | Places where other projects called Bindery could be confused with it: the GitHub repository, the Eclipse Marketplace listing, the first mention in an external article | "EMF Bindery 1.0 is available." |
| EDocument | The Java API and the SPI, never the product | "Implement `EDocumentEngine`." |
| Vellum, EMFStore, CDO, XMI | The storage technology behind each engine | "the Bindery Vellum engine" |
| Tessera, Cambium | The partitioning and migration components Bindery depends on | "partitioned with Tessera" |

### Engine names

| Engine | Name in prose | Short ID | Engine type |
| --- | --- | --- | --- |
| XML/XMI | Bindery XMI engine | `xmi` | Filesystem |
| Vellum | Bindery Vellum engine | `vellum` | Offline sharable |
| EMFStore | Bindery EMFStore engine | `emfstore` | Offline sharable |
| CDO | Bindery CDO engine | `cdo` | Online sharable |

The short ID appears in bundle names, preference keys, and extension IDs. Engine types (filesystem, offline sharable, online sharable) are lowercase in prose.

### Bundles and build artifacts

Bundles use the `com.humanfactor.emf.bindery` prefix. The Maven group ID is `com.humanfactor.emf`, and each artifact ID equals its bundle's symbolic name.

| Bundle | Contents |
| --- | --- |
| `com.humanfactor.emf.bindery.core` | EDocument API, base SPI, error catalog |
| `com.humanfactor.emf.bindery.keys` | Business keys: the key policy and the check for duplicates. Needs only EMF's core |
| `com.humanfactor.emf.bindery.ui` | NOSSC actions, Save On... and Open From... dialogs, shared icons |
| `com.humanfactor.emf.bindery.codegen` | Edit and editor generator templates |
| `com.humanfactor.emf.bindery.engine.xmi` | XMI engine, including Tessera integration |
| `com.humanfactor.emf.bindery.engine.vellum` | Vellum engine |
| `com.humanfactor.emf.bindery.engine.emfstore` | EMFStore engine |
| `com.humanfactor.emf.bindery.engine.cdo` | CDO engine |
| `com.humanfactor.emf.bindery.engine.cdo.offline` | The CDO engine's offline mode, on CDO workspaces; a fragment of the CDO engine |
| `com.humanfactor.emf.bindery.engine.cdo.server` | The check for duplicate business keys that an administrator adds to a CDO server. Needs CDO's server and `com.humanfactor.emf.bindery.keys`, not the engine |
| `com.humanfactor.emf.bindery.engine.<id>.ui` | One engine's extra actions and icons, such as Vellum's Commit |
| `com.humanfactor.emf.bindery.feature` | Feature that installs the core, the UI, the XMI engine, and the CDO and Vellum engines with their UIs. The CDO engine's offline mode, the EMFStore engine and its migrator are in the p2 repository for applications to install on their own |

Test bundles add `.tests` to the bundle they test. Java packages start with the bundle name.

### Examples

Examples live in `examples/` and use the `com.humanfactor.emf.bindery.examples` prefix. They are built and tested with Bindery, so they follow every API change, but they are never published: not to the p2 repository, not to Maven Central.

| Bundle | Contents |
| --- | --- |
| `com.humanfactor.emf.bindery.examples.library` | The Library model (libraries, books with covers and files as attachments, authors), its generated edit code and Bindery editor, and its partition boundaries |
| `com.humanfactor.emf.bindery.examples.showcase` | The showcase application: its perspective, the Demo Servers view, which runs a Vellum, a CDO and an EMFStore server inside the application on localhost, and the sample libraries it creates on first start |
| `com.humanfactor.emf.bindery.examples.catalog` | The library catalog, a web application that reads a library through a replica (REP-01 to REP-05) and shows it in a page that follows commits. The showcase runs it for a library on its Vellum server, on `http://localhost:47804`; it also runs without a workbench, as the application `com.humanfactor.emf.bindery.examples.catalog.server` |
| `com.humanfactor.emf.bindery.examples.product` | The showcase product, built for Linux, Windows and macOS with a Java runtime (JustJ); unsigned |

The tests of the showcase and the catalog are in `com.humanfactor.emf.bindery.examples.showcase.tests`.

The browser showcase is `examples/showcase-web`, the npm package `@humanfactor/bindery-showcase-web` (private, never published): a static web app on `web/`, `web-vellum/` and `web-emfstore/` (05-browser.md) that edits the same Library model. It keeps libraries in the browser's own storage or a folder the user picks, and reaches Vellum and EMFStore through the servers the desktop showcase runs on localhost. EMFStore's has its interface for browsers on `https://localhost:47805`, with a certificate the showcase makes, which the user accepts once in the browser. Libraries opened from EMFStore keep a local copy, and a service worker keeps the page, so both open without a connection and changes saved there are committed later (WEB-09). Both servers allow its origins: `http://localhost:5199`, where it runs locally, and `https://sdybiec.github.io`, where GitHub Pages serves it from `main` at `https://sdybiec.github.io/Bindery/showcase/`. Its test runs two browsers that share a library through a Vellum server, and `BrowserShowcaseTest` edits one offline with the desktop showcase's EMFStore server.

The showcase's tests also hold `GuideTourTest`, the code the doc site's guides quote (Documentation).

### Documentation

The doc site, for developers building applications on Bindery and operators running them, is `docs-site/`: Markdown pages built with MkDocs and Material for MkDocs. GitHub Pages serves it from `main` at `https://sdybiec.github.io/Bindery/`, with its API reference under `api/` (Javadoc for the bundles applications use, TypeDoc for `web/` and `web-vellum/`) and the browser showcase under `showcase/`. The specification stays the source of truth; the site explains it and links to it. Three things keep the site in step with the code: a code block a page marks with its source must match that section of tested code, between `docs:start` and `docs:end` comments, such as `GuideTourTest`; the error reference is written from `errors.json` on every build; and links into the repository become links to the file on GitHub. CI builds the site strict on every change.

### Java types

| Kind | Pattern | Example |
| --- | --- | --- |
| API types | `EDocument` prefix | `EDocument`, `EDocumentEngine`, `EDocumentException` |
| Engine implementations | `<Engine>DocumentEngine` | `XmiDocumentEngine`, `CdoDocumentEngine` |
| Error codes | Enum constants named after the catalog entry | `EDocumentError.NOT_FOUND` for EDOC-101 |

### URI schemes

| Engine | Scheme |
| --- | --- |
| XMI | `file:` and `platform:/resource` |
| Vellum | `vellum://<server>/<project>/<model>` |
| EMFStore | `emfstore:` |
| CDO | `cdo://<server>/<repository>/<path>` |

### Identifiers in documents

- **Requirement IDs** use the prefixes SPI-, FS-, SH-, OFF-, ON-, WEB-, ADM-, and REP-, numbered in two digits.
- **Error codes** use `EDOC-nnn`. They stay tied to the API name, so a future change of product name does not change any code.

### Writing the names

- Write Bindery with a capital B and no article: "Bindery opens the document," not "the Bindery opens it." Use lowercase `bindery` only inside identifiers.
- Write EMFStore, CDO, and XMI in capitals, and Vellum, Tessera, and Cambium with an initial capital.
- Write action names as they appear in menus: New, Open, Save, Save As..., Close, Save On..., Open From..., using three periods.
