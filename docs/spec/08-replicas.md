# Replicas

**Status: built for Vellum and EMFStore.** [02-engines.md](02-engines.md), Replicas, has the requirements, REP-01 to REP-05, and what each engine does. This page has the rules for every engine and the reasons behind them. "Decisions", at the end, records what was decided.

Some applications only read a shared model, and read it often: a web site that shows a catalog, a search indexer, a report. A document (`EDocument`) serves them badly. It is made for one user who edits, it isn't safe to read from many threads, and it waits for someone to run Update.

A **replica** is a read-only copy of a stored document, held in the application's memory, that follows the newest version on the server by itself. EMFStore and Vellum each have one. This page describes a single API for both, which CDO can join later.

**In short:**

- The engine and its storage technology do the replicating. Bindery offers one way to open, read and follow the result.
- A replica is not an `EDocument`. It has no Save, undo, conflicts or editing domain.
- Many threads can read at once, and each read sees one whole version.
- When the server can't be reached, reading goes on with the last version, and the replica says how old it is.
- An engine without replicas returns null, as with administration (ADM-01) and version history (ON-06).

In this page a replica is always this copy in memory. It is not a second server or a copied database.

## What stays outside

| Topic | Why it isn't here |
| --- | --- |
| Running read-only servers | An operator can put Vellum servers over copies of its database. That is part of running Vellum. A replica could open from such a server through its address, but would hear of new versions late, because Vellum's servers don't pass version events to each other. |
| Caching query results | What to cache depends on the application. A replica reports what changed, so a cache knows what to drop. |
| Serving the model over HTTP | That is the application's own interface. |
| Replication for an engine that has none | Copying a model correctly takes the engine's own list of changes. Bindery doesn't imitate it by opening the document again and again. |
| Past versions and branches | A replica follows one line of versions. `EDocumentHistory` (ON-06) opens past ones. |

## What the engines offer

Checked against EMFStore 2.7.0 and Vellum 1.8.0, whose follower was written for this. Bindery uses EMFStore 2.16.2; its replicas need 2.10.0 or later. Since 2.8.0 its replicas can also keep a second copy of the model, so that readers and updates don't wait for each other, and since 2.9.0 an application can say which metamodel versions they accept.

| | EMFStore | Vellum |
| --- | --- | --- |
| What there is | `ESServer.openReplica`, a public API | `EmfFollower` in the EMF client kit, a public API since 1.8.0 |
| Many readers, one version each | Yes | Yes |
| The model as EMF objects | Yes | Yes |
| Learns of a commit | At once, and asks now and then as well | At once if the server sends version events, and asks every 30 seconds as well |
| Report of changes | IDs and classes of the changed elements, or that everything was reloaded | The same |
| Finds and repairs a copy that went wrong | Compares checksums, and loads the model again | Compares digests where the server has stored one, and loads the model again |
| Server restored to an older version | Loads the model again | Loads the model again |
| Project upgraded to another metamodel version | Keeps the last version and says why, if told which versions the application accepts (since 2.9.0). Otherwise takes the upgraded model by itself | Keeps the last version and says why |
| Project deleted | Tells the listener, and keeps the last model | Tells the listener, and keeps the last model |
| Starts from a folder | Yes | Yes |
| Signs in again | Yes, with a password it keeps in memory | Yes, with a password it keeps in memory |

XMI has no server to follow, so its engine returns null. So does the CDO engine, online and offline, until CDO has a replica (CDO, below).

## The API

The types are in `com.humanfactor.emf.bindery.core`; their Javadoc says more than this outline. `EDocumentEngine` has one method for them, with a default that returns null, so existing engines still compile:

```java
/** @return the replicas of documents this engine stores, or null if it offers none */
default EDocumentReplicas getReplicas() { return null; }
```

