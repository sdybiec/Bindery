# Administration

**Status: built.** ADM-01 to ADM-04 and their error codes are in [02-engines.md](02-engines.md) (Administering stored documents) and [03-errors.md](03-errors.md), which say what Bindery does. This page keeps the reasons.

People who look after shared documents need to delete the ones nobody uses, see who changed a document last, and decide who may read and change it. `EDocumentNamespace` (SPI-01) only lists documents and says whether one exists, so a small, optional SPI covers the rest.

**In short:**

- It covers documents and who may use them, and nothing about running a server.
- It has two steps: details and deletion on Vellum, EMFStore and CDO, then access on Vellum and EMFStore.
- An engine that can't administer documents returns null, as with version history (ON-06).
- The server decides who may do what. Bindery adds no permissions of its own.
- Nothing is deleted without an explicit answer.

## Requirements

| ID | Requirement |
| --- | --- |
| ADM-01 | Reports a stored document's details, such as when and by whom it was last changed, without opening it. |
| ADM-02 | Deletes a stored document for everyone, only after the caller confirms. |
| ADM-03 | Lists who may read, change or administer a document, and grants, changes and revokes that access. |
| ADM-04 | Relies on the server's own permissions, and reports a refusal as EDOC-502. |

## What stays with the server

| Task | Why it isn't here |
| --- | --- |
| Backup and restore | They cover a whole server and belong where its data is. Restoring an older state can also leave users' local copies with a different history (EDOC-705). |
| Upgrading stored projects | Vellum and EMFStore projects are upgraded on the server (SPI-05). |
| User accounts, passwords and groups | Accounts belong to a server, not to a document. Organizations often keep them in a directory. |
| Quotas, audit, health and settings | Vellum has its own tools for these. The EMFStore fork has them since 2.1.0: an administration interface on a port of its own, with a command line. No equivalent was found in CDO's console commands. |
| Releasing another user's CDO lock | Found only on CDO's server console. Vellum and EMFStore documents have no element locks (ON-10). |
| Unused CDO attachment content | Finding it means reading every document in the repository ([02-engines.md](02-engines.md), Attachments). |

The operator pages of the doc site should say how to do each of these with the server's own tools. That work doesn't depend on this page.

## What the servers offer

Checked against Vellum 1.3.1, the EMFStore fork's 2.0.0 bundles, and CDO's bundles in the target platform.

| | Vellum | EMFStore | CDO, online |
| --- | --- | --- | --- |
| Who may delete | The project's administrators | The project's or the server's administrators | Anyone who may write the resource |
| Deleting | Public client call, which must repeat the project's name | Public client call (`ESRemoteProject.delete`) | Deleting the resource in a transaction and committing |
| What goes | Every version, every branch and the grants | The project and its versions; the server keeps it in its trash for 30 days, and its attachments until they are removed by hand unless a server administrator deletes it | The resource; a repository with audits keeps its past states |
| Roles on a document | Reader, writer, administrator | Reader, writer, project administrator | None without CDO's security bundles, which Bindery doesn't use |
| Changing roles | Public client calls, for the project's administrators | Public client calls since 2.1.0 (`AdminBroker`, an internal class, before), for the project's administrators, unless the server's settings forbid it (`emfstore.accesscontrol.projectadmin`) | None |
| Demoting or removing an administrator | The project's administrators, themselves included | Server administrators only | Not applicable |
| Last administrator | Can't be removed or demoted | No such rule was found | Not applicable |

A project's own administrators can do nearly all of this with their ordinary sign-in; on EMFStore, demoting or removing an administrator takes a server administrator, also with an ordinary sign-in. So the SPI needs no separate operator account, and never asks for one.

XMI is left out (decision 3): its documents are files, and the operating system already deletes them and controls access. The CDO engine's offline mode is left out too, because administration needs the server.

## The API

`EDocumentEngine` has one method for it, with a default that returns null, so existing engines still compile:

