# Bindery in the browser

Bindery for browser apps offers the EDocument API in TypeScript, on top of [Sapwood](https://github.com/sdybiec/Sapwood), EMF for TypeScript. The actions, names, EDOC codes and messages are the desktop's, as asynchronous calls: each returns a promise and never blocks (WEB-01). The XMI it reads and writes is the desktop XMI engine's, byte for byte (WEB-03), so documents move between Eclipse and the browser unchanged.

## Packages

| Package | Folder | Holds |
| --- | --- | --- |
| `@humanfactor/bindery-web` | `web/` | The EDocument API, the XMI engine, attachments, business keys, the error catalog and its messages, and the Bindery icons (`@humanfactor/bindery-web/icons/*`) |
| `@humanfactor/bindery-web-vellum` | `web-vellum/` | The Vellum engine, on Vellum's Sapwood binding. An app that only needs XMI documents needs nothing from Vellum. |
| `@humanfactor/bindery-web-emfstore` | `web-emfstore/` | The EMFStore engine, on the EMFStore fork's browser client. See [EMFStore in the browser](emfstore.md). |

None of the packages is published to npm. Depend on them by path, as the browser showcase does:

```json
"dependencies": {
  "@emf-sapwood/core": "0.5.2",
  "@emf-sapwood/edit": "0.5.2",
  "@emf-sapwood/storage": "0.5.2",
  "@emf-sapwood/xmi": "0.5.2",
  "@humanfactor/bindery-web": "file:../../web"
}
```

`@humanfactor/bindery-web` depends on Sapwood's `@emf-sapwood/core`, `xmi`, `edit` and `storage`, each at exactly the version its `package.json` names, and on nothing else. The packages export their TypeScript sources (`src/index.ts`), so build your app with a bundler that compiles TypeScript, such as Vite. They run in browsers and in Node.js 22.18 or later. If your app bundles several copies of Sapwood, deduplicate them: Sapwood tells model objects by class.

The Vellum package also needs Vellum's JavaScript packages, which come from npm (`@emf-vellum/sapwood` and what it depends on, at the version `web-vellum/package.json` names): see [Vellum in the browser](vellum.md).

## Register your metamodel

Documents are read against the packages in Sapwood's global package registry (`globalRegistry`), as EMF reads against `EPackage.Registry.INSTANCE`. Register your packages before you open documents. Open of a document whose metamodel isn't registered fails with [EDOC-201](../reference/errors.md#edoc-201).

A model with attachments also needs Bindery's types package, `http://www.humanfactor.com/bindery/types/1.0.0`, which you load from `com.humanfactor.emf.bindery.core/model/types.ecore`. Two things a Sapwood app does that EMF does for you: resolve references to Ecore's own types through the registry before registering a package, and convert `Attachment` values, which `installAttachmentConversion()` sets up. `examples/showcase-web/src/model.ts` does both.

## Engines and documents

Create an `EDocumentEngines`, register each engine, and open documents through it. It finds the engine by the URI's scheme, and fails with [EDOC-104](../reference/errors.md#edoc-104) when none serves it (WEB-02):

```ts
import {
  type EDocumentDiagnostic,
  EDocumentEngines,
  EDocumentException,
  XmiDocumentEngine,
} from "@humanfactor/bindery-web";

const engines = new EDocumentEngines();
engines.register(new XmiDocumentEngine());

const confirm = async (diagnostic: EDocumentDiagnostic) => window.confirm(diagnostic.message);
try {
  const document = await engines.open("opfs:/projects/orders.library", { confirm });
  // edit through document.editingDomain and document.commandStack
  await document.save();
  await document.close("discard");
} catch (e) {
  if (e instanceof EDocumentException) console.log(e.code, e.message);
  else throw e;
}
```

- **Documents.** An `EDocument` has `uri`, `displayName`, `engine`, `rootResource`, `root`, `editingDomain` and `commandStack`, and `isOpen`, `isSaveNeeded` and `isReadOnly`. `save()`, `saveAs(uri)`, `saveOn(uri)` and `close(unsavedChanges)` return promises. Edits go through Sapwood's editing domain and command stack, so every change can be undone and the document knows when it has unsaved changes (WEB-05).
- **Close.** With unsaved changes, pass `"save"` or `"discard"`; without one, Close throws.
- **Already open.** One `EDocumentEngines` holds at most one open document per URI: Open returns the open one as it is, and New and Save On... to its URI fail with [EDOC-105](../reference/errors.md#edoc-105). `getOpen(uri)` returns the open one.
- **Errors.** A failed action rejects with an `EDocumentException` carrying `code`, `error`, `values` and the catalog's message, the same text the desktop shows. A programming error, such as an action on a closed document, throws an ordinary `Error`.
- **Asking the user.** Where the desktop asks its warning handler, the browser takes a `confirm(diagnostic)` option that resolves to whether to go ahead. Without it, the action doesn't go ahead and fails with the warning's code, such as [EDOC-103](../reference/errors.md#edoc-103) before replacing a document.
- **Listeners.** `addListener` takes an `EDocumentListener` with optional `saved`, `dirtyChanged`, `closed`, and for shared documents `serverChanged` and `statesChanged`.
- **Save On...** writes a copy to another URI, on any registered engine, through `engines.saveOn(document, uri, options)`, and opens the copy as its own document. Unlike the desktop, the original stays open, unchanged.

## Where XMI documents live (WEB-04)

| Scheme | Where | Writable |
| --- | --- | --- |
| `opfs:` | The browser's Origin Private File System, by path: `opfs:/projects/orders.library` | Yes |
| `picked:` | A file or folder the user picked. Register the handle from the browser's file picker with `pick(handle)`, or from the folder picker with `pickFolder(handle)`, and use the URI it returns | Yes, once the browser grants write access |
| `mem:` | In memory, for tests and documents nobody stores | Yes |
| `http:`, `https:` | A document on a web server | No: documents open read-only, and Save fails with [EDOC-402](../reference/errors.md#edoc-402) |

`XmiDocumentEngine`'s constructor takes `opfsRoot`, `fetch`, `headers` (for example an `Authorization` header for http(s)) and `memory`, a shared `mem:` store. Details are in [XMI in the browser](xmi.md).

## Business keys

The [key policy](../guides/sharing-and-conflicts.md#elements-with-the-same-key-sh-10) that a model gives with `eKeys` and its annotation works in the browser too. An app can check a document, or the lists of one object while a form edits it:

```ts
import { EDocumentKeyCheck, EDocumentKeyPolicies } from "@humanfactor/bindery-web";

const check = new EDocumentKeyCheck(new EDocumentKeyPolicies());
for (const duplicate of check.check(document.rootResource.contents)) {
  const keys = duplicate.policy.keys.map((key) => key.name).join(", ");
  console.log(`${duplicate.elements.length} elements have the same ${keys}: ${duplicate.values.join(" ")}`);
}
```

The Vellum engine also stops a Commit for a duplicate the user has to decide ([Elements with the same key](vellum.md#elements-with-the-same-key)). The XMI engine doesn't check keys, as on the desktop.

## Not in the browser yet

- **Writing partitioned documents (FS-03).** Partitioned documents open read-only: no Save, Save As... or Save On... from one, and New or Save As... never write one.
- **Upgrading (SPI-05).** A document older than the registered package's version fails to open with [EDOC-202](../reference/errors.md#edoc-202). With the `readOnly` option it opens read-only at its own version instead.
- **CDO.** The browser has XMI, Vellum and EMFStore engines only.
- **EMFStore** documents have no attachments, version history or business keys in the browser, ([Limits](emfstore.md#limits)). Changes that aren't committed outlive the page only if you turn on [local copies](emfstore.md#work-offline).
- **Vellum** documents can't be upgraded in the browser ([Model upgrades](vellum.md#model-upgrades)), and a model segment other than the project isn't opened yet.

The browser showcase, `examples/showcase-web`, uses both packages end to end; see [Try the showcase](../getting-started/showcase.md). The full rules are in [05-browser.md](../../../docs/spec/05-browser.md).