```java
/** Opens read-only copies of stored documents that follow the server (REP-01). */
public interface EDocumentReplicas {

    /** Option: a java.io.File, the folder this replica alone keeps its model in (REP-05). */
    String OPTION_FOLDER = "com.humanfactor.emf.bindery.core.replicaFolder";

    /** Option: a java.time.Duration, how long to wait for more commits after hearing of one. 1 second by default. */
    String OPTION_UPDATE_DELAY = "com.humanfactor.emf.bindery.core.replicaUpdateDelay";

    /**
     * Opens a replica. Without a saved model, this loads the whole document from the server first.
     *
     * @param listener hears of every update from the first on, or null
     */
    EDocumentReplica open(URI uri, Map<String, ?> options, EDocumentReplicaListener listener, Monitor monitor)
            throws EDocumentException;
}

/** A read-only copy of a stored document that follows the newest version (REP-02 to REP-04). */
public interface EDocumentReplica extends AutoCloseable {

    URI getURI();

    /** Reads the model, which doesn't change until {@code reader} returns. */
    <T, E extends Exception> T read(Reader<T, E> reader) throws E;

    /** @return the version this replica has now */
    String getVersion();

    /** @return when this was last known to be the newest version, or null if that isn't known since it opened */
    Instant getLastCurrent();

    /** @return why the replica may be out of date, or null if its last attempt to reach the server succeeded */
    EDocumentException getProblem();

    /** Brings the replica up to date now. Not needed normally. */
    void refresh(Monitor monitor) throws EDocumentException;

    /** Stops following the server. The model can still be read. */
    @Override
    void close();

    @FunctionalInterface
    interface Reader<T, E extends Exception> {
        T read(EDocumentReplicaModel model) throws E;
    }
}

/** What one read sees. */
public interface EDocumentReplicaModel {

    EObject getRoot();

    /** @return the version this read sees */
    String getVersion();

    /** @return the element's ID, the same in every version and every replica of the document */
    String getID(EObject element);

    /** @return the element with this ID, or null */
    EObject getElement(String id);
}

/** What an update changed. {@code elements} and {@code types} are empty if everything was reloaded. */
public record EDocumentReplicaChange(String previousVersion, String version, boolean reloaded, Set<String> elements,
        Set<EClass> types) {}

public interface EDocumentReplicaListener {

    /** The replica has another version. */
    default void changed(EDocumentReplica replica, EDocumentReplicaChange change) {}

    /** The document was deleted on the server. The replica keeps its last model, and stops following. */
    default void deleted(EDocumentReplica replica) {}
}
```

- **The listener is an argument of `open`,** so that no update falls between opening the replica and starting to listen.
- **Versions** are text to compare for equality and to show. They have no order that an application may rely on: a restored server can take a replica back to an older version. The same version can also have other content after a reload, because upgrading an EMFStore project keeps its version numbers. So a cache drops everything when `reloaded` is true, and a key that outlives the replica, such as an HTTP `ETag`, needs the metamodel's version in it too.
- **Several replicas** of one document can be open, and an `EDocument` of it too. They know nothing of each other, so EDOC-105 doesn't apply.
- **`open` with the address of a folder or server** fails with EDOC-102, and with that of a document the server doesn't have with EDOC-101.

## Reading (REP-02)

The rules for a reader are the same on every engine:

- **Return values or copies, never elements.** An element taken out of the read can change, or be deleted, while another thread uses it.
- **Be quick, and don't wait for the network.** An update waits for running readers, and later readers can wait for the update.
- **Never change the model.** An engine that notices a change logs it and loads the model again. Not every engine will notice.
- **Don't call `refresh` or `close` from a reader.** Both throw an `IllegalStateException` instead of blocking forever.

If an update fails halfway, the engine loads the model again, from its folder or the server. If neither works, there is no usable model, and `read` throws an `IllegalStateException` whose cause is `getProblem()`, until the server can be reached. A replica never shows a model with half an update in it.

**References to other documents.** A replica holds one document, and reading never loads another one, so it never changes the model. What a reader gets for such a reference differs:

