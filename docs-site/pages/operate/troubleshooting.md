# Troubleshoot with error codes

Every persistence failure in Bindery has a stable code, `EDOC-nnn`, from one catalog (SPI-07). The same situation
gets the same code on every engine, so a code tells you what went wrong before you know which engine or server is
involved. This page shows where to find the code and what to check for the codes operators most often see. The
[error reference](../reference/errors.md) lists all of them.

## Where codes appear

**The error dialog.** In the workbench, a failed action shows a dialog titled with the error's name, such as
"Server unreachable", and its message, which names the document by its display name. Ask users for the
**Details**, which list:

- `Document:` the document's full URI, such as `cdo://models.example.com/repo/orders`
- `Code:` the code, such as `EDOC-601`
- `Recovery:` what the user can do next
- the engine's own exception, when there is one, with its stack trace

A Merge needed (EDOC-702) or Commit refused (EDOC-701) dialog for a document with conflicts offers Resolve... in
place of OK, and so does Duplicate key (EDOC-708).

**In code.** Every failure is an `EDocumentException` carrying an `EDocumentDiagnostic`, an EMF `Diagnostic` whose
source is `com.humanfactor.emf.bindery.core` and whose code is the catalog number (601 for EDOC-601). It holds:

| Accessor | What it gives |
| --- | --- |
| `getError()` | The catalog entry, an `EDocumentError`; `getError().getCode()` is `EDOC-601` |
| `getURI()` | The document's full URI, or null if the error concerns no document |
| `getEngineId()` | The engine that reported it: `xmi`, `vellum`, `emfstore` or `cdo` |
| `getException()` | The engine's own exception, the cause |
| `getRecovery()` | The recovery on offer, filled in |
| `getValues()` | The values that filled the message, such as `server` or `seconds` |

**Logs.** Every failure Bindery's UI shows in an error dialog is also written to the Eclipse Error Log, as an error
whose message starts with its code ("EDOC-402 Orders is read-only.") and whose details are the dialog's: the
document's URI, the code, the recovery and the cause. The engines themselves don't log; an application that handles
failures without Bindery's dialogs logs them with `EDocumentDialogs.log`. A few things are only logged:

- An engine that can't be registered, because another already owns its URI scheme, is logged through Java's
  `System.Logger` as "Bindery engine '...' was not registered".
- Cambium logs through the SLF4J API; without an SLF4J provider in the application, its messages are dropped.
- EMFStore's client logs each local copy it upgraded ("Upgraded the local copy ..."), and where it keeps the copy as it
  was.

## Common codes

### Setup: 1xx and 2xx

