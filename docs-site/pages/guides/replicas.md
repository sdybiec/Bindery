# Replicas for applications that read

Some applications only read a shared model, and read it often: a web site that shows a catalog, a search indexer, a report. A document serves them badly, because it is made for one user who edits. A **replica** is a read-only copy of a stored document in your application's memory that follows the newest version on the server by itself (REP-01 to REP-05).

| | Document (`EDocument`) | Replica (`EDocumentReplica`) |
| --- | --- | --- |
| Made for | One user who edits | An application with many readers |
| Threads | One at a time | Any number, each read seeing one whole version |
| New versions | When someone runs Update | By itself |
| Save, undo, conflicts | Yes | None |
| Without the server | Opens a copy it kept, on the offline engines | Keeps serving its last version, and can start from a folder |

[Vellum](vellum.md) and [EMFStore](emfstore.md) have replicas. On XMI and CDO, `getReplicas()` returns null. The browser packages have none: serve browsers from a replica on your server, as the example does.

## The example

The library catalog in [`examples/com.humanfactor.emf.bindery.examples.catalog`](../../../examples/com.humanfactor.emf.bindery.examples.catalog) is a small web application on a replica, with the JDK's web server. Its page lists a library's books and changes when someone commits. The code on this page comes from it.

To try it in the [showcase](../getting-started/showcase.md):

1. Open Classics, and choose File > Save On... to put it on the Vellum demo server, as `vellum://localhost:47801/classics/classics`.
2. Choose Showcase > Show in Web Catalog. The page opens at `http://localhost:47804/`.
3. Change a title, Save, and choose File > Commit. The page follows within a few seconds.

It also runs by itself, without a window, as it would on a web server. While the showcase runs, start it a second time with the catalog's application, a workspace of its own and the library's address:

```bash
CATALOG_USER=demo CATALOG_PASSWORD=demo CATALOG_FOLDER="$HOME/catalog-copy" ./bindery-showcase -nosplash -consoleLog \
  -application com.humanfactor.emf.bindery.examples.catalog.server -data "$HOME/catalog-workspace" \
  vellum://localhost:47801/classics/classics
```

Set `CATALOG_PORT` as well if the showcase's own catalog uses 47804. The example answers only on this computer and asks for no sign-in. Add both before you serve anything real.

## Open a replica

Open one replica for each document when your application starts, and share it. Don't open one for each user or request: each holds the whole document in memory.

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/LibraryCatalog.java#open -->
```java
EDocumentReplicas replicas = EDocumentEngines.getDefault().getEngine(uri).getReplicas();
if (replicas == null) { // XMI and CDO have none
    throw new IllegalArgumentException("Bindery has no replicas for " + uri);
}
replica = replicas.open(uri, options, new EDocumentReplicaListener() {
    @Override
    public void changed(EDocumentReplica changed, EDocumentReplicaChange change) {
        generation.incrementAndGet(); // drops what was made from the version before
        listeners.forEach(Runnable::run);
    }

    @Override
    public void deleted(EDocumentReplica deleted) {
        listeners.forEach(Runnable::run); // the last version can still be read
    }
}, new BasicMonitor());
```

Without a saved copy, `open` loads the whole document first. The listener is an argument of `open`, so no change falls between opening and listening.

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/CatalogApplication.java#options -->
```java
/** @return the options to open a replica with: an account that may only read the library, and a folder, or null */
public static Map<String, Object> options(String user, String password, String folder) {
    Map<String, Object> options = new HashMap<>();
    if (user != null && password != null) {
        options.put(EDocument.OPTION_CREDENTIAL_PROVIDER, (EDocumentCredentialProvider) request ->
                new EDocumentCredentialProvider.Credentials(user, password.toCharArray()));
    }
    if (folder != null) {
        options.put(EDocumentReplicas.OPTION_FOLDER, new File(folder)); // holds the library unencrypted
    }
    return options;
}
```

- **Use an account of its own that may only read.** The replica keeps its password in memory to sign in again when a session ends. On EMFStore, closing a replica ends the session of every client signed in as the same user.
- **A changed password** isn't asked for again. Close the replica and open it again, with the same folder.
- **`OPTION_FOLDER`** names a folder for this replica alone. With it, your application starts even when the server is away. The model is in it unencrypted, so protect it like the data itself.
- **`OPTION_UPDATE_DELAY`** is how long to wait for more commits after hearing of one, 1 second by default.

## Read

`read` runs your code on a model that doesn't change until the code returns.

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/LibraryCatalog.java#read -->
```java
private static Map<String, Object> describe(EDocumentReplicaModel model) {
    Map<String, Object> described = new LinkedHashMap<>();
    if (model.getRoot() instanceof Library library) { // null if a commit deleted it
        described.put("name", library.getName());
        described.put("books", library.getBooks().stream().map(book -> summarize(model, book)).toList());
    }
    return described; // text, numbers and lists: nothing of the model leaves the read
}
```

- **Return values or copies, never elements.** An element used after the read can change while you look at it.
- **Be quick, and don't wait for the network.** An update waits for running readers, and later readers can wait for the update.
- **Never change the model.**
- **Don't call `refresh` or `close` from a reader.** Both throw `IllegalStateException`.

Every element has an ID that is the same in every version and every replica of the document, so it can go into an address:

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/LibraryCatalog.java#element -->
```java
/** @return one book, or null if the library has none with this ID, such as one deleted since the page was made */
public Page book(String id) {
    Map<String, Object> book = replica.read(model -> {
        if (!(model.getElement(id) instanceof Book found)) {
            return null;
        }
        Map<String, Object> details = summarize(model, found);
        details.put("summary", found.getSummary());
        EDocumentAttachment cover = found.getCover(); // its name and type, but not its content
        details.put("cover", cover == null ? null : cover.getName());
        return details;
    });
    return book == null ? null : page(book);
}
```