- **EMFStore** resolves it while it loads the model, if the other document can be loaded then. The reader sees the element as it was at that moment, not as it is now. Otherwise the reader gets a proxy.
- **Vellum** gives null, because the client kit's mapping doesn't keep references that leave the project ([open-questions.md](open-questions.md)).

An application that needs the other document opens it itself.

**Attachments.** An attachment's attribute can be read: its name, type and digest. Its content can't, in the first version. EMFStore's replica doesn't carry files, and an application can read content through a document.

## Following (REP-03, REP-04)

- **An update** starts `OPTION_UPDATE_DELAY` after the replica hears of a commit, so several commits in quick succession cause one update. The replica also asks the server now and then, so a lost announcement only delays an update.
- **Listeners** are called one at a time, normally on the engine's own thread, after readers can see the new version. They may read the replica. A listener that throws is logged, and hears the next change.
- **What changed** covers elements created, changed, moved or deleted, and everything inside those created or deleted. `types` holds their classes, without supertypes. If `reloaded` is true, anything may have changed.
- **Failures** don't close a replica. It tries again by itself, less and less often. After a refused password it waits much longer, so that the account isn't locked.

`getProblem()` uses the codes the same failure has elsewhere:

| Situation | Code | The replica |
| --- | --- | --- |
| Server can't be reached, or doesn't answer in time | EDOC-601, EDOC-603 | Tries again |
| Sign-in refused, or no longer possible | EDOC-501 | Tries again after a long wait, or at `refresh` |
| No longer allowed to read the document | EDOC-502 | Tries again after a long wait, or at `refresh` |
| Document deleted | EDOC-101 | Tells the listener, and stops following |
| Metamodel changed on the server | EDOC-201, EDOC-202 or EDOC-204 | Keeps the last version; see Metamodel versions |

## Signing in

`open` asks the credential provider (SH-07), as Open does. The difference comes later: a replica runs for weeks, and nobody may be there to answer when the session ends. So the engine keeps the credentials in memory, and signs in again with them.

- **Use an account of its own that can only read the document.** Reader access is enough (ADM-03). On EMFStore this matters: the server gives all clients of one user the same session, and closing a replica ends it for all of them.
- **`open` always asks,** even if the engine is signed in on that server, because it needs the password itself. It asks up to three times, and without a provider fails with EDOC-501.
- **Changed passwords.** A replica doesn't ask the provider again. The application closes it and opens it again, from the same folder.
- **Nothing secret is written to the folder.** The model is, unencrypted, so the folder needs the same protection as the data.

`EDocumentCredentialProvider` says the engine clears a secret once it is done with it. The engine clears the provider's own characters when `open` returns. The copy the replica signs in with stays in memory until the replica closes.

## Metamodel versions (SPI-05)

A replica takes a document only at the metamodel version the application has. Upgrading in memory, as read-only documents do, would mean upgrading every change as well, which none of the engines does.

- **At `open`:** if the model comes from the server, an older document fails with EDOC-202, a newer one with EDOC-204, and an unknown metamodel with EDOC-201. No warning handler is asked, because no answer would help. The operator upgrades the project on the server, or the application is updated.
- **While running:** when an operator upgrades the project, the replica keeps the last version it understood and reports the problem. Readers never see elements of another metamodel version, even if the application has it installed. The updated application then opens a new replica. On Vellum, a folder saved under the older version isn't used; the model is loaded from the server. On EMFStore it is upgraded, if the application has the fork's migrator (`org.eclipse.emf.emfstore.migration.cambium`), since 2.13.2. The replica then opens with it even before the server is upgraded, and has EDOC-202 as its problem from when it asks the server until the server is upgraded. Without the migrator it is as on Vellum.
- **What the engine can compare** is what the application's upgraders know (SPI-05). An application without upgraders has nothing to compare with: any metamodel version it has installed is accepted, and one it doesn't have is EDOC-201.

## Cost

