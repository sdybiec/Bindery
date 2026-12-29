# Large models

Each engine handles models too large to load comfortably in its own way. On XMI you partition the document with Tessera and can cap how much of it stays in memory (FS-03). CDO loads objects from the server as they are reached if the model's classes were made for it. EMFStore and Bindery's Vellum engine load the whole model. This page covers what you set up and what your code has to respect on each.

| Engine | Strategy | What you do |
| --- | --- | --- |
| XMI | Tessera partitions, with an optional eviction budget | Register partition boundaries; set `OPTION_EVICTION_BUDGET` if memory must be capped |
| CDO | With classes made for CDO, objects load from the server as they are reached; with plain EMF classes, Open fetches the whole document in one go (ON-04). See [Models on CDO](#models-on-cdo-on-04) | Generate the model for CDO if a document doesn't fit in memory |
| EMFStore | The whole project in memory; Update and Checkout fetch large change sets in pages | Keep projects within memory, or move them to Vellum or CDO |
| Vellum | Bindery's engine loads the whole model; Vellum's own large-model mechanism is defined in the [Vellum repository](https://github.com/sdybiec/Vellum) (OFF-07) | Nothing in Bindery today |

## Partitioning XMI documents (FS-03)

A partitioned document is a small descriptor file, which is the document and keeps the name you gave it, and a sibling folder of partitions: `Orders.library` keeps them in `Orders.library.partitions/`. The namespace lists only the descriptor.

Where a model splits is set per content type. Register the containment references Tessera fragments on with the `partitioning` extension point of `com.humanfactor.emf.bindery.engine.xmi`. The showcase's Library model splits at each book:

```xml
<extension point="com.humanfactor.emf.bindery.engine.xmi.partitioning">
   <contentType nsURI="http://www.humanfactor.com/bindery/examples/library/1.0.0">
      <boundary eClass="Library" reference="books"/>
   </contentType>
</extension>
```

`eClass` names the class in the content type's package that owns the reference. Each boundary reference must be generated with `containmentProxies="true"`. A content type without boundaries is never partitioned.

- **New and Save As...** write a partitioned document when the content type has boundaries, and plain XMI when it has none or `XmiDocumentEngine.OPTION_PARTITIONED` is `false`. Save On... to an XMI URI partitions too, because it creates the target with New.
- **Open and Save** keep the form the document has. Open never rewrites plain XMI as partitioned, so Save As... is how a plain document becomes partitioned.
- **Unpartitioning.** Save As... with `OPTION_PARTITIONED` set to `false` writes one XMI file. It loads every partition, so it needs memory for the whole model.
- **References from other documents** into objects that partitioning or unpartitioning moved aren't rewritten; those documents report [EDOC-303](../reference/errors.md#edoc-303) when they open.

Every command your editing domain's stack executes, undoes or redoes runs inside one Tessera operation, so Tessera maintains the partitions at the end of each. A missing partition file fails with [EDOC-304](../reference/errors.md#edoc-304), naming the partition. A partition that changed on disk after the document read it fails Save with [EDOC-403](../reference/errors.md#edoc-403).

## Capping memory with an eviction budget

By default a partitioned document keeps every partition it has loaded until Close, so memory grows with what the user touches. To cap it, pass `XmiDocumentEngine.OPTION_EVICTION_BUDGET` to New or Open: an `Integer`, the number of partitions Tessera keeps in memory. Absent or `0`, nothing is evicted; a negative value is refused with `IllegalArgumentException`. The option is ignored for a document that is one XMI file.

```java
Map<String, Object> options = Map.of(XmiDocumentEngine.OPTION_EVICTION_BUDGET, 40);
EDocument document = EDocumentEngines.getDefault().open(uri, options, monitor);
```

What the budget means in practice:

- **Only Save writes.** A partition with unsaved changes stays in memory until Save (Tessera's `REFUSE_DIRTY` policy). The budget limits saved partitions only, so a document with many unsaved changes can exceed it.
- **Dead copies.** An evicted partition's objects become dead copies: proxies that keep their URI and old values, with their adapters removed. A later access loads the partition again as new objects. Don't hold on to elements across evictions and write to them directly; Tessera refuses that with `StaleObjectException`.
- **Commands act on live objects.** The engine's editing domain replaces each dead copy among a command's owner, value and collection with its live object before the command runs, loading its partition, as Tessera's `TesseraEditingDomain` does. If you supply your own domain with `EDocument.OPTION_EDITING_DOMAIN_FACTORY` and set a budget, you must do the same, for example by extending `TesseraEditingDomain`.
- **A failed command is reported.** A command that still writes a dead copy fails with [EDOC-307](../reference/errors.md#edoc-307) and changes nothing. `{element}` is the label of the element written to. The command stack tells its `ExecutionListener`s with `failed(stack, execution, command, exception)` before `ended`, rather than only logging the failure as EMF's `BasicCommandStack` does.

```java
document.getCommandStack().addExecutionListener(new EDocumentCommandStack.ExecutionListener() {
    @Override
    public void failed(EDocumentCommandStack stack, EDocumentCommandStack.Execution execution, Command command,
            Exception failure) {
        // An EDocumentException with EDOC-307 when the change reached an unloaded element
    }
});
```

## Undo across eviction

The undo history keeps the objects its commands touched, and after Save their partitions could be evicted. So with a budget the document's command stack is Tessera's `HoldingCommandStack`, which keeps loaded the partitions of the objects each command in the history acts on, while the command can still be undone or redone.

`XmiDocumentEngine.OPTION_UNDO_PARTITIONS`, an `Integer` of at least 1, limits how many partitions the history keeps this way; without it, the limit is the budget. When a new command would take the history past the limit, the oldest commands leave the history. Their changes stay; only Undo goes back less far. The stack's `ExecutionListener`s hear `historyShortened(stack, count)` (SPI-06), so you can tell the user. A generated editor puts it on the status line: "The oldest change to Orders can no longer be undone, to save memory."

## Views over an unloading document: `EDocumentUnloading`

A document that can unload parts of its model implements the core interface `EDocumentUnloading`. The XMI engine's documents do; check `isUnloading()`, which is false without a budget.

| Method | Use it to |
| --- | --- |
| `show(elements)` | Report what your views show, such as the selection and expanded tree nodes, so their partitions are evicted last |
| `select(selected)` | Keep the partitions of the selection loaded until it changes, since actions and the Properties view change selected elements. Give it live elements. |
| `current(element)` | Get the live element for a dead copy, loading its partition; `null` if it was deleted since. Use it on what a view hands out. |
| `isPart(resource)` | Leave out of a resource-set view the resources that are parts of the document, such as partitions other than the root's |
| `onUnloaded(executor, refresh)` | Refresh once after parts are unloaded, on your UI thread; close the returned `AutoCloseable` to stop |

A held partition counts against the budget, so leave room for at least two partitions beyond those selected and shown. A generated editor does all of this through `EDocumentEditorSupport.manage(viewer)` and sets its options in its generated `documentOptions()` method, which you change by hand (`@generated NOT`) to set the budget. See [Generated editors](generated-editors.md).

## Models on CDO (ON-04)

CDO can load a document piece by piece only if its objects are CDO's own. A model has such objects if it is dynamic, without Java classes, or if its classes were generated with CDO's settings in the GenModel: **Root Extends Interface** `org.eclipse.emf.cdo.CDOObject`, **Root Extends Class** `org.eclipse.emf.internal.cdo.CDOObjectImpl` and **Feature Delegation** `Reflective`. Reading a long list then fetches up to 1,000 elements at a time, and server queries (ON-05) load only what they match.

The classes that EMF generates by default are plain EMF ones. CDO stores them too, but loads the whole document as soon as its root is reached. The engine fetches it from the server in one go, so opening is quick, but the document has to fit in memory.

What your application does with the model counts as well: an adapter that attaches to every element, such as an `EContentAdapter`, reaches all of them.

## In the browser

The browser's XMI engine opens partitioned documents read-only and takes an `evictionBudget` option, with `document.partitions` to reach unloaded parts. See [XMI in the browser](../browser/xmi.md#partitioned-documents).

The full rules are in [02-engines.md](../../../docs/spec/02-engines.md), Partitioning (FS-03), and the per-engine options in [Options](../reference/options.md).
