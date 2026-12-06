<h1>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/svg/emf-bindery-lockup-dark.svg">
    <img src="docs/brand/svg/emf-bindery-lockup.svg" alt="EMF Bindery" height="64">
  </picture>
</h1>

**One way to open, save and share EMF models, wherever they live.**

<!-- Badges: replace the placeholders once CI and releases exist -->
![Build](https://img.shields.io/badge/build-pending-lightgrey)
![License](https://img.shields.io/badge/license-TBD-lightgrey)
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
- **Model upgrades.** Documents saved with an older metamodel version are upgraded with Cambium when they open.
- **One error catalog.** Every engine reports failures with the same `EDOC-nnn` codes and messages.

## Quick example

> The API below is illustrative and will change as the implementation settles.

```java
URI uri = URI.createPlatformResourceURI("/library/orders.xmi", true);

EDocument doc = EDocumentEngines.forUri(uri).open(uri);
Library library = (Library) doc.getRoot();

library.setName("Main library");
doc.save();

// Move the same document to a shared CDO repository
doc.saveOn(URI.createURI("cdo://models.example.com/repo/orders"));
doc.close();
```

## Project family

Bindery is one of four related EMF projects:

| Project | Role |
| --- | --- |
| **Bindery** | Persistence framework and EDocument API |
| **Vellum** | Offline-first model repository |
| **Tessera** | Partitioning for large models |
| **Cambium** | Model migration between metamodel versions |

## Status

Bindery is in design, and the API is not yet stable. The draft specification is in [docs/spec](docs/spec/README.md), and the logo and brand files are in [docs/brand](docs/brand/USAGE.md).

## License

To be decided.