- **The whole document is in memory,** once for each replica. For 100,000 small elements, the EMF model took about 350 bytes each. While a Vellum replica loads the model, it needs more for a time, because the project arrives in Vellum's own form, about 250 bytes for each element, before it becomes the EMF model. Documents opened through Tessera partitions or CDO's on-demand loading have no such limit, so a replica isn't a way to reach a very large model.
- **Each replica** uses a few threads and one connection. EMFStore's and Vellum's use two threads each, not counting Vellum's HTTP client. Vellum limits the event streams one server accepts, 256 by default. One replica for each document and process is meant, not one for each user.
- **Updates** cost about as much as the changes, not as much as the model, unless the model is loaded again.

## Errors

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-308 | Folder not usable | Error | Vellum, EMFStore | The copy of {uri} can't be kept in {folder}: {detail}. | Choose another folder |

It is raised by `open` when the folder can't be written, or another replica uses it. A damaged file in the folder is no error: the replica loads the model from the server.

## CDO

For the CDO engine to return replicas, CDO's own would have to provide:

1. a read-only copy in the application's process that follows one branch
2. reads by many threads, each seeing one commit
3. for each update, the IDs and classes of the changed elements, or that everything was reloaded
4. the time it was last known to be current, and its last failure
5. going on after the server was away or restarted, with the last commit it had
6. an announcement when the resource is deleted

A folder is welcome, but not needed: `open` without one works on every engine, and an engine that can't use a folder must refuse the option with EDOC-308, not ignore it.

A CDO session already receives other users' commits, and could serve small applications today through an online document. This page doesn't include wrapping that as a replica, because an online document can't be read once its connection is gone for good (REP-04).

## Contract tests

One abstract test class holds the rules, as for Sync (OFF-01), and each engine adds a small subclass.

| Test | What must hold |
| --- | --- |
| Follows commits | After another user's commit, the replica has the same content and list order as a new copy |
| Whole versions | While commits arrive, no reader of many ever sees parts of two versions |
| Reports changes | Every created, changed, moved and deleted element is in the report, or `reloaded` is true |
| No missed update | A commit made while `open` runs is in the model or reaches the listener |
| Server away | Reads go on, `getProblem()` is EDOC-601, and the replica catches up when the server returns |
| Starts without the server | With a folder, `open` succeeds and `getLastCurrent()` is null |
| Folder in use, or damaged | EDOC-308 for the first; the model is loaded again for the second |
| Session ended | The replica signs in again and goes on |
| Password refused later | EDOC-501, without trying it over and over |
| Document deleted | The listener hears it, and the last model can still be read |
| Server restored | The replica takes the older state, with `reloaded` true |
| Metamodel upgraded | The last version can still be read, and the problem says why it isn't newer |
| Calls from a reader | `refresh` and `close` throw, and nothing blocks |
| Reader access is enough | An account that can only read can open and follow |
| Application enum types | Read as the application's own type |

## What the prototypes found