```java
/** @return administration of the documents this engine stores, or null if it offers none */
default EDocumentAdministration getAdministration() { return null; }
```

```java
/** Looks after stored documents without opening them (ADM-01 to ADM-04). */
public interface EDocumentAdministration {

    /** Reads a document's details from the server (ADM-01). */
    EDocumentDetails getDetails(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** Deletes a document for everyone, after asking the warning handler (ADM-02). */
    void delete(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** @return whether this engine's documents have access to administer (ADM-03) */
    boolean hasAccess();

    /** @return each user's role on the document, by user name (ADM-03) */
    Map<String, Role> getAccess(URI uri, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** Gives {@code user} the role, in place of any they had (ADM-03). */
    void grant(URI uri, String user, Role role, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** Takes away the user's role on the document (ADM-03). */
    void revoke(URI uri, String user, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    enum Role { READER, WRITER, ADMINISTRATOR }
}

/** What the server knows of a document. Any value but the URI may be null. */
public record EDocumentDetails(URI uri, Instant lastChanged, String lastChangedBy, String metamodel) {}
```

- **URIs.** Each call takes the URI of a document, not of a folder or server. Another address of the engine's fails with EDOC-102, and a document the server doesn't have with EDOC-101.
- **Listing** stays with `EDocumentNamespace`. An application reads details for the documents it shows, one call each, because no server gives ordinary users the details of many documents at once.
- **Sign-in** works as for Open (SH-07): `OPTION_CREDENTIAL_PROVIDER` in the options, and the engine's session for that server and user.
- **Offline.** Every call needs the server. Without it, a call fails with EDOC-601 and nothing is queued for later.
- **`hasAccess()`** is false on CDO, and its three access methods then throw `UnsupportedOperationException`.

## Details (ADM-01)

| Value | Vellum | EMFStore | CDO |
| --- | --- | --- | --- |
| Last changed, and by whom | The newest version on `main`, and the user the server signed in for it, or the author it names if none was recorded | The newest version and its author | Null at first: finding the last commit that touched a document may mean searching the repository's commits |
| Metamodel | The one recorded with the newest version, or null for older versions without a record | Null, unless the prototype finds it without fetching the project | The root's package, if reading it doesn't load the document |

There is no size: neither Vellum nor CDO keeps one, and measuring means reading everything.

## Deleting (ADM-02)

1. If the document is open in this `EDocumentEngines`, the call fails with EDOC-105. The application closes it first.
2. The engine checks that the document exists and signs in if needed.
3. It asks the warning handler with **EDOC-110**. Without a handler, the call is cancelled, as with every warning, so a script can't delete by accident.
4. It deletes the document on the server. Vellum's own confirmation, the project's name, is filled in by the engine.
5. It removes this user's local copy, unless the copy has uncommitted changes (decisions 1 and 2). Such a copy is kept, and the user can open it and save it elsewhere with Save On....

**It can't be undone** from Bindery on any engine. Only a server backup brings a document back. The first version doesn't offer to export the history before deleting (decision 5).

**Other users** aren't asked, because no server says who has a local copy.

- **A document in an EMFStore project's folders.** Deleting it is a commit, so it reaches another user with their next Update or Sync. Their open document is then empty, listeners hear `deleted` as on CDO, and Save fails with EDOC-101. If they changed the document, the deletion is a conflict (SH-09) and their copy stays as it was. It fails with EDOC-111 while other documents link to it ([09-model-folders.md](09-model-folders.md)). The rest of this list is about whole projects.
- **Vellum and EMFStore.** Their copies stay on their machines, and an open document stays open with its changes. Their next Update or Sync, or a Commit with changes, fails with EDOC-101 and sends nothing. The model is still whole, so Save On... to another address keeps their work.
- **CDO.** The deletion reaches an open document at once and empties it, so the user can't reach unsaved changes to it any more. EDOC-110 can't say whether anyone has it open. An application should warn that others may.
- **A new document at the same address.** An EMFStore address names a project's own ID, so it is never reused. A Vellum address can be. An old Vellum copy must then be refused with EDOC-705, never merged into the new document or replaced by it.

