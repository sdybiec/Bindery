# User guide

<p class="bd-lead">One way to open, save and share EMF models, wherever they live.</p>

Bindery brings a consistent document experience to Eclipse Modeling Framework (EMF) applications. An EDocument can live in a local XMI file, in an offline-first model repository, or on a live CDO server. Its editor uses the same basic actions regardless of the persistence engine.

This guide is for application developers evaluating or integrating Bindery, and for people using a Bindery-enabled editor. It also walks through the desktop and browser showcases, which provide an approachable way to see the engines in action.

## Find your starting point

| I want to… | Start here |
| --- | --- |
| **Understand the framework and choose a storage engine** | [Overview](overview.md): what Bindery does, architecture and engine selection |
| **Try the software without developing an application** | [Getting started](getting-started.md): build, desktop quick start and moving a document |
| **Work on shared documents and understand conflicts** | [Collaboration](collaboration.md): offline collaboration and the other shared engines |
| **Handle large documents, attachments and upgrades** | [Working with documents](documents.md): storage and model evolution |
| **Try browser-based EMF editing** | [Browser](browser.md): browser showcase and browser integration |
| **Build a Bindery-enabled editor or service** | [Developer integration](developers.md): Java API and Eclipse integration |
| **Diagnose problems and find my way around the repository** | [Reference](reference.md): status, troubleshooting and repository reference |

## About this guide

This guide is the illustrated *Overview and User Guide* to Bindery, brought into the doc site. It describes Bindery as it is on `main`. Bindery is still evolving: the root POM is `0.1.0-SNAPSHOT` and the API is not yet stable, so the examples describe `main`, not a released binary.

The guide gives the whole picture in one pass. Where another part of this site covers a topic in more depth, a **More:** link points there; the [specification](../../../docs/spec/README.md) remains the source of truth for every behavior described here.
