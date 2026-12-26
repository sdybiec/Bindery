# Install Bindery in an application

Bindery is a set of OSGi bundles. You install them into an Eclipse application from a p2 repository, alongside the
application's own model and editor bundles. This page covers what the build produces, what each part needs, and how
the showcase product packages it all.

## Platform

Bindery targets Eclipse 2025-09 and Java 21. Every bundle declares `Bundle-RequiredExecutionEnvironment: JavaSE-21`,
so the application must run on a Java 21 runtime or newer. The target platform the build uses,
[`releng/bindery.target`](../../../releng/bindery.target), is the reference for which versions Bindery is built and
tested against.

## The p2 repository

`mvn clean verify` at the top of the repository writes a p2 repository of Bindery's bundles to
`releng/com.humanfactor.emf.bindery.repository/target/repository`. Its contents are listed in
[`category.xml`](../../../releng/com.humanfactor.emf.bindery.repository/category.xml). GitHub Pages also serves main's
repository at `https://sdybiec.github.io/Bindery/p2/`, so a target platform or the Eclipse installer can install
Bindery without building it; for a fixed version, build the repository yourself and point at that folder.

The repository holds only Bindery's own bundles. Everything they require comes from other repositories, listed in
[Dependencies](#dependencies) below.

### The feature

`com.humanfactor.emf.bindery.feature` installs:

| Bundle | Contents |
| --- | --- |
| `com.humanfactor.emf.bindery.core` | The EDocument API, the engine registry and the error catalog |
| `com.humanfactor.emf.bindery.keys` | Business keys: the key policy and the check for duplicates |
| `com.humanfactor.emf.bindery.ui` | The document actions, dialogs (sign-in, errors, Resolve Conflicts, Duplicate Keys), icons |
| `com.humanfactor.emf.bindery.engine.xmi` | The XMI engine |
| `com.humanfactor.emf.bindery.engine.cdo` | The CDO engine, online mode |
| `com.humanfactor.emf.bindery.engine.cdo.ui` | Commit and Rollback commands, the CDO icon and lock overlays |
| `com.humanfactor.emf.bindery.engine.vellum` | The Vellum engine |
| `com.humanfactor.emf.bindery.engine.vellum.ui` | Commit, Update and Sync commands, Checkout and Share, Vellum icons |

### Bundles you install separately

The repository also has bundles the feature leaves out, because they pull in dependencies most applications don't
need. Add them to your product by bundle ID:

| Bundle | Add it when | It needs |
| --- | --- | --- |
| `com.humanfactor.emf.bindery.engine.cdo.offline` | Users work on CDO documents offline (`CdoDocumentEngine.OPTION_OFFLINE`) | CDO's workspace, server and DB store bundles, and H2, all in Eclipse 2025-09 |
| `com.humanfactor.emf.bindery.engine.cdo.server` | A CDO server should refuse duplicate business keys. Install it in the server, not in the application ([Run a CDO server](cdo-server.md#business-keys)) | CDO's server bundle and `com.humanfactor.emf.bindery.keys` |
| `com.humanfactor.emf.bindery.engine.emfstore` | The application uses EMFStore | The EMFStore fork's client |
| `com.humanfactor.emf.bindery.engine.emfstore.ui` | The application uses EMFStore in the Eclipse workbench: Commit, Update, Sync, Checkout and Share commands, and EMFStore's overlays | The EMFStore engine bundle |
| `org.eclipse.emf.emfstore.migration.cambium`, from the EMFStore fork | Stored EMFStore projects must be upgraded to a new metamodel version, on the server and on clients | Cambium and EMFStore's `org.eclipse.emf.emfstore.migration` |
| `com.humanfactor.emf.bindery.codegen` | Developers generate Bindery editors (a development-time tool, not needed at run time) | EMF's code generator |

The offline bundle is a fragment of the CDO engine. Without it, asking for offline mode fails with
[EDOC-109](../reference/errors.md#edoc-109). EMFStore uses the first migrator it finds, so leave the migration bundle
out of a runtime that ships its own EMFStore migrator.

### Dependencies

| Requirement | Version | Where it comes from |
| --- | --- | --- |
| Eclipse platform, EMF, EMF Edit and Edit UI | Eclipse 2025-09 | `https://download.eclipse.org/releases/2025-09/` |
| CDO and Net4j (CDO engine; offline mode adds the server, DB store, workspace and H2 bundles) | CDO 4.28, in Eclipse 2025-09 | The same release repository |
| SLF4J API (Cambium logs through it) | As in Eclipse 2025-09 | The same release repository |
| Cambium (`com.humanfactor.emf:emodel`, `emodel-partitioning`) | 2.3.2, bundles require `[2.3.2,3.0.0)` | Maven Central |
| Tessera (`com.humanfactor.emf:partitioning`) | 2.6.0, the XMI engine requires `[2.6.0,3.0.0)` | Maven Central |
| Vellum client (`repository-core`, `repository-client`, `repository-clientkit`, `repository-clientkit-emf`) | 1.7.0 | Maven Central, group `com.humanfactor.emf` |
| EMFStore client (and server, for the server you run) | The fork's 2.5.0 | `https://sdybiec.github.io/org.eclipse.emf.emfstore.core/releases/2.5.0/` |

The XMI engine requires Cambium and Tessera, and the CDO, Vellum and EMFStore engines all require the XMI engine
(they upgrade an XMI copy of a document, SPI-05), so every installation needs Cambium and Tessera.

Bindery leaves the SLF4J provider to the application. Without one, SLF4J prints one warning and drops Cambium's log
messages. Nothing a user needs is only logged: every failure still reaches the user as an `EDOC-nnn` code.

## Maven Central

Bundles that plain Java and Maven builds can use are also published to Maven Central, under the group
`com.humanfactor.emf`, with the bundle's symbolic name as the artifact ID. The published jar is the bundle itself, so
it also works in OSGi. [`releng/central/bundles.txt`](../../../releng/central/bundles.txt) lists them; today they
are:

- `com.humanfactor.emf.bindery.keys`
- `com.humanfactor.emf.bindery.core`
- `com.humanfactor.emf.bindery.codegen`

The UI, the XMI engine and the engines built on it are in the p2 repository only, because they need EMF Edit UI,
Tessera, CDO or EMFStore, which aren't on Maven Central.

## A reference packaging: the showcase

The showcase product,
[`examples/com.humanfactor.emf.bindery.examples.product/showcase.product`](../../../examples/com.humanfactor.emf.bindery.examples.product/showcase.product),
is a complete application built on Bindery. It is a useful starting point for your own product file:

- It lists the core, UI, XMI engine, Vellum engine and UI, CDO engine and UI, the CDO offline fragment and the
  EMFStore engine and UI, and lets the build add the plug-ins they require (`autoIncludeRequirements="true"`).
- It bundles a Java runtime from JustJ (`org.eclipse.justj.openjdk.hotspot.jre.full.stripped`).
- It starts `org.apache.felix.scr`, `org.eclipse.equinox.common`, `org.eclipse.equinox.event` and
  `org.eclipse.core.runtime` at fixed start levels.
- It sets `-Xmx2g` and keeps its workspace in `bindery-showcase-workspace` in the user's home folder.

The build writes it for Linux, Windows and macOS to
`examples/com.humanfactor.emf.bindery.examples.product/target/products`. The downloads aren't signed. See
[Try the showcase](../getting-started/showcase.md) for running it.

The showcase is an example: it is never published to the p2 repository or to Maven Central.
