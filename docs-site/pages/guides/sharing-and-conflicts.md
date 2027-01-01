# Sharing and conflicts

Vellum, EMFStore and CDO let several users work on the same document (SH-01). The base actions work as on any engine; this page covers what sharing adds: Commit, Update and Sync, element states, conflicts and how to resolve them, the Out of date notice, CDO's locks, and the listeners that tell you about all of it.

## Two models of sharing

| | Vellum, EMFStore, CDO offline mode | CDO online |
| --- | --- | --- |
| Save | Writes the local copy; sends nothing to the server | Commits the transaction (ON-09) |
| Works disconnected | Yes | No |
| Conflicts | Merged after the fact, on Update | Refused at commit ([EDOC-701](../reference/errors.md#edoc-701)) |
| Other users' commits | Shown as Out of date until you Update | Pushed into the open document as they happen (ON-03) |
| Extra actions | Checkout, Share, Commit, Update, Sync (OFF-01) | Commit, Rollback |

CDO's offline mode is turned on per document with `CdoDocumentEngine.OPTION_OFFLINE` set to `true` on New or Open, and needs the bundle `com.humanfactor.emf.bindery.engine.cdo.offline`. See [CDO](cdo.md).

## Commit, Update and Sync

`EDocument.getSynchronization()` returns an `EDocumentSynchronization` with these actions, so your code doesn't name an engine. It is `null` on an engine without a server, such as XMI. Each action takes an options map and a monitor:

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#vellum-commit -->
```java
shared.save(Map.of(), monitor); // keeps the change on this computer; works offline
EDocumentSynchronization synchronization = shared.getSynchronization(); // null on XMI
if (synchronization != null && synchronization.isCommitNeeded()) {
    synchronization.commit(Map.of(EDocument.OPTION_COMMIT_COMMENT, "Rename the library"), monitor);
}
```

| Action | Method | What it does |
| --- | --- | --- |
| Commit | `commit(options, monitor)` | Saves, then sends the pending changes as a new version, with the comment `EDocument.OPTION_COMMIT_COMMENT` gives. A copy behind the server fails with [EDOC-703](../reference/errors.md#edoc-703): Update or Sync first. |
| Update | `update(options, monitor)` | Brings in the server's newer versions. Changes to different elements merge; a conflict leaves the copy untouched and fails with [EDOC-702](../reference/errors.md#edoc-702). |
| Sync | `sync(options, monitor)` | Update, then Commit. Nothing is committed if the Update conflicts. While other users sync or commit first, it waits or tries again, up to `EDocument.OPTION_SYNC_TIMEOUT`, then fails with [EDOC-707](../reference/errors.md#edoc-707) or EDOC-703. |
| Share | `share(options, monitor)` | Publishes a document that exists only locally. `isShared()` says whether it has been. |
| Checkout | `checkout(uri, options, monitor)` on the engine | Copies a document from the server into the local workspace and opens it. A local copy already there is replaced after asking ([EDOC-103](../reference/errors.md#edoc-103)). |

`hasLocalCopy()` says whether the document is a copy on the user's computer, which is false only for an online CDO document, `isCommitNeeded()` whether it has changes the server hasn't received, `getPendingDocuments()` which documents a Commit would send, where a project holds several, `isOutOfDate()` whether the engine knows of newer ones on the server, and `hasConflicts()` whether there are conflicts to resolve; none of them asks the server. Commit, Update and Sync of a document that was never shared fail with [EDOC-706](../reference/errors.md#edoc-706); a server that can't be reached fails them with [EDOC-601](../reference/errors.md#edoc-601), and the local copy is unchanged. On Vellum, a copy opened offline is checked against the server's history before the first Commit, Update or Sync sends anything, and a copy from another history fails with [EDOC-705](../reference/errors.md#edoc-705).

On an online CDO document, Commit is the same as Save, `update` does nothing and `sync` commits, since other users' commits arrive on their own. `rollback()` discards every uncommitted change.

By default Open checks a document out when there is no local copy, and New shares the new document, so most applications need no Checkout or Share commands. To make either step the user's own, set `OPTION_CHECKOUT_ON_OPEN` or `OPTION_SHARE_ON_NEW` to `false` on `VellumDocumentEngine` or `EmfStoreDocumentEngine` (CDO offline mode has `CdoDocumentEngine.OPTION_CHECKOUT_ON_OPEN`). Open of a document with no local copy then fails with [EDOC-108](../reference/errors.md#edoc-108).

### Commands in the Eclipse UI

`com.humanfactor.emf.bindery.ui` adds these commands to the File menu, after Save On..., and to the Bindery toolbar, for every engine with a server:

| Command | ID | Shown while the active editor's document |
| --- | --- | --- |
| Commit | `com.humanfactor.emf.bindery.ui.commit` | Is open, isn't read-only and has an `EDocumentSynchronization` |
| Update | `com.humanfactor.emf.bindery.ui.update` | As Commit, and has a local copy |
| Sync | `com.humanfactor.emf.bindery.ui.sync` | As Commit, and has a local copy |

Commit and Sync first ask for an optional comment when there is something to commit. Left empty, the version gets the engine's own, such as "Committed by Bindery". If the action fails, for example because an Update conflicts, the comment is offered again next time.

Commit does nothing when there is nothing to save or send. An Update or Sync that conflicts shows EDOC-702 with Resolve..., which opens Resolve Conflicts, and a Commit from a copy behind the server shows EDOC-703: run Update or Sync first. While other users are in the way, Sync shows a dialog with Cancel. The editor tab of a document with a local copy shows the Pending commit, Out of date and Conflict overlays.

The engines' own UI bundles add the rest: Checkout and Share for [Vellum](vellum.md#commands-and-overlays) and [EMFStore](emfstore.md#commands-and-overlays), and Rollback for [CDO](cdo.md#commands-and-overlays).

### Document History view (ON-06)

`com.humanfactor.emf.bindery.ui` adds the view Document History (`com.humanfactor.emf.bindery.ui.history`), under Bindery in Window > Show View. It lists the versions of the active editor's document, newest first, on Vellum, EMFStore and CDO, with their time, author and comment.

- **See what changed:** expand a version to list the elements it added or changed, as they are now. Elements deleted since aren't listed. Double-click an element to select it in the editor.
- **Open a version:** double-click it, or choose Open Version. The model as that version left it opens read-only in your editor, beside the document.
- **Keep a version:** in the version's editor, use Save On... or Save As... to store it as a document of its own, such as a file.

Versions other users committed appear once you run Update; the view says when there are some. If the server can't be reached or wants you to sign in, the view says so and offers Try Again or Sign In.

To show the view in your application's perspective, call `layout.addView("com.humanfactor.emf.bindery.ui.history")`. The comments are the ones users give the Commit and Sync commands. A command of your own passes its comment as `EDocument.OPTION_COMMIT_COMMENT` to `commit` or `sync`.

An editor you wrote by hand works with the view if it implements `EDocumentEditor` and is registered for the content type. For an input that has a commit (`EDocumentEditorInput.getCommit()`), it must show `getDocument()` and not open the URI, which names the document as it is now. `EDocumentEditorSupport` does this for you.

## Details and deletion of stored documents (ADM-01, ADM-02)

`EDocumentEngine.getAdministration()` works on documents without opening them. Vellum, EMFStore and CDO have it; XMI returns `null`, because its documents are ordinary files.

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#administration -->
```java
EDocumentEngine engine = EDocumentEngines.getDefault().getEngine(uri);
EDocumentAdministration administration = engine.getAdministration();
if (administration != null) { // null on XMI
    Map<String, Object> options = new HashMap<>(demoSignIn());
    EDocumentDetails details = administration.getDetails(uri, options, monitor);
    options.put(EDocument.OPTION_WARNING_HANDLER, (EDocumentWarningHandler) warning -> {
        // EDOC-110. Ask the user here: without this handler nothing is deleted.
        shown.add(warning.getMessage() + " Last changed by " + details.lastChangedBy());
        return EDocumentWarningHandler.Decision.CONTINUE;
    });
    administration.delete(uri, options, monitor);
}
```

`getDetails` returns when and by whom the document was last changed, and its metamodel. CDO can't say who changed a document last, and EMFStore can't name the metamodel; those values are `null`.

`delete` deletes the document on the server **for everyone, and Bindery can't undo it**:

- It asks the warning handler first ([EDOC-110](../reference/errors.md#edoc-110)). Without a handler, nothing is deleted.
- A document open in the application isn't deleted ([EDOC-105](../reference/errors.md#edoc-105)); close it first.
- On Vellum and EMFStore only an administrator of the project may delete it; on CDO, anyone who may write it. Others get [EDOC-502](../reference/errors.md#edoc-502).
- Your own local copy goes too, unless it has uncommitted changes. Then it stays, and still opens.
- Other users' local copies stay. Their next Commit, Update or Sync fails with [EDOC-101](../reference/errors.md#edoc-101), and Save On... keeps their work elsewhere. An open online CDO document is emptied at once, and its uncommitted changes are lost.
- On CDO, a lock another user holds in the document fails with [EDOC-704](../reference/errors.md#edoc-704), and references from other documents can stop the deletion ([EDOC-111](../reference/errors.md#edoc-111)); the message names those documents.

Both calls need the server, and fail with [EDOC-601](../reference/errors.md#edoc-601) without it.

## Who has access to a stored document (ADM-03)

On Vellum and EMFStore, a document's administrators can see and change its users' roles, with their ordinary sign-in. `hasAccess()` is `false` on CDO, where the three calls below throw `UnsupportedOperationException`.

<!-- source: examples/com.humanfactor.emf.bindery.examples.showcase.tests/src/com/humanfactor/emf/bindery/examples/showcase/tests/GuideTourTest.java#access -->
```java
if (administration != null && administration.hasAccess()) { // Vellum and EMFStore
    administration.grant(uri, "ana", Role.WRITER, options, monitor);
    for (Map.Entry<String, Role> entry : administration.getAccess(uri, options, monitor).entrySet()) {
        shown.add(entry.getKey() + ": " + entry.getValue());
    }
    administration.revoke(uri, "ana", options, monitor);
}
```

| Role | May |
| --- | --- |
| `READER` | Open the document and Update |
| `WRITER` | Also Commit |
| `ADMINISTRATOR` | Also delete the document and change who has access |

- `grant` replaces any role the user had. `revoke` does nothing if the user has none.
- Others get [EDOC-502](../reference/errors.md#edoc-502), also for `getAccess`.
- A document keeps at least one administrator ([EDOC-504](../reference/errors.md#edoc-504)).
- **On EMFStore, only an administrator of the server can lower or remove an administrator,** themselves included. Tell the user before they make someone an administrator, because they can't undo it. The server's settings can also stop project administrators from changing any role.
- **On Vellum, check the spelling.** Vellum accepts names it doesn't know, so a misspelled name gets a role nobody can use. EMFStore refuses them ([EDOC-505](../reference/errors.md#edoc-505)).
- Bindery can't send Vellum a user name with a slash, and refuses it with [EDOC-506](../reference/errors.md#edoc-506).
- `getAccess` lists only roles given to a user directly. On EMFStore, members of a group and the server's administrators can have access too.
- Someone whose role was taken away keeps their local copy, but can't commit or update it.

## Element states (SH-08)

`EDocument.getObjectState(element)` returns an `EDocumentObjectState`, which editors show as element overlays:

| State | Meaning |
| --- | --- |
| `NEW` | Added since the last commit |
| `CHANGED` | Changed since the last commit |
| `CLEAN` | Neither |
| `CONFLICT` | The last Update or Sync left it to resolve |
| `NOT_LOADED` | A proxy the engine hasn't fetched; only on CDO, which loads lazily |

XMI returns `null`, and so may a shared engine for an object outside the document. On Vellum and EMFStore the states come from the operations the server hasn't received, saved or not, so they survive Save, Close and Open and clear on Commit. `CONFLICT` isn't kept with the local copy: after Close and Open, the next Update finds the conflicts again.

## Conflicts (SH-09)

When Update or Sync conflicts (EDOC-702), or a CDO commit is refused (EDOC-701), `EDocument.getConflicts()` returns an `EDocumentConflicts` that lists them. It is `null` on engines that don't share.

```java
EDocumentConflicts conflicts = document.getConflicts();
for (EDocumentConflict conflict : conflicts.getConflicts()) {
    EObject element = conflict.element();
    boolean deletedByThem = conflict.deleted();
    for (EDocumentConflict.FeatureConflict feature : conflict.features()) {
        // feature.feature(), feature.mine(), feature.theirs()
    }
}
conflicts.resolve(Map.of(element, EDocumentConflict.Resolution.KEEP_THEIRS), monitor);
```

- Each `EDocumentConflict` names the element, whether another user deleted it, and each feature both users changed, with my value and theirs. An empty `features()` means both users changed the element in different features.
- `resolve(choices, monitor)` resolves every conflict at once. `KEEP_THEIRS` drops my changes to the element. `KEEP_MINE`, the default for an element `choices` doesn't name, takes theirs and reapplies mine on top, so my value wins where both changed a feature. My changes to elements not in conflict are kept.
- An element another user deleted can only be `KEEP_THEIRS`; choosing `KEEP_MINE` for it throws `IllegalArgumentException`.
- On CDO, an element you moved stays where you moved it, even with `KEEP_THEIRS` for the element it is in now. Only what you created in that element is dropped. Choose `KEEP_THEIRS` for the moved element itself to undo your move, if the other user moved it too.
- `linked()` names elements that are resolved together, because one change of theirs conflicts with my changes to each of them: choosing `KEEP_THEIRS` for one keeps theirs for all. Vellum and EMFStore link elements this way; CDO resolves each element alone, so `linked()` is empty there.
- Resolving empties the command stack and leaves the result uncommitted: commit next. On Vellum and EMFStore it needs the server; if another user committed meanwhile, conflicts with their changes resolve as `KEEP_MINE`.

`hasConflicts()` on `VellumDocument`, `EmfStoreDocument` and `CdoDocument` says whether conflicts are waiting. In an Eclipse application you rarely call `resolve` yourself: `EDocumentDialogs.showError(shell, failure, document)` offers Resolve..., which opens the Resolve Conflicts dialog (`EDocumentConflictDialog`) and lets the user choose Mine or Theirs per element.

### Elements with the same key (SH-10)

Two people can each add an employee named Eve Lee. Neither change is wrong by itself, and Bindery merges both. A *key policy* on the reference says what to do then. `eKeys` gives the keys, and a duplicate is only a warning until the model asks for more:

```xml
<eStructuralFeatures xsi:type="ecore:EReference" name="employees" upperBound="-1"
    eType="#//Employee" containment="true" eKeys="#//Employee/firstName #//Employee/lastName">
  <eAnnotations source="http://humanfactor.com/emf/conflict">
    <details key="key.compare" value="normalized"/>
    <details key="key.onDuplicate" value="conflict"/>
  </eAnnotations>
</eStructuralFeatures>
```

With `conflict`, the user decides each duplicate their changes bring about before they can commit; with `reject`, one of the elements has to get another key. An Update that merges one in fails with [EDOC-702](../reference/errors.md#edoc-702), with the other user's changes already in the document, and a Commit that would send one fails with [EDOC-708](../reference/errors.md#edoc-708):

```java
EDocumentConflicts conflicts = document.getConflicts();
for (EDocumentKeyConflict duplicate : conflicts.getKeyConflicts()) {
    // duplicate.values() is the key, duplicate.mine() and duplicate.theirs() the elements
    conflicts.resolveKeys(Map.of(duplicate, EDocumentKeyConflict.Resolution.KEEP_THEIRS));
}
```

- `KEEP_ALL` keeps every element with the key. `KEEP_MINE` and `KEEP_THEIRS` delete the others, with everything in them, and point references to them at the one kept. Ask the user: equal keys don't prove that two elements are the same thing.
- `COMBINE` makes one of them. Theirs takes what only mine has: values it lacks, list elements, and the objects mine contains. Mine is then deleted. Where both have a value and they differ, the user has to say whose to take ([every rule](../../../docs/spec/06-keys.md#combining)):

    ```java
    Map<EDocumentKeyConflict.Difference, EObject> values = new HashMap<>();
    for (EDocumentKeyConflict.Difference difference : conflicts.getKeyDifferences(duplicate)) {
        if (!difference.readOnly()) {
            values.put(difference, chosen(difference)); // one of difference.elements(): ask the user
        }
    }
    conflicts.resolveKeys(Map.of(duplicate, EDocumentKeyConflict.Resolution.COMBINE), Map.of(duplicate, values));
    ```

- Deciding is a command, so Undo takes it back, and the result stays uncommitted.
- `theirs()` is empty when all the elements are mine. Then `KEEP_ALL`, `COMBINE`, which keeps the first, or another key settles it.
- Vellum, EMFStore and CDO check keys, and so does [Vellum in the browser](../browser/vellum.md#elements-with-the-same-key). On CDO, a [check in the server](../operate/cdo-server.md#business-keys) also refuses duplicates under `reject` when two users commit at the same moment.
- Duplicates that were committed already never stop a Commit, so adding a policy locks nobody out.
- To make a policy stricter for one application, give New and Open `EDocumentKeyPolicies.OPTION_KEY_SETTINGS`.

In an Eclipse application you rarely call `resolveKeys` yourself: `EDocumentDialogs.showError(shell, failure, document)` offers Resolve..., which opens Duplicate Keys. It shows what the elements differ in, and lets the user keep all of them, mine or theirs, or combine them. [06-keys.md](../../../docs/spec/06-keys.md) has every setting.

## Out of date

An offline document doesn't change when another user commits. Instead it is marked Out of date until Update or Sync brings the new version in; its own Commit doesn't set it. `isOutOfDate()` on `VellumDocument`, `EmfStoreDocument` and `CdoDocument` returns the flag, editors show the Out of date overlay, and listeners hear `serverChanged`.

| Engine | How the document learns of new versions |
| --- | --- |
| Vellum | Watches the server's version-event stream while connected, and asks for the project's head once when the stream connects |
| EMFStore | The server announces new versions. While it can't, the engine polls every five minutes by default; `EmfStoreDocumentEngine.setPollInterval` changes that, and `Duration.ZERO` turns notification off. A Commit refused with EDOC-703 also sets it. |
| CDO offline | A second session receives other users' commits on `MAIN` while the server can be reached |

Watching is best effort: an unreachable server, or a sign-in not yet given, just means no notice.

## Locks on CDO (ON-10)

Online CDO documents use optimistic control: Bindery takes no locks on its own. Your application can let the user lock elements through `EDocument.getLocks()`, which returns an `EDocumentLocks`, or `null` on engines without locks and on offline CDO documents.

- `getLockState(element)` is `NONE`, `YOURS` or `OTHERS`, from the notifications the view receives, without asking the server. `getLockHolder(element)` names the user who holds another user's lock.
- `lock(elements, monitor)` takes a write lock on each element, not its contents. It waits up to five seconds for a lock another user holds, then fails with [EDOC-704](../reference/errors.md#edoc-704) and takes none.
- `unlock(elements)` releases your locks. Commit, Rollback and Close release every lock the document holds.
- A lost connection releases them too. Once it is back, the engine takes them again, except on elements another user changed, deleted or locked meanwhile: listeners hear `locksLost` for those.

A commit that changes an element another user has locked fails at once with EDOC-704, and the transaction keeps its changes.

## Listening for changes (SPI-11)

`EDocumentListener`'s methods all do nothing by default; override the ones you need:

```java
document.addListener(new EDocumentListener() {
    @Override
    public void updated(EDocument updated) {
        // other users' changes are in the model; refresh once
    }

    @Override
    public void serverChanged(EDocument changed) {
        // the server holds versions the document hasn't brought in: offer Update
    }
});
```

| Method | When |
| --- | --- |
| `updating` / `updated` | Before and after a shared engine brings other users' changes into the open document. Treat the notifications in between as one incoming change. |
| `committed` | After a shared engine committed the document |
| `locksChanged` | After a lock on one of the document's elements was taken or released, by anyone (CDO) |
| `serverChanged` | When the document becomes, or stops being, Out of date |
| `connectionChanged` | After the connection to the server was lost, or is back and the document has caught up (CDO) |
| `locksLost` | After the connection is back, for your locks on elements that another user changed, deleted or locked meanwhile (CDO) |
| `deleted` | After another user deleted the document and that emptied it (CDO) |

Listeners run on the thread that did the work, which for `updating`, `updated`, `locksChanged`, `serverChanged`, `deleted`, `connectionChanged` and `locksLost` may not be the UI thread. A listener that throws is logged, and the others are still called.

The rules for each engine are in [02-engines.md](../../../docs/spec/02-engines.md): Shared engine features, and each engine's Conflict resolution and Change notification sections. The browser's Vellum engine is covered in [Vellum in the browser](../browser/vellum.md).
