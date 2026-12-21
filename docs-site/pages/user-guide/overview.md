# Overview

## 1. What Bindery does

An EMF application normally knows how to edit EObjects, but how it persists them depends on its storage technology. Bindery isolates document persistence from the editor: the application can open a URI, edit a model through its editing domain and save it through EDocument without making every editor implement file storage or repository protocols.

<figure markdown>
![Before and after comparison: three editors with separate lifecycle logic versus three editors calling the Bindery common API over XMI, Vellum and CDO.](../assets/user-guide/01_before_and_after_bindery.svg)
<figcaption>Figure 1. A common EDocument lifecycle replaces duplicated engine-specific editor logic.</figcaption>
</figure>

The EDocument is the user's unit of work, not necessarily one physical file. Its URI identifies it (SPI-02), one root resource provides the entry point (SPI-04), and its content type is the root package's versioned namespace URI (SPI-08). A document can include partition resources and attachment content behind that entry point.

### Document anatomy and architecture

<figure markdown>
![Cutaway of a logical document containing identity metadata, a root resource, three optional partitions, attachment attributes and an engine-specific binary content store.](../assets/user-guide/03_anatomy_of_edocument.svg)
<figcaption>Figure 2. EDocument identity, root resource, optional partitions and referenced attachment content.</figcaption>
</figure>

<figure markdown>
![Repository architecture: generated editors and application code call the base EDocument SPI; the filesystem engine extends it directly, and the offline and online sharable engines extend it through the shared engine features.](../assets/user-guide/repository-architecture.png)
<figcaption>Figure 3. Repository SPI architecture (conceptual; not all current requirements or engine modes). It shows the first requirements of each layer: the base SPI also has SPI-11 (events), the shared layer SH-07 to SH-09 (sign-in, element states, conflicts), the online layer ON-05, ON-06 and ON-10 (queries, history and branches, locks), and the CDO engine also has an offline mode.</figcaption>
</figure>

More: [Documents and engines](../concepts/documents-and-engines.md); the specification's [overview and architecture](../../../docs/spec/00-overview.md) and [base SPI](../../../docs/spec/01-base-spi.md).

## 2. Choose a persistence engine

Choose by the way your users share data and by where their work must survive. The same base action vocabulary does not imply identical storage or collaboration semantics.

<figure markdown>
![The Classics library editor calls EDocument. Its persistence options include XMI, Vellum, EMFStore, CDO offline and CDO online.](../assets/user-guide/02_one_document_many_places.svg)
<figcaption>Figure 4. Filesystem, offline sharable and online sharable engines all implement the base document SPI.</figcaption>
</figure>

| Engine / type | Best fit | What Save does |
| --- | --- | --- |
| ![](../../../docs/brand/icons/xmi.svg#only-light){ width="16" } ![](../../../docs/brand/icons/xmi-dark.svg#only-dark){ width="16" } **XMI**, filesystem | Local work, simple exchange, large file-backed models with Tessera. | Writes changes to disk. |
| ![](../../../docs/brand/icons/vellum.svg#only-light){ width="16" } ![](../../../docs/brand/icons/vellum-dark.svg#only-dark){ width="16" } **Vellum**, offline sharable | Distributed team, intermittent connectivity, operation-based versions. | Saves the local model and pending operations. |
| **EMFStore**, offline sharable | Existing EMFStore deployments; whole projects fit in memory. | Saves the local workspace. |
| ![](../../../docs/brand/icons/cdo.svg#only-light){ width="16" } ![](../../../docs/brand/icons/cdo-dark.svg#only-dark){ width="16" } **CDO online**, online sharable | Live multi-user work, lazy loading, repository transactions, locks and queries. | Commits the server transaction. |
| ![](../../../docs/brand/icons/cdo.svg#only-light){ width="16" } ![](../../../docs/brand/icons/cdo-dark.svg#only-dark){ width="16" } **CDO offline**, offline mode | Existing CDO repository needing disconnected work; special server setup required. | Commits to the local repository copy. |

### How Bindery fits the project family

<figure markdown>
![Official Bindery, Tessera, Vellum, Cambium and Sapwood marks with their complementary project roles.](../assets/user-guide/04_bindery_ecosystem.svg)
<figcaption>Figure 5. Bindery integrates related technologies for partitioning, collaboration, metamodel evolution and browser modeling.</figcaption>
</figure>

| Project | Role in an application |
| --- | --- |
| **Bindery** | Document lifecycle, engine SPI, UI contribution, error catalog. |
| [Tessera](https://github.com/sdybiec/EMF-Model-Partitioning) | Partitions large XMI models and manages loaded partitions. |
| [Cambium](https://github.com/sdybiec/EMF-Model-Evolution) | Migrates model instances between metamodel versions. |
| [Vellum](https://sdybiec.github.io/Vellum/) | Versioned, offline-first shared repository; works at model-operation level. |
| [Sapwood](https://github.com/sdybiec/Sapwood) | EMF-style modeling, XMI and change recording in TypeScript; basis of Bindery's web API. |

Start with XMI if you do not require shared storage. Choose Vellum for disconnected collaboration, online CDO for live collaboration, or EMFStore/CDO offline where an existing repository dictates the choice. Do not assume all engine-specific APIs are supported everywhere: the [capability matrix](../../../docs/spec/02-engines.md#capability-matrix) says which engine offers what.

More: the engine guides, [Files (XMI)](../guides/xmi.md), [Vellum](../guides/vellum.md), [CDO](../guides/cdo.md) and [EMFStore](../guides/emfstore.md); [Bindery in the browser](../browser/index.md).
