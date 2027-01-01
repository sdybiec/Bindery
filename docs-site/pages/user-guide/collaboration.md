# Collaboration

## 6. Work offline with Vellum

Vellum uses a locally saved model and pending operations. The local copy is independent of the connection, so you can save and close a document on a train or at a client site and later reconcile it with the shared project. The key distinction is Save versus Commit.

<figure markdown>
![Unsaved edits flow to the saved local workspace and then to the shared repository. Update returns remote changes for reconciliation with local work.](../assets/user-guide/05_save_update_commit.svg)
<figcaption>Figure 7. In Vellum, Save preserves work locally, Commit publishes it and Update reconciles remote changes.</figcaption>
</figure>

Sync runs Update then Commit. A collaborative workflow is to Save as you work, Update to incorporate others' changes, resolve any conflicts, then Commit. The local copy survives Close and Open. New normally shares and Open checks out when needed; applications can disable those defaults and expose Share or Checkout explicitly. Checkout can replace pending local changes (it asks first, EDOC-103), so confirm only after protecting them.

Commit records a comment with the new version: the one an application passes as `EDocument.OPTION_COMMIT_COMMENT`, or "Committed by Bindery". The desktop Commit and Sync commands ask for one, which you can leave empty.

### Try a disconnected editing session

1. **Open the Vellum copy from [section 5](getting-started.md#5-move-a-document-between-engines).** Open checks out the project if no local copy exists; otherwise it resumes its workspace. The model segment currently equals the project ID.
2. **Stop the Vellum demo server.** Double-click Vellum in Demo Servers. Make a property change and save. Close and reopen the document: the saved change remains pending locally.
3. **Start Vellum again.** Use Update (or Sync) to reconcile changes. Commit uploads pending attachments and operations. The Pending commit overlay clears on success.

### Collaboration timeline

<figure markdown>
![Four-stage swimlane timeline. Desktop edits offline while browser commits version 2; desktop then reconnects, updates and commits version 3, and browser updates.](../assets/user-guide/07_offline_collaboration_timeline.svg)
<figcaption>Figure 8. Two Vellum clients progress from a common baseline through disconnected editing, update, merge and commit.</figcaption>
</figure>

| Edit → Save | Update | Commit |
| --- | --- | --- |
| Persist locally; pending operations | Bring in server versions; merge or resolve | Publish pending changes as a new version |

### Conflict resolution: when two users edit the same element

1. **Get the other version.** Update or Sync may return EDOC-702. A conflicting update leaves the model unchanged and lists the affected elements; the Conflict overlay appears.
2. **Choose Resolve... in the desktop error dialog.** The Resolve Conflicts dialog shows each element, a Keep column, and conflicting features with my value and theirs. Choose Keep Mine, Keep Theirs or the corresponding all-elements action, Keep All Mine or Keep All Theirs.
3. **Choose Resolve and review.** Linked conflicts must take the same choice. An element deleted by another user can only take Theirs in the offline merge. Cancel leaves the conflicts unresolved. Commit the resolved local changes.

### Duplicate keys: when two elements get the same key

Some models don't let two elements of a list share a key, such as two employees with the same name. If your changes bring that about, Commit returns EDOC-708, or Update and Sync return EDOC-702 with the other user's changes already in your model.

1. **Choose Resolve... in the error dialog.** The Duplicate Keys dialog lists each key and shows what its elements differ in.
2. **Choose for each key.** If they are the same thing entered twice, choose Keep Mine or Keep Theirs: the others are deleted with everything in them, and references to them go to the one kept. If each has something worth keeping, choose Combine: theirs takes what only yours has, and yours is deleted. Where they differ, select each feature and choose Take Mine or Take Theirs. If they are different things, choose Keep All where the model allows it, or Cancel and give one of them another key.
3. **Choose Resolve, then Commit.** Undo takes the choice back.

EDOC-703 means the local base is behind the server: Update or Sync first. Save alone does not publish or guarantee an up-to-date copy. An Out of date notification is best effort; no icon is not proof that the server is current.

Vellum keeps every version on its server. For a shared document, `getHistory()` lists the versions up to the local copy's, newest first, with each one's time, user and comment, and opens any of them as a second, read-only document to compare with now (ON-06); it needs the server, and fails with EDOC-601 without it. See [Vellum, History](../guides/vellum.md#history).

More: [Vellum](../guides/vellum.md); [Sharing and conflicts](../guides/sharing-and-conflicts.md); [Run a Vellum server](../operate/vellum-server.md).

## 7. Use CDO and EMFStore

### Online CDO: live repository work

Open a CDO resource in a server transaction. Each open document has its own transaction, and objects load on demand, or all at once for a model with plain EMF classes. Other users' commits reach connected open documents. In the showcase, Save On... to `cdo://localhost:47802/library/classics-cdo` uses the embedded CDO repository (no demo sign-in).

- **Commit / Save:** Both commit to the server. An optimistic conflict (EDOC-701) refuses the commit but keeps changes open; resolve where offered, or refresh and reapply.
- **Rollback:** Discards the entire uncommitted transaction after confirmation. The editor cannot undo it.
- **Locks, queries and history:** Applications can expose explicit element write locks, server-side OCL queries, and audit and branch features where the repository supports them (ON-05, ON-06, ON-10). Locks are not taken automatically; Save, Rollback and Close release them.
- **Lost connection:** The editor tab shows the Disconnected overlay and the status line says so. Loaded objects and existing changes remain in the transaction, and Bindery connects again by itself. Save once it is back, or Save On... to XMI if the model is reachable; a disconnected save to CDO fails (EDOC-602).
- **Crash:** If Eclipse ends without closing the document, opening it again asks whether to restore the unsaved edits or discard them (EDOC-409). Restored edits are still unsaved; review them, then Save. Edits from the last seconds before the crash can be missing.

### Offline CDO: local repository copy

Install the CDO offline fragment and set `CdoDocumentEngine.OPTION_OFFLINE` to `true` when creating or opening. The server must support client-generated IDs (`CLIENT`), auditing and branching. Offline mode uses `MAIN` only and H2 locally; one local copy is shared by documents of a repository. Save is local; Commit and Update act on the saved changes of the repository together. The File menu shows Commit, Update and Sync, as for Vellum, and Rollback; Commit sends changes saved in the local copy too. An offline document's editor tab shows the Pending commit, Out of date and Conflict overlays, as Vellum's does, instead of the lock overlays. Online locks, history, branches, server queries and upgrading are unavailable in this mode.

### EMFStore: compatibility with an existing server

Install the optional EMFStore engine and its dependencies. Configure the server certificate; for a new project in the showcase use `emfstore://localhost:47803/new/classics-es` (`demo` / `demo`). Open uses the server-issued project ID. The project lives in a single local EMFStore workspace, is loaded whole, and follows Save locally / Update / Commit semantics. It polls rather than receiving pushed updates; the default is five minutes.

The EMFStore UI bundle, `com.humanfactor.emf.bindery.engine.emfstore.ui`, defines Checkout and Share commands for the application to place, as the Vellum UI bundle does. Commit, Update and Sync in the File menu and the Bindery toolbar, and the Pending commit, Out of date and Conflict overlays, come with Bindery's UI bundle. No EMFStore engine icon is drawn yet, so EMFStore documents show the Bindery product mark. The bundle is in the p2 repository, not in Bindery's feature; the desktop showcase includes it.

EMFStore documents have version history (ON-06, OFF-05): `getHistory()` lists the versions up to the one the local copy is based on, with their comments, and opens any of them as a read-only document.

Avoid using demonstration credentials or the obsolete shipped EMFStore certificate in production.

More: [CDO](../guides/cdo.md); [EMFStore](../guides/emfstore.md); [Run a CDO server](../operate/cdo-server.md); [Run an EMFStore server](../operate/emfstore-server.md).
