# Guides

## Engines

Each guide says when to choose the engine, the addresses it takes, how the actions behave on it, its options, and what its UI bundle adds.

| Guide | Read it when |
| --- | --- |
| [Files (XMI)](xmi.md) | You store documents as files, alone or before choosing a server. It's the default engine. |
| [Vellum](vellum.md) | A team shares models, works offline, and merges later. |
| [CDO](cdo.md) | A team works live on one shared model, with transactions and locks, or offline with CDO's offline mode. |
| [EMFStore](emfstore.md) | You already run an EMFStore server. |

## Building applications

| Guide | Covers |
| --- | --- |
| [Generated editors](generated-editors.md) | Bindery's code generator: a document editor for your model, with the actions in its menus |
| [Attachments](attachments.md) | Images and files stored with a document, on every engine |
| [Large models](large-models.md) | Partitioning with Tessera, eviction budgets, and what each engine does with big models |
| [Sharing and conflicts](sharing-and-conflicts.md) | Commit, Update and Sync, element states, conflicts and how users resolve them, locks |
| [Moving documents between engines](moving-documents.md) | Save On... and Open From... |
| [Upgrading documents](upgrading.md) | What happens when a document was saved with an older version of its metamodel |
| [Replicas](replicas.md) | Read-only copies that follow the server, for web sites and services that read a shared model |

## In the browser

[Bindery in the browser](../browser/index.md) covers the TypeScript packages, with an XMI engine and a Vellum engine on Sapwood.