| Code | Likely cause | Check |
| --- | --- | --- |
| [EDOC-104](../reference/errors.md#edoc-104) No engine for scheme | The engine bundle for the address's scheme isn't installed or didn't resolve | The installation has `com.humanfactor.emf.bindery.engine.<id>` and its dependencies; see [Install](install.md) |
| [EDOC-102](../reference/errors.md#edoc-102) Invalid URI | The address doesn't follow the engine's form, or Save As... named another server | `vellum://<server>/<project>/<project>`, `emfstore://<host>[:port]/<projectId>/<path>`, `cdo://<server>/<repository>/<path>` |
| [EDOC-101](../reference/errors.md#edoc-101) Not found | The document, project or resource doesn't exist, or was renamed | The namespace browser; on EMFStore, the project's global ID |
| [EDOC-108](../reference/errors.md#edoc-108) No local copy | Checking out on Open is off, and this machine has no local copy | The user runs Checkout |
| [EDOC-109](../reference/errors.md#edoc-109) Offline unavailable | The CDO offline fragment isn't installed, the repository isn't set up for offline work, a branch other than `MAIN` was asked for, or the document needs an upgrade | [Run a CDO server](cdo-server.md#repository-settings) |
| [EDOC-111](../reference/errors.md#edoc-111) Not deleted | The server refused to delete the document. On CDO, other documents refer to its elements: the repository has `ensureReferentialIntegrity`, or the reference is two-way | Remove the references from the documents the message names, then delete again |
| [EDOC-112](../reference/errors.md#edoc-112) Open in another window | In the browser, another tab has the EMFStore project's local copy open | Close the project's documents in the other tab, or open the document read-only |
| [EDOC-201](../reference/errors.md#edoc-201) Unknown content type | The document's metamodel isn't installed in the application | The metamodel bundle and its version |
| [EDOC-204](../reference/errors.md#edoc-204) Newer version | Someone saved the document with a newer application | Every user runs the same application version; see [Upgrades](upgrades.md) |
| [EDOC-206](../reference/errors.md#edoc-206) Changes not carried | A Vellum project, or an EMFStore project open in a browser, was upgraded while a user had uncommitted changes that can't move to the new version | The message says why. On Vellum, the user opens the copy read-only and uses Save As... to a new project, or Checkout to discard the changes; see [Upgrades](upgrades.md#vellum). On EMFStore in the browser, Save On... keeps them in a file, and Checkout discards them; see [After a model upgrade](../browser/emfstore.md#after-a-model-upgrade) |

### Access: 5xx

| Code | Likely cause | Check |
| --- | --- | --- |
| [EDOC-501](../reference/errors.md#edoc-501) Sign-in needed | The sign-in was refused three times or cancelled, or the application passed no credential provider | The user's account on the server; that the application passes `OPTION_CREDENTIAL_PROVIDER` |
| [EDOC-502](../reference/errors.md#edoc-502) Access denied | The user has no read or write access to the project or file, or isn't an administrator of a project they want to delete or change access to. "Server administrator" means EMFStore lets only those make the change | Vellum project roles, EMFStore access control, file permissions |
| [EDOC-503](../reference/errors.md#edoc-503) Session expired | The session ended, and the server refused the password the user signed in with, such as after it was changed | Nothing, usually: the next action asks for the password again |
| [EDOC-504](../reference/errors.md#edoc-504) Last administrator | Lowering or removing the role would leave the document without an administrator | Make someone else an administrator first |
| [EDOC-505](../reference/errors.md#edoc-505) Unknown user | EMFStore has no user with that name | Check the spelling, or create the user on the server |
| [EDOC-506](../reference/errors.md#edoc-506) Access not changed | The server didn't make the change, or Vellum's user name has a slash | The message says why |

### Connection: 6xx

| Code | Likely cause | Check |
| --- | --- | --- |
| [EDOC-601](../reference/errors.md#edoc-601) Server unreachable | The server is down, or the host, port or network is wrong | The server runs; the port (Vellum and EMFStore 8080, CDO 2036 by default); firewalls. On EMFStore, also that the client was given the server's certificate: without it, calls to the server fail |
| [EDOC-602](../reference/errors.md#edoc-602) Connection lost | A CDO connection dropped and reconnecting once failed | The CDO server and network. Users' uncommitted changes stay open: they Retry, which commits nothing twice, or Save On... a local file |
| [EDOC-603](../reference/errors.md#edoc-603) Timed out | The server didn't answer in time: 30 seconds for Vellum, 10 minutes for EMFStore | Server load and health |
| [EDOC-604](../reference/errors.md#edoc-604) In maintenance | An operator put the EMFStore server, or a Vellum project, in maintenance. Users can open and update documents, but not commit | End maintenance when the work is done: [EMFStore](emfstore-server.md#maintenance), [Vellum](vellum-server.md) |

On the offline engines (Vellum, EMFStore, CDO offline mode), users can keep working on their local copies while the
server is unreachable, and commit later.

### Saving: 4xx

| Code | Likely cause | Check |
| --- | --- | --- |
| [EDOC-401](../reference/errors.md#edoc-401) Save failed | The detail names the cause. On Vellum, a commit refused as metamodel skew: the application's metamodel isn't the project's | The detail; for skew, [migrate the project](vellum-server.md#migrating-projects-to-a-new-metamodel-version) or align application versions |
| [EDOC-404](../reference/errors.md#edoc-404) Attachment not saved | Content couldn't be uploaded, or is larger than the server accepts | On Vellum, `vellum.blob.dir` and the server's size limit |

### Conflicts and locks: 7xx

| Code | Likely cause | Check |
| --- | --- | --- |
| [EDOC-701](../reference/errors.md#edoc-701) Commit refused | Another CDO user committed a conflicting change first | Nothing on the server: the user resolves or rolls back |
| [EDOC-702](../reference/errors.md#edoc-702) Merge needed | Update found conflicts | Nothing on the server: the user resolves them |
| [EDOC-703](../reference/errors.md#edoc-703) Out of date | The local copy is behind the server | The user runs Update, then Commit |
| [EDOC-704](../reference/errors.md#edoc-704) Locked | Another CDO user holds a lock on an element | Who holds it; locks are released on that user's Commit, Rollback or Close, or when their session ends |
| [EDOC-705](../reference/errors.md#edoc-705) Different history | The local copy's history isn't the server's | The user saves a local file with Save On..., then opens the document from the server again. If a Vellum document doesn't open at all, open it while disconnected from the server to reach its saved changes, then use Checkout once they are safe |
| [EDOC-706](../reference/errors.md#edoc-706) Not shared | The document exists only locally | The user runs Share |
| [EDOC-707](../reference/errors.md#edoc-707) Busy | Another user was syncing the same document the whole time | Usually nothing: the user tries again. If it lasts, a client that holds the project; the server frees it when its lease ends, after 30 seconds |
| [EDOC-708](../reference/errors.md#edoc-708) Duplicate key | A change gives two elements the same key, and the model's key policy doesn't let that through | Nothing on the server: the user changes the key or chooses which to keep |