**EMFStore's files.** When a project administrator who isn't a server administrator deletes a project, EMFStore's client asks the server to keep the project's files. The document is gone for users, but its content stays on the server's disk. Since 2.2.0 every deleted project goes to the server's trash, where an administrator can restore it for 30 days or purge it; attachments of a project deleted this way stay until an operator removes them. The operator page should say so, because someone who deletes a document for privacy would expect otherwise.

**CDO.**

- Attachment content stays in the repository's `.bindery` folder, because other documents may use it.
- A repository can be set up to refuse deleting something that others still refer to (`ensureReferentialIntegrity`). That refusal is EDOC-111. CDO also refuses, in any repository, if the reference is two-way. The detail names the documents that hold the references. In other repositories, one-way references from other documents break. CDO shows each as a stale reference when it is followed, and opening the document reports nothing.

## Access (ADM-03)

| Role | Vellum | EMFStore | May |
| --- | --- | --- | --- |
| Reader | `READER` | `ReaderRole` | Open the document and Update |
| Writer | `WRITER` | `WriterRole` | Also Commit |
| Administrator | `ADMIN` | `ProjectAdminRole` | Also delete the document and change access |

- **The last administrator** can't be revoked or given a lower role: EDOC-504. Vellum enforces this. On EMFStore the engine checks before it sends the change, so two server administrators who each remove a different project administrator at the same moment could still leave none.
- **Unknown users.** EMFStore only grants to users it has, and an unknown name is EDOC-505. Vellum's server doesn't check the name in the code read, so a misspelled name gets a grant nobody can use. Ordinary users can't list Vellum's accounts, so the engine can't check either. A name with a slash is refused with EDOC-506, because Vellum's client can't send it.
- **EMFStore groups and server administrators** can also have access. `getAccess` reports only roles given directly to a user, so the UI says that others may have access too.
- **Administrators, yourself included.** On Vellum, a document's administrators may lower or revoke each other's role and their own, while another administrator remains. On EMFStore only a server administrator may do that, so a project administrator can make someone else an administrator but can't undo it or step down. The server refuses, and the engine reports EDOC-502 with "server administrator" as its `{permission}`. A UI should say so before it makes someone an administrator.
- **EMFStore servers can forbid it altogether.** With `AssignRoleToOrgUnit` left out of `emfstore.accesscontrol.projectadmin`, project administrators see roles but can't change them. That refusal is the same EDOC-502.
- **EMFStore's public API.** `AdminBroker` is internal, so the calls were made public in the fork (`ESRemoteProject.getUserRoles`, `setUserRole` and `removeUserRole`, from 2.1.0), rather than having Bindery depend on internals. The fork's administration interface doesn't replace them: only server administrators may change a project's roles through it, not the project's own administrators, and by default only programs on the server's machine reach it.

## Errors

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-110 | Delete document | Warning | Shared | {uri} will be deleted from {server} for everyone. This can't be undone. | Delete it, or cancel |
| EDOC-111 | Not deleted | Error | Shared | {uri} could not be deleted: {detail}. | Fix the cause, then delete it again |
| EDOC-504 | Last administrator | Error | Vellum, EMFStore | {user} is the only administrator of {uri}. | Make someone else an administrator first |
| EDOC-505 | Unknown user | Error | EMFStore | {server} has no user named {user}. | Check the name, or ask {server}'s administrator to add the user |
| EDOC-506 | Access not changed | Error | Vellum, EMFStore | {user}'s access to {uri} could not be changed: {detail}. | Fix the cause, then try again |

EDOC-502 covers a refusal by the server, with "administrator" as its `{permission}`, "server administrator" where EMFStore lets only those change a role, or "write" on CDO. EDOC-501's message said "to open {uri}", and now says "to use {uri}", to fit every action.

