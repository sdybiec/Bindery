# Concepts

Four ideas carry the whole API:

- **[Documents and engines](documents-and-engines.md).** A document is one model a user opens and saves as a unit. An engine stores documents in one kind of storage.
- **[Document addresses](addresses.md).** Every document has a URI, and the URI's scheme picks the engine.
- **[Actions](actions.md).** New, Open, Save, Save As..., Close, Save On... and Open From... on every engine, and Commit, Update and Sync on the sharable ones.
- **[Errors and warnings](errors-and-warnings.md).** One catalog of codes for every engine, and warning handlers that answer an action's questions.

The [specification](../../../docs/spec/README.md) states each rule precisely, with an ID such as SPI-03 that these pages cite.