An attachment's name, type and digest can be read, but its content isn't in a replica. An application that serves pictures needs its own copy of the files, or a document open beside the replica. See [Attachments](attachments.md).

## Follow changes

A listener hears of each update after readers can see it. Listeners are called one at a time on the replica's own thread, so do no slow work there. The example only counts changes, and makes its answer again when it is next asked for:

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/LibraryCatalog.java#cache -->
```java
/** @return the library's name and its books, made once for each version */
public Page overview() {
    long now = generation.get(); // before reading: a change in between leaves this one out of date, not the next
    Cached cached = overview;
    if (cached == null || cached.generation() != now) {
        cached = new Cached(now, page(replica.read(LibraryCatalog::describe)));
        overview = cached;
    }
    return cached.page();
}
```

`EDocumentReplicaChange` says more, for a cache with many entries: `elements()` holds the IDs of the changed elements and `types()` their classes. When `reloaded()` is true, both are empty and anything may have changed, so drop everything.

To tell browsers, the example sends an event for each change, and the page then asks for the new content:

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/CatalogServer.java#events -->
```java
/** Tells a page of every change until it goes away, with server-sent events. */
private void events(HttpExchange exchange) throws IOException {
    Semaphore changes = new Semaphore(0);
    Runnable listener = changes::release; // quick: the replica waits for its listener
    catalog.addListener(listener);
    try (exchange) {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        String next = "retry: 2000\n\n";
        while (true) {
            out.write(next.getBytes(StandardCharsets.UTF_8)); // fails once the page is gone
            out.flush();
            boolean changed = changes.tryAcquire(15, TimeUnit.SECONDS);
            changes.drainPermits(); // several changes need one event
            next = changed ? "event: changed\ndata:\n\n" : ": still here\n\n";
        }
    } catch (InterruptedException closing) {
        Thread.currentThread().interrupt();
    } finally {
        catalog.removeListener(listener);
    }
}
```

**HTTP caching.** Don't use the replica's version alone as an `ETag`. The same version can have other content after the document's metamodel was upgraded. The example uses a digest of the answer; the version together with the metamodel's version works too.

## Show how current it is

When the server can't be reached, the replica keeps its last version and tries again by itself. Reading goes on, so tell your users and your monitoring:

<!-- source: examples/com.humanfactor.emf.bindery.examples.catalog/src/com/humanfactor/emf/bindery/examples/catalog/LibraryCatalog.java#status -->
```java
/** @return how current the library is, for the page to show and for monitoring */
public Page status() {
    EDocumentException problem = replica.getProblem();
    Instant lastCurrent = replica.getLastCurrent();
    Map<String, Object> status = new LinkedHashMap<>();
    status.put("version", replica.getVersion());
    status.put("lastCurrent", lastCurrent == null ? null : lastCurrent.toString());
    status.put("problem", problem == null ? null : problem.getError().getCode());
    status.put("message", problem == null ? null : problem.getMessage());
    return page(status);
}
```

| `getProblem()` | What happened | What to do |
| --- | --- | --- |
| null | The last attempt to reach the server succeeded | Nothing |
| [EDOC-601](../reference/errors.md#edoc-601), [EDOC-603](../reference/errors.md#edoc-603) | The server is away or slow | Wait; the replica tries again |
| [EDOC-501](../reference/errors.md#edoc-501) | The sign-in was refused | Close the replica and open it with the new password |
| [EDOC-502](../reference/errors.md#edoc-502) | The account may no longer read the document | Restore its access, then call `refresh`, or wait |
| [EDOC-101](../reference/errors.md#edoc-101) | The document was deleted. The listener's `deleted` was called | Close the replica |
| [EDOC-201](../reference/errors.md#edoc-201), [EDOC-202](../reference/errors.md#edoc-202), [EDOC-204](../reference/errors.md#edoc-204) | The document has another metamodel version than your application | Update the application, then open a new replica |

`getLastCurrent()` is null after a start from the folder until the server has answered once. In rare cases an update fails halfway and the model can't be loaded again. Then `read` throws `IllegalStateException` until the server is back; the example answers 503.

A replica never upgrades a document (SPI-05). After an operator [upgrades it on the server](../operate/upgrades.md), a running replica keeps showing the old version until your application is updated.

When you update the application, open its replicas while the server is running: a folder saved under the older version isn't used, so the model has to be loaded. On EMFStore, an application with the bundle `org.eclipse.emf.emfstore.migration.cambium` upgrades the folder instead, and can start with it before the server is upgraded. EMFStore 2.13.2 also saves the folder in a new format, so the first start after moving to it needs the server.

## Check before you deploy

- **Memory.** The whole document is loaded, about 350 bytes for each small element, and more for a time while a Vellum replica loads. A replica isn't a way to read a very large model.
- **Vellum version events.** A Vellum server announces commits only when its operator turns that on. Without it, a replica asks every 30 seconds. See [Run a Vellum server](../operate/vellum-server.md).
- **References to other documents.** On EMFStore, a reader sees the other document as it was when the replica loaded; on Vellum, it gets null.

The full rules are in [08-replicas.md](../../../docs/spec/08-replicas.md) and [02-engines.md](../../../docs/spec/02-engines.md), Replicas, and the options in [Options](../reference/options.md).
