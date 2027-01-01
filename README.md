<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/svg/emf-bindery-lockup-dark.svg">
    <img src="docs/brand/svg/emf-bindery-lockup.svg" alt="EMF Bindery" height="64">
  </picture>
</h1>

**One way to open, save and share EMF models, wherever they live.**

**Documentation: [sdybiec.github.io/Bindery](https://sdybiec.github.io/Bindery/)** — guides for developers and operators, the error reference and the API reference.

<!-- Badges: replace the placeholders once CI and releases exist -->
![Build](https://img.shields.io/badge/build-pending-lightgrey)
![License](https://img.shields.io/badge/license-EPL--2.0-blue)
![Eclipse](https://img.shields.io/badge/Eclipse-2025--09-blue)
![Java](https://img.shields.io/badge/Java-21-blue)

Bindery gives Eclipse Modeling Framework (EMF) applications the familiar New, Open, Save, Save As... and Close actions, and runs them on any storage engine: plain XMI files, offline-first repositories, or a live shared server. Write your editor once against the EDocument API, then point it at the engine you need.

## Engines

| Engine | Type | Use it when |
| --- | --- | --- |
| XMI | Filesystem (default) | One user, files on disk. Large models are partitioned with [Tessera](https://github.com/sdybiec/EMF-Model-Partitioning). |
| Vellum | Offline sharable | A team shares models but needs to work disconnected and merge later. |
| EMFStore | Offline sharable | The same, on an existing EMFStore server. |
| CDO | Online sharable | A team works live on one shared model with transactions and locks. |

Save On... and Open From... move a document between any two engines, for example from XMI to CDO.

## What you get

- **One API for every engine.** The base EDocument SPI covers naming, URIs, the New, Open, Save, Save As..., Close, Save On... and Open From... actions, the root element, the editing domain, and errors.
- **Generated UI.** Bindery's code generator adds the actions to your EMF editor's menus and toolbars.
- **Model upgrades.** Documents saved with an older metamodel version are upgraded with Cambium when they open, after the user agrees.
- **One error catalog.** Every engine reports failures with the same `EDOC-nnn` codes and messages.

## Quick example

> The API below is illustrative and will change as the implementation settles.

```java
URI uri = URI.createPlatformResourceURI("/library/orders.xmi", true);

EDocument doc = EDocumentEngines.getDefault().open(uri, Map.of(), monitor);
Library library = (Library) doc.getRoot();

// ...edit through doc.getEditingDomain()...
doc.save(Map.of(), monitor);

// Move the document to a shared CDO repository
EDocument shared = doc.saveOn(URI.createURI("cdo://models.example.com/repo/orders"), Map.of(), monitor);
shared.close(EDocument.UnsavedChanges.SAVE, Map.of(), monitor);
```

## Project family

Bindery is one of five related EMF projects:

| Project | Role |
| --- | --- |
| **Bindery** | Persistence framework and EDocument API |
| **Vellum** | Offline-first model repository |
| **Tessera** | Partitioning for large models |
| **Cambium** | Model migration between metamodel versions |
| **Sapwood** | EMF-style modeling in TypeScript, under Bindery's browser packages |

## Status

Bindery is in design, and the API is not yet stable. The draft specification is in [docs/spec](docs/spec/README.md), and the logo and brand files are in [docs/brand](docs/brand/USAGE.md).

The core bundle, `com.humanfactor.emf.bindery.core`, has the EDocument API, the engine registry and the error catalog. The XMI engine, `com.humanfactor.emf.bindery.engine.xmi`, covers New, Open, Save, Save As..., Save On... and Close, and partitions documents with Tessera (FS-03) for content types that register partition boundaries. An application can set an eviction budget, so that Tessera keeps only that many partitions in memory: partitions with unsaved changes stay until Save, commands and Undo act on live elements, and a change that still reaches an unloaded element fails with EDOC-307. It upgrades older documents with Cambium (SPI-05) after asking (EDOC-202), or opens them upgraded and read-only, and upgrades partitioned documents one partition at a time when Cambium's steps allow it, whole otherwise. It stores attachments (FS-04) in a folder beside each document, one file per content digest; Save As... copies only the content still in use, and removing unused content deletes the rest when the application asks. The CDO engine, `com.humanfactor.emf.bindery.engine.cdo`, keeps documents as resources in CDO repositories: each open document has its own transaction, Save commits it, other users' commits reach open documents, conflicting commits are refused (EDOC-701), older documents are upgraded with Cambium after asking (SPI-05) and replaced on commit, and attachments are binary resources under a hidden folder. Its fragment `com.humanfactor.emf.bindery.engine.cdo.offline` adds an offline mode on CDO's workspaces: with `CdoDocumentEngine.OPTION_OFFLINE`, a document works on a local copy of its repository, kept in an H2 database, so Save, Close and Open work without the server, and Commit, Update and Sync reach it, with the same conflicts (SH-09) and Out of date notice as Vellum; the repository must make object IDs on the client and keep audits and branches (EDOC-109). The CDO engine's UI bundle, `com.humanfactor.emf.bindery.engine.cdo.ui`, adds the Rollback command, the CDO engine icon and the lock overlays. The Vellum engine, `com.humanfactor.emf.bindery.engine.vellum`, keeps documents as projects on Vellum servers, one project per document for now: New shares a project, Save writes a local copy without committing, Open resumes that copy with its saved changes pending, also when the server can't be reached, and Commit, Update and Sync talk to the server. An application can turn off checking out on Open or sharing on New, and check out and share as separate steps. While connected, an open document hears of other users' commits and shows them as out of date until Update or Sync. It reports element states (SH-08), lists and resolves Update conflicts (SH-09), and keeps attachments as Vellum blobs (SH-05). A project stored under an older metamodel version opens as an upgraded, read-only copy until an operator migrates it on the server (SPI-05). The Vellum engine's UI bundle, `com.humanfactor.emf.bindery.engine.vellum.ui`, adds Checkout and Share commands for an application to place and the Vellum engine icon. The UI bundle, `com.humanfactor.emf.bindery.ui`, has the document actions a generated editor uses, with the namespace browser, the Close, warning, error and sign-in dialogs (SH-07), the Save On..., Open From... and Remove Unused Attachments commands, the Commit, Update and Sync commands for documents on a server, the Resolve Conflicts dialog that a conflicting Update, Sync or Commit offers (SH-09), the File menu's recent documents, and the engine icons and overlays of 04-icons.md. Documents tell listeners when they are saved, closed, updated or committed (SPI-11). The code generation bundle, `com.humanfactor.emf.bindery.codegen`, adds to EMF's generator: for each generated editor it writes a Bindery editor that opens, saves and closes its model through the EDocument API, and registers it for the model's files and content type.

## Build

Bindery builds with Maven and Tycho against Eclipse 2025-09. It needs JDK 21 and Maven 3.9.9 or newer.

Build Bindery:

```bash
mvn clean verify
```

The UI tests open dialogs, so they need a display. On Linux without one, run the build under Xvfb:

```bash
xvfb-run -a mvn clean verify
```

The build also writes a p2 repository of Bindery's bundles to `releng/com.humanfactor.emf.bindery.repository/target/repository`, for applications that build against Bindery from source. Its feature, `com.humanfactor.emf.bindery.feature`, installs the core, the UI, the XMI engine, and the CDO and Vellum engines with their UIs. The repository also has bundles that applications install on their own: the CDO engine's offline mode, and the EMFStore engine with its Cambium migrator and its UI, which take EMFStore 1.9.0's client from EMFStore's own site (`https://download.eclipse.org/emfstore/releases_19/190`). GitHub Pages serves main's repository at `https://sdybiec.github.io/Bindery/p2/`, for target platforms that install Bindery without building it.

### Working in Eclipse

The quickest way is the Eclipse Installer (Oomph). Start it, switch to Advanced Mode from its menu, and drag this link onto its title bar, or paste it with Apply Configuration from the menu:

```
https://raw.githubusercontent.com/sdybiec/Bindery/main/releng/BinderyConfiguration.setup
```

The configuration installs the Eclipse for RCP and RAP Developers 2025-09 package with EMF, m2e and EGit, and sets up a workspace: it clones this repository, imports every project into the Bindery, Bindery Engines, Bindery Tests and Bindery Examples working sets, makes `releng/bindery.target` the active target platform, and sets Java 21 and UTF-8. To add Bindery to an Eclipse you already have, use File > Import > Oomph > Projects into Workspace, add `releng/Bindery.setup` with the "+" button under GitHub Projects, and pick the `main` stream.

To set up by hand, import the bundles with File > Import > General > Existing Projects into Workspace, searching for nested projects, then open `releng/bindery.target` and click "Set as Active Target Platform". Each project's `.classpath` and `.settings` pin it to Java 21 and UTF-8 source; Tycho compiles with the same settings. CI checks that every bundle the Maven build has also has these files (`tools/check_eclipse_projects.py`).

After changing the error catalog in `docs/spec/03-errors.md`, regenerate `errors.json`, then the `EDocumentError` enum and its messages and the TypeScript catalog in `web/`, as [tools/README.md](tools/README.md) describes.

### Showcase

The showcase is a small Eclipse application that edits libraries of books with Bindery: the same editor opens, saves and moves them between XMI files and Vellum, CDO and EMFStore servers that it runs itself, on localhost, in its Demo Servers view (sign in as demo / demo). On first start it creates a Showcase project with two libraries: Classics, eight books with their covers as attachments, and Large, 2,000 books written partitioned. Save On... and Open From... move them to and from the servers.

The build writes it, with a Java runtime, to `examples/com.humanfactor.emf.bindery.examples.product/target/products`, as `bindery-showcase-linux.gtk.x86_64.tar.gz`, `bindery-showcase-win32.win32.x86_64.zip` and `bindery-showcase-macosx.cocoa.aarch64.tar.gz`; CI keeps them for two weeks with each build. Unpack one and run `bindery-showcase`. The downloads aren't signed, so macOS and Windows warn before they open them. Its workspace is `bindery-showcase-workspace` in your home folder.

The browser showcase (`examples/showcase-web`) edits the same libraries in a web page: it creates the Classics in the browser's own storage, opens libraries from a folder you pick (Chrome and Edge), and, while the desktop showcase runs, opens, commits and updates the libraries on its Vellum and EMFStore servers, telling you when someone else commits. Libraries from EMFStore can be edited without a connection and committed later. GitHub Pages serves it at https://sdybiec.github.io/Bindery/showcase/. From there, your browser may ask whether the page may reach devices on your local network before it can reach the desktop showcase's Vellum server; allow it. To run it yourself, run `npm ci` and `npm run dev` in `examples/showcase-web` (its type check, `npm run typecheck`, also needs `npm ci` in `web`, `web-vellum` and `web-emfstore`) and open http://localhost:5199. Its test, `npm test` there after `npx vite build`, starts its own Vellum server and needs Java 21 and Maven.

### Doc site

The doc site's pages are in `docs-site/pages`, built with MkDocs and Material for MkDocs. `python3 docs-site/build.py` builds it strict, as CI does, and installs MkDocs in a virtual environment under `~/.cache/bindery` the first time; `docs-site/api.sh` adds the API reference after a Maven build. The Java code the guides show comes from `GuideTourTest` in the showcase's tests, and the build fails when a page's copy drifts from it. The "Doc site and showcase on GitHub Pages" workflow publishes the site, the API reference and the browser showcase from `main`.

### Sapwood

Sapwood brings EMF to TypeScript and the browser. These pieces keep Bindery and Sapwood apps in step (`docs/spec/00-overview.md`, Sapwood):

- `web/` is the TypeScript package for browser apps: the EDocument API over Sapwood with its XMI engine, which keeps attachment content beside each document as the desktop does and opens partitioned documents read-only, reading a save Tessera committed but didn't finish from its journal and, with an eviction budget, loading partitions as they're reached ([docs/spec/05-browser.md](docs/spec/05-browser.md)), Bindery's error catalog, the message filling that matches Java's, and the icons as SVG. Run `npm ci --prefix web`, then its tests with `npm --prefix web test` (Node.js 22.18 or later).
- `web-vellum/` adds a Vellum engine for browser apps, on Vellum's Sapwood binding, with change notification, element states, element-by-element conflict resolution, attachment content, including removing content no value uses, Checkout and Share as separate steps when an app turns them off on Open and New, and version history: commits, the elements each changed, and past versions opened read-only. It takes Vellum's JavaScript packages from npm; to test it, run `npm ci --prefix web-vellum` and `npm --prefix web-vellum test`.
- `web-emfstore/` adds an EMFStore engine for browser apps, on the EMFStore fork's browser client: browser and desktop users edit the same projects, with folders, Commit, Update, Sync, out-of-date notices, element states and conflict resolution. `EmfStoreBrowserTest` runs its tests against a server, in Node.js and in Chromium, after `npm ci --prefix web` and `npm ci --prefix web-emfstore`. Chromium needs Playwright too: in `web-emfstore/`, run `npm install --no-save playwright@1` and `npx playwright install chromium`.
- An interop check reads the documents Bindery's XMI engine writes with Sapwood. After the Maven build, install the Sapwood packages it uses with `npm ci --prefix tools/sapwood`, then run `node tools/sapwood/interop.mjs`.

### Maven Central

The bundles that plain Java and Maven builds can use, the core and the code generation bundle, can also be published to Maven Central (`docs/spec/00-overview.md`, Maven Central). The rest need artifacts that aren't on Central and stay in the p2 repository. `releng/central/bundles.txt` lists the published bundles, and `python3 releng/central/pom.py check --online` checks that everything they require is on Central. To see what would be uploaded without uploading it:

```bash
mvn -Pcentral -Dgpg.skip -DskipUpload=true -DskipTests -pl "$(python3 releng/central/pom.py modules)" deploy
```

The files are in `com.humanfactor.emf.bindery.core/target/central-deferred`. The "Publish to Maven Central" workflow (`.github/workflows/central.yml`) uploads them for real. It runs only when started from the Actions tab, refuses a `-SNAPSHOT` version, and needs four repository secrets: `CENTRAL_TOKEN_USERNAME` and `CENTRAL_TOKEN_PASSWORD` (a Central Portal user token for the `com.humanfactor` namespace), and `GPG_PRIVATE_KEY` and `GPG_PASSPHRASE` (the signing key, whose public half is on a key server Central reads).

### npm

The browser packages, `@humanfactor/bindery-web`, `@humanfactor/bindery-web-vellum` and `@humanfactor/bindery-web-emfstore`, can be published to npm (`docs/spec/00-overview.md`, npm). To build them as npm would publish them and check them:

```bash
npm ci --prefix releng/npm
npm ci --prefix web
npm ci --prefix web-vellum
npm ci --prefix web-emfstore
node releng/npm/stage.mjs --smoke
```

The packages are in `target/npm/web`, `target/npm/web-vellum` and `target/npm/web-emfstore`. The "Publish to npm" workflow (`.github/workflows/npm.yml`) publishes them, at the version their `package.json` files state, only when started from the Actions tab; tick `dry_run` to see what it would publish. One-time setup:

1. **The organization.** `humanfactor` on npmjs.com, on the free plan for public packages, which owns the `@humanfactor` scope.
2. **The first publish.** A trusted publisher is set up on a package's settings page, so the packages need to exist first. Create a granular access token with read and write access to the organization's packages, with **Bypass two-factor authentication (2FA)** ticked and a short expiry, and save it in the repository as an Actions secret named `NPM_TOKEN`.
3. **Trusted publishers.** Once both packages are on npm, open each one's **Settings → Trusted Publisher** and add GitHub Actions with the user `sdybiec`, the repository `Bindery` and the workflow `npm.yml`. Then delete the `NPM_TOKEN` secret and revoke the token.

## License

Bindery is made available under the [Eclipse Public License 2.0](LICENSE) (`SPDX-License-Identifier: EPL-2.0`).