## User interface

The SPI ships without one. An application can call it from its own commands. If Bindery adds a UI later, it belongs in a bundle of its own, `com.humanfactor.emf.bindery.admin.ui`, outside the feature, so that ordinary users don't get it by default. Its delete dialog should ask the user to type the document's name.

## What the prototypes showed

Run in December 2026 against Vellum 1.3.1, EMFStore 2.0.0 and CDO servers in the test JVM, deleting a document that another client had open or had a local copy of.

| Another user's document | Vellum | EMFStore | CDO, online |
| --- | --- | --- | --- |
| Open, no changes | Stays open. Update fails with EDOC-301, Sync with EDOC-401. | Stays open. Update and Sync fail with EDOC-101. | Stays open, but empty: no root element |
| Open, with changes | Changes kept. Update fails with EDOC-301, Commit and Sync with EDOC-401. | Changes kept. Update, Commit and Sync fail with EDOC-101. | Emptied, and the changes can't be reached. Save fails with EDOC-701. |
| Closed, with saved, uncommitted changes | Doesn't open: EDOC-301. The files stay on disk. | Opens with its changes | Not applicable |
| The same, with a new document at the address | **Opens the new document, without the changes and without saying so. The next Save overwrites them on disk.** | Not applicable | Not applicable |

- **Out of date** isn't shown on Vellum or EMFStore when the document is gone.
- **CDO's cost.** Deleting loads every element of the document into the client: 1,000 elements took 0.3 seconds, 10,000 took 0.9 and 40,000 took 3.0, with server and client in one JVM. A very large document needs progress, and memory for all of it.
- **Vellum's grants.** Granting to a user who doesn't exist succeeds, and removing or demoting the last administrator is refused, as this page describes.

### Fix first

1. **Vellum copies with uncommitted changes.** Fixed: Open now fails with EDOC-705 and leaves the copy as it was, instead of replacing it (02-engines.md, Vellum engine, Actions). The table shows the behavior before the fix. To reach the changes, the user still has to open the copy without the server.
2. **Vellum's missing project.** Fixed: Update, Commit and Sync report EDOC-101 when the project is gone. A copy with uncommitted changes still opens, through `openKept` of Vellum 1.5.0, and Open of one without them reports EDOC-101. New asks before replacing a copy with uncommitted changes.
3. **CDO's emptied document.** Fixed: listeners hear `deleted`, and Save fails with EDOC-101 instead of EDOC-701 naming a conflict ([02-engines.md](02-engines.md), CDO engine, Deleted by another user).

## Order of work

1. Make the three fixes under "Fix first", each with a test. *Done.*
2. Build details and deletion in the core and the three engines, checked by one contract test that every engine runs. The same pull request moves ADM-01, ADM-02 and ADM-04 into 02-engines.md, with a capability matrix row, and EDOC-110 and EDOC-111 into 03-errors.md. *Done.*
3. Make the access calls public in the EMFStore fork's client, and release it. *Done* in 2.1.0: `ESRemoteProject.getUserRoles`, `setUserRole` and `removeUserRole`. The administration interface, also in 2.1.0, is for operators and isn't this.
4. Build access on Vellum and EMFStore, moving ADM-03 and its codes into the spec. *Done.*
5. Decide on a UI, a command-line tool and the browser once an application uses the SPI.

The operator runbooks can start at any time.

## Decisions

Settled in December 2026:

1. **Deletion removes the user's own local copy,** unless it has uncommitted changes. Always keeping it would leave copies of documents that no longer exist.
2. **Uncommitted changes don't block a deletion.** The document is deleted and the local copy is kept.
3. **XMI documents can't be deleted through Bindery.** They are ordinary files.
4. **CDO gets no access control** until an application needs it. It would need CDO's security bundles and a security manager set up in every repository.
5. **The first version doesn't offer to export the history** before deleting.
