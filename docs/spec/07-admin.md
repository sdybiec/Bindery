# Administration

**Status: proposed.** Nothing on this page is built. It proposes four requirements, ADM-01 to ADM-04, five error codes and an API. None of them enters [02-engines.md](02-engines.md), [03-errors.md](03-errors.md) or `errors.json` until the design is agreed. "Decisions to make", at the end, lists what is still open.

People who look after shared documents need to delete the ones nobody uses, see who changed a document last, and decide who may read and change it. Bindery offers none of this today: `EDocumentNamespace` (SPI-01) only lists documents and says whether one exists. This page proposes a small, optional SPI for it.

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
| Quotas, audit, health and settings | Vellum has its own tools for these. No equivalent was found in EMFStore's client API or CDO's console commands. |
| Releasing another user's CDO lock | Found only on CDO's server console. Vellum and EMFStore documents have no element locks (ON-10). |
| Unused CDO attachment content | Finding it means reading every document in the repository ([02-engines.md](02-engines.md), Attachments). |

The operator pages of the doc site should say how to do each of these with the server's own tools. That work doesn't depend on this page.

## What the servers offer

Checked against Vellum 1.3.1, the EMFStore fork's 2.0.0 bundles, and CDO's bundles in the target platform.

| | Vellum | EMFStore | CDO, online |
| --- | --- | --- | --- |
| Who may delete | The project's administrators | The project's or the server's administrators | Anyone who may write the resource |
| Deleting | Public client call, which must repeat the project's name | Public client call (`ESRemoteProject.delete`) | Deleting the resource in a transaction and committing |
| What goes | Every version, every branch and the grants | The project and its versions; its files stay on the server's disk unless a server administrator deletes it | The resource; a repository with audits keeps its past states |
| Roles on a document | Reader, writer, administrator | Reader, writer, project administrator | None without CDO's security bundles, which Bindery doesn't use |
| Changing roles | Public client calls, for the project's administrators | `AdminBroker`, an internal class, for the project's administrators | None |
| Last administrator | Can't be removed or demoted | No such rule was found | Not applicable |

A project's own administrators can do all of this with their ordinary sign-in. So the SPI needs no separate operator account, and never asks for one.

XMI is left out: its documents are files, and the operating system already deletes them and controls access. The CDO engine's offline mode is left out too, because administration needs the server.

## The API

`EDocumentEngine` would gain one method, with a default that returns null, so existing engines still compile:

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
5. It removes this user's local copy, unless the copy has uncommitted changes. Such a copy is kept, and can still be opened offline and saved elsewhere with Save On....

**It can't be undone** from Bindery on any engine. Only a server backup brings a document back.

**Other users** aren't asked, because no server says who has a local copy. Their copies stay on their machines. Their next Update, Commit or Sync should fail with EDOC-101, keeping their changes, and Save On... still works. If someone shares a new document at the same address, an old copy must be refused with EDOC-705, never merged into it.

**EMFStore's files.** When a project administrator who isn't a server administrator deletes a project, EMFStore's client asks the server to keep the project's files. The document is gone for users, but its content stays on the server's disk until an operator removes it. The operator page should say so, because someone who deletes a document for privacy would expect otherwise.

**CDO.**

- Attachment content stays in the repository's `.bindery` folder, because other documents may use it.
- A repository can be set up to refuse deleting something that others still refer to (`ensureReferentialIntegrity`). That refusal is EDOC-111. In other repositories, references from other documents break, and show up as EDOC-303 when those documents open.

## Access (ADM-03)

| Role | Vellum | EMFStore | May |
| --- | --- | --- | --- |
| Reader | `READER` | `ReaderRole` | Open the document and Update |
| Writer | `WRITER` | `WriterRole` | Also Commit |
| Administrator | `ADMIN` | `ProjectAdminRole` | Also delete the document and change access |

- **The last administrator** can't be revoked or given a lower role: EDOC-504. Vellum enforces this. On EMFStore the engine checks before it sends the change, so two administrators removing each other at the same moment could still leave none.
- **Unknown users.** EMFStore only grants to users it has, and an unknown name is EDOC-505. Vellum's server doesn't check the name in the code read, so a misspelled name gets a grant nobody can use. Ordinary users can't list Vellum's accounts, so the engine can't check either.
- **EMFStore groups and server administrators** can also have access. `getAccess` reports only roles given directly to a user, so the UI says that others may have access too.
- **Your own access.** Administrators may lower or revoke their own role while another administrator remains.
- **EMFStore needs a public API first.** `AdminBroker` is internal. The fork is ours to change, so the calls this page needs would be made public there, rather than having Bindery depend on internals.

## Errors

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-110 | Delete document | Warning | Shared | {uri} will be deleted from {server} for everyone. This can't be undone. | Delete it, or cancel |
| EDOC-111 | Not deleted | Error | Shared | {uri} could not be deleted: {detail}. | Fix the cause, then delete it again |
| EDOC-504 | Last administrator | Error | Vellum, EMFStore | {user} is the only administrator of {uri}. | Make someone else an administrator first |
| EDOC-505 | Unknown user | Error | EMFStore | {server} has no user named {user}. | Check the name, or ask {server}'s administrator to add the user |
| EDOC-506 | Access not changed | Error | Vellum, EMFStore | {user}'s access to {uri} could not be changed: {detail}. | Fix the cause, then try again |

EDOC-502 covers a refusal by the server, with "administrator" or, on CDO, "write" as its `{permission}`. EDOC-501's message says "to open {uri}", which would be wrong here, so its wording needs to change to fit every action.

## User interface

The SPI ships without one. An application can call it from its own commands. If Bindery adds a UI later, it belongs in a bundle of its own, `com.humanfactor.emf.bindery.admin.ui`, outside the feature, so that ordinary users don't get it by default. Its delete dialog should ask the user to type the document's name.

## Prototype first

These decide details above and are not yet known:

1. **Deleted while open elsewhere.** What a Vellum, EMFStore and CDO client sees when another user deletes the document it has open, or holds a local copy of.
2. **Same address again.** Whether EMFStore and Vellum both refuse an old copy after a new document takes a deleted one's address.
3. **CDO's cost.** What deleting a very large resource costs, since CDO may need to load it to detach its contents.

## Order of work

1. Agree this page. Move ADM-01, ADM-02 and ADM-04 into 02-engines.md with a capability matrix row, and EDOC-110 and EDOC-111 into 03-errors.md.
2. Run the prototypes above, and correct this page where they disagree with it.
3. Build details and deletion in the core and the three engines, checked by one contract test that every engine runs.
4. Make the access calls public in the EMFStore fork, and release it.
5. Move ADM-03 and its codes into the spec, then build access on Vellum and EMFStore.
6. Decide on a UI, a command-line tool and the browser once an application uses the SPI.

The operator runbooks can start at any time.

## Decisions to make

1. **Whether deletion removes the user's own local copy.** As proposed, it does unless the copy has uncommitted changes. The alternative is to always keep it, which is safer but leaves copies of documents that no longer exist.
2. **Whether to refuse deletion while this user has uncommitted changes.** As proposed, the document is deleted and the copy is kept. The alternative is to stop and ask them to commit or discard first.
3. **Whether XMI documents can be deleted too.** Leaving XMI out is simplest. Including it would help applications whose documents have a sibling attachments folder or partitions, which are easy to leave behind when deleting by hand.
4. **Whether CDO gets access control.** It would need CDO's security bundles and a security manager set up in every repository. Leaving it out is proposed until an application asks.
5. **Whether EDOC-110 is enough for documents with history.** An alternative is to offer to export the history first. Vellum's client has a public call for it.
