---
hide:
  - navigation
---

# Bindery

<p class="bd-lead">One way to open, save and share EMF models, wherever they live.</p>

Bindery gives Eclipse Modeling Framework (EMF) applications the familiar New, Open, Save, Save As... and Close actions, and runs them on any storage engine: plain XMI files, offline-first repositories, or a live shared server. You write your editor once against the `EDocument` API, then point it at the engine you need.

<div class="grid cards" markdown>

-   **Build an application**

    ---

    Set up Eclipse, open your first document, and learn the actions every engine shares.

    [Get started](getting-started/index.md)

-   **Pick an engine**

    ---

    Files with XMI, offline teams with Vellum or EMFStore, a live shared model with CDO.

    [Guides](guides/index.md)

-   **Run it**

    ---

    Install Bindery in an application, configure its engines, and run the servers they reach.

    [Operate](operate/index.md)

-   **Look something up**

    ---

    Every error code, every option, and the Java and TypeScript API.

    [Reference](reference/index.md)

</div>

## Engines

| Engine | Type | Use it when | Addresses |
| --- | --- | --- | --- |
| [XMI](guides/xmi.md) | Filesystem, the default | One user, files on disk. Large models are partitioned with Tessera. | `file:`, `platform:/resource` |
| [Vellum](guides/vellum.md) | Offline sharable | A team shares models but needs to work disconnected and merge later. | `vellum:` |
| [EMFStore](guides/emfstore.md) | Offline sharable | The same, on an existing EMFStore server. | `emfstore:` |
| [CDO](guides/cdo.md) | Online sharable | A team works live on one shared model with transactions and locks. | `cdo:` |

Save On... and Open From... move a document between any two engines, for example from an XMI file to a CDO repository.

![Every engine implements the base SPI; the sharable engines add a shared layer](../../docs/spec/architecture.svg)

## What every engine gives you

- **One API.** New, Open, Save, Save As..., Close, Save On... and Open From..., the root element, the editing domain, attachments, listeners and errors work the same on every engine. Code that uses only them runs unchanged on any engine.
- **Generated editors.** Bindery's code generator adds a document editor to your EMF editor plug-in, with the actions in its menus and toolbars.
- **Model upgrades.** Documents saved with an older version of their metamodel are upgraded with Cambium when they open, after the user agrees.
- **One error catalog.** Every engine reports failures with the same `EDOC-nnn` codes and messages.
- **The browser too.** The same API runs in web apps on Sapwood, with XMI and Vellum engines.

## Try it

The [showcase](getting-started/showcase.md) is a small Eclipse application that edits libraries of books with Bindery, on files and on Vellum, CDO and EMFStore servers it runs itself. Its browser version runs at [sdybiec.github.io/Bindery/showcase/](https://sdybiec.github.io/Bindery/showcase/).

!!! note "Status"
    Bindery is in development, and its API may still change. The [specification](../../docs/spec/README.md) is the source of truth; these pages explain it for people building and running applications.

## The project family

| Project | Role |
| --- | --- |
| **Bindery** | Persistence framework and the `EDocument` API |
| [Vellum](https://sdybiec.github.io/Vellum/) | Offline-first model repository |
| [Tessera](https://github.com/sdybiec/EMF-Model-Partitioning) | Partitioning for large models |
| [Cambium](https://github.com/sdybiec/EMF-Model-Evolution) | Model migration between metamodel versions |
| [Sapwood](https://github.com/sdybiec/Sapwood) | EMF for TypeScript and the browser |
