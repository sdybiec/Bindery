# Document addresses

Every document is named by a URI (SPI-02). The URI's scheme picks the engine, so moving a document to another engine with Save On... gives it a new URI.

| Engine | Form | Example |
| --- | --- | --- |
| XMI | `file:<path>` | `file:/home/dana/models/orders.library` |
| XMI | `platform:/resource/<project>/<path>` | `platform:/resource/Showcase/classics.library` |
| Vellum | `vellum://<server>/<project>/<model>` | `vellum://models.example.com/orders/orders` |
| EMFStore | `emfstore://<host>[:port]/<projectId>/<path>` | `emfstore://models.example.com/_2HLeMPqPEfGNpMb1aG0G3w/sales/Orders` |
| CDO | `cdo://<server>/<repository>/<path>` | `cdo://models.example.com/repo/orders` |

In Java, make them with EMF's `URI` class: `URI.createFileURI(path)`, `URI.createPlatformResourceURI(path, true)`, or `URI.createURI(text)` for the others.

## Per engine

**XMI.** The namespace is the file system, or the Eclipse workspace for `platform:/resource` URIs. A partitioned document keeps its partitions in a folder beside the root file, and attachments in another; the root file's URI names the whole document ([Files (XMI)](../guides/xmi.md)).

**Vellum.** The server's host, and its port if not 8080, then the project ID and the model, each segment percent-encoded. For now a document is a whole project holding one model, and the model segment is the project ID, as in `vellum://models.example.com/orders/orders`; any other model segment fails with [EDOC-101](../reference/errors.md#edoc-101). The engine reaches `vellum://<server>` at `http://<server>`; an application can connect another way, such as over HTTPS, with a `VellumDocumentEngine.Connector` ([Vellum](../guides/vellum.md)).

**EMFStore.** A project holds documents in folders. The first segment is the project's global ID, which the server assigns when the project is shared; the rest are the folders and the document's name. New and Save As... also take `emfstore://<host>[:port]/new/<project name>/<path>`, which names a project to create, and once it's created the document's URI is the one with its global ID. A project in the local workspace that isn't shared yet is `emfstore://<host>[:port]/local/<localId>` until Share ([EMFStore](../guides/emfstore.md)).

**CDO.** The server's host and port, the repository name, then the resource's path in the repository's resource tree, each segment percent-encoded. The namespace is that tree of folders and resources ([CDO](../guides/cdo.md)).

## Display names

`EDocument.getDisplayName()`, and `EDocumentEngine.getDisplayName(uri)` for a document that isn't open, give the name messages use: an XMI file's name without its extension, a Vellum model's name, an EMFStore project's name, or a CDO resource's name. Messages show it in place of the URI ([Errors and warnings](errors-and-warnings.md)).

## Checking an address

A URI the engine can't parse fails with [EDOC-102 Invalid URI](../reference/errors.md#edoc-102), one no engine owns with [EDOC-104](../reference/errors.md#edoc-104), and one that names nothing with [EDOC-101 Not found](../reference/errors.md#edoc-101). `EDocumentNamespace.exists(uri)` asks first without opening.