`EmfStoreReplicaPrototypeTest` (in the EMFStore engine's tests and in its migration tests) holds the EMFStore findings. The Vellum ones are from before its client kit had a follower; `VellumReplicaTest` and `VellumUpgradingTest` cover what still applies.

1. **Metamodels, EMFStore.** `openReplica` doesn't compare versions: it opens an older project as it is. When the server upgrades a project that a replica follows, the replica loads the upgraded model by itself if it can, and readers see the new classes from then on. If the application doesn't have the new version, loading fails, after EMF has tried to fetch the metamodel from its namespace address. Since 2.9.0 that is an `ESException`, and `getProblem()` has it for a running replica. With `ESReplicaOptions.setAcceptedPackages`, also new in 2.9.0, a running replica keeps its last version and `openReplica` refuses the project, as this page wants.
2. **Metamodels, Vellum.** The server refuses the update with `ModelUpgradedException`. The replica stays at its last version, as this page wants.
3. **References to other documents.** Reading loads nothing on either engine (Reading, above).
4. **Vellum's memory.** The parts the client kit had held each model twice. The follower holds it once (Cost).
5. **IDs.** Elements keep their IDs through an upgrade on the server, on both engines. A restore wasn't tried.

**What EMFStore needed.** Bindery couldn't keep a replica on its last version from outside, because EMFStore had replaced the model by the time anyone was told. So the fork's replica got two changes in 2.9.0:

- an option that says which metamodel versions the application accepts, checked before a loaded model replaces the one readers use, both in `openReplica` and while running
- every failed load or update in `getProblem()`, unchecked exceptions too

**What building it on EMFStore found:**

- EMFStore 2.9.0 had one exception for a refused password and for a document the user may not read, and none of its own for a folder that can't be used. Since 2.10.0, `ESLoginFailedException` (EDOC-501) and `ESReplicaFolderException` (EDOC-308) tell them from missing access (EDOC-502).
- To a user who isn't a server administrator, the server refuses a deleted project as if access were missing. `open` therefore asks which projects the user can see, and reports EDOC-101 if this one isn't among them. A running replica that was cut off while its document was deleted reports EDOC-502 instead, and its listener isn't told.
- A replica connects again within seconds of a server's restart. In EMFStore 2.9.0, one that tried while the old server was still stopping waited 5 minutes (`emfstore.watch.pollInterval`) first. Fixed in 2.10.0.
- If the first bytes of a replica's saved file are damaged, EMFStore 2.9.0 loaded the model from the server as it should, but left the file open for a while, and Windows can't replace an open file. Fixed in 2.10.0.
- A replica that connected just when the server stopped could wait a minute for an answer that never came, in EMFStore 2.10.0. Since 2.11.0 the server closes such a connection, and the replica gives up after ten seconds.
- If a document was deleted just while a replica connected, EMFStore 2.10.0 could lose the news of the deletion, and the replica then only heard that access was denied. Fixed in 2.11.0.
- For a metamodel the application doesn't have, EMF looks at the metamodel's namespace address on the network before it gives up, and does so again at every attempt.

**What building it on Vellum found:**

- The follower needs the metamodel's package before it can read its folder, and only the server knew which. So Bindery keeps the namespace URI in a file of its own beside the follower's.
- `ModelUpgradedException` named the project's new metamodel only in its message, and `getProblem()` must not wait for the server to ask. Since Vellum 1.9.0 it has `metamodelId()`. A server older than that doesn't send the ID, so for those Bindery still reads it from the message. The reason for maintenance (EDOC-604) has been a field since Vellum 1.10.0, and Bindery treats it the same way.
- Vellum tells everyone who could read a project that it was deleted, until another one gets its ID. From then on, a replica of the old one reports EDOC-502 if its account may not read the new one.

## Order of work

1. Add the two changes to EMFStore's replica in the fork, and release it. Done in 2.9.0.
2. Build the API, the contract tests and the EMFStore engine's replicas. Move the requirements into 02-engines.md with a capability matrix row, and EDOC-308 into 03-errors.md, in the same pull request. Done.
3. Add a supported follower to Vellum's EMF client kit, with what the sample lacks: starting from a folder, loading the model again when it went wrong or the server was restored, telling a deleted project from an unreachable server, and signing in again. Release it. Done in 1.8.0.
4. Build the Vellum engine's replicas on it. Done.
5. Add a doc site guide, with a small web application in `examples/` that reads the Library model. Done: `docs-site/pages/guides/replicas.md` and `com.humanfactor.emf.bindery.examples.catalog`.
6. Give the CDO section above to CDO's replica when that work starts.

## Decisions

1. **Bindery offers replicas,** through one API for every engine, so that an application doesn't depend on one.
2. **A replica refuses any metamodel version but the application's own,** and a running one keeps its last version. A web site therefore shows old data from the server's upgrade until its own. Upgrading the whole model again at every update was the alternative.
3. **Attachment content isn't in the first version.** A web site that shows pictures needs a document open beside its replica, or its own copy of the files.
4. **Every engine's replica can start from a folder,** so the Vellum follower got this before Bindery used it.
5. **Browser applications don't get replicas.** A server-side replica behind the application's own HTTP interface serves many users with one copy.
