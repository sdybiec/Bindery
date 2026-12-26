# Get started

Bindery is a set of Eclipse bundles. You add them to an EMF application's target platform, and your code opens, edits and saves models through the `EDocument` API instead of through EMF resources directly.

1. **[Set up Eclipse](eclipse.md).** Install an Eclipse with the right tools and Bindery's target platform, with one link for the Eclipse Installer.
2. **[Your first document](first-document.md).** Create, open, edit, save and close a document in a few lines of Java.
3. **[Try the showcase](showcase.md).** Run the showcase application to see every engine at work, on your desktop or in the browser.

Then read [Concepts](../concepts/index.md) for the model behind the API, and the [Guides](../guides/index.md) for the engine you use.

## What you need

- **Java 21.** Every bundle requires `JavaSE-21`.
- **Eclipse 2025-09** as the target platform, with EMF. Bindery's target definition, `releng/bindery.target`, also brings in Cambium, Tessera, Vellum's client and EMFStore's client from where each is published.
- **Maven 3.9.9 or later**, to build Bindery from source with Tycho.
- **Node.js 22**, only for the browser packages.

## Which bundles to use

| Bundle | What it has | You need it for |
| --- | --- | --- |
| `com.humanfactor.emf.bindery.core` | The `EDocument` API, the engine registry, the error catalog, the `Attachment` type | Always |
| `com.humanfactor.emf.bindery.keys` | Business keys: the key policy and the check for duplicates | The Vellum, EMFStore and CDO engines need it; also to check keys in your own code |
| `com.humanfactor.emf.bindery.engine.xmi` | The XMI engine, with Tessera partitioning | Files; it's the default engine |
| `com.humanfactor.emf.bindery.ui` | Document actions, dialogs, the namespace browser, icons | Eclipse UI applications |
| `com.humanfactor.emf.bindery.codegen` | Additions to EMF's code generator | Generating document editors |
| `com.humanfactor.emf.bindery.engine.vellum` and `.engine.vellum.ui` | The Vellum engine and its commands | Vellum servers |
| `com.humanfactor.emf.bindery.engine.cdo`, `.engine.cdo.ui` and `.engine.cdo.offline` | The CDO engine, its commands, and its offline mode | CDO servers |
| `com.humanfactor.emf.bindery.engine.emfstore` and `.engine.emfstore.ui` | The EMFStore engine and its commands | EMFStore servers |

[Install Bindery in an application](../operate/install.md) says where each comes from and which feature installs them.
