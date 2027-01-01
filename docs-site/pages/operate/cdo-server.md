# Run a CDO server

The CDO engine keeps each document as a resource in a CDO repository and reaches it with CDO's Net4j client, from
CDO 4.28 in the Eclipse 2025-09 release. Any CDO 4.28 server works. This page covers what Bindery needs from the
repository; for installing and running a CDO server in general, see the
[CDO project's documentation](https://www.eclipse.org/cdo/).

## Addresses

A CDO document's address is `cdo://<server>/<repository>/<path>`: the server's host, and its port if not 2036, then
the repository name and the resource's path in the repository's resource tree. The namespace browser shows that
tree, CDO folders as folders and CDO resources as documents. Its roots are the repositories the application adds with
`CdoDocumentEngine.addRepository` and those a document was opened in.

The engine keeps one session per server, repository and user, and one transaction per open document (ON-01, ON-07).
Save commits the transaction.

## Repository settings

Which repository properties you need depends on what users do:

| Users need | Repository property | Without it |
| --- | --- | --- |
| Online editing, Save, Commit, Rollback, locks | Nothing beyond CDO's defaults | — |
| History: past commits, opening a document as of a commit (ON-06) | `supportingAudits` `true` | `getHistory()` returns null: no history |
| Branches (ON-06) | `supportingBranches` `true` | `getBranches()` is null; asking for a branch fails with [EDOC-106](../reference/errors.md#edoc-106) |
| Offline mode | `idGenerationLocation` `CLIENT`, `supportingAudits` `true` and `supportingBranches` `true` | Checkout fails with [EDOC-109](../reference/errors.md#edoc-109) and changes nothing |
| Server queries (ON-05) | CDO's OCL query handler, bundle `org.eclipse.emf.cdo.server.ocl`, on the server | Queries fail with [EDOC-306](../reference/errors.md#edoc-306) |
| Deletion that never breaks references from other documents | `ensureReferentialIntegrity` `true` | Deleting a document leaves other documents' one-way references to it broken |
| No duplicate business keys, whatever the client (SH-10) | `serializeCommits` `true`, and [`<keyCheck/>`](#business-keys) | Only Bindery's clients check |
| Sign-in (ON-08) | A user manager on the repository's session manager | The server asks for no sign-in |

Offline mode needs object IDs made on the client because the local copy creates the IDs of objects added offline,
and it needs audits and branches because it compares itself with the server's history. Online mode works with
either setup. Set these properties when you create the repository.

An application can find out what a repository offers, and which of these settings it lacks, with
[`CdoDocumentEngine.getRepository`](../guides/cdo.md#what-a-repository-offers) (ON-11).

## What Bindery stores in a repository

- **Documents** are CDO resources at the path their address names.
- **Attachments** (SH-05) are CDO binary resources named by the content's SHA-256 digest, in the reserved folder
  `.bindery/attachments`. The namespace browser hides `.bindery`. CDO stores identical content once, and never
  deletes stored content, even when nothing refers to it any more; Bindery offers no way to remove unused content
  on CDO.
- **The Bindery types package** (`http://www.humanfactor.com/bindery/types/1.0.0`), which holds the attachment data
  type, is registered in each session.
- **Package versions.** CDO keeps each object under the package version it was committed with, and every version's
  package. See [Upgrades](#upgrades).

## Locks and conflicts

The engine uses CDO's optimistic control (ON-02). A commit that conflicts with one another user made first is
refused with [EDOC-701](../reference/errors.md#edoc-701); the user's changes stay open.

Bindery takes no locks on its own; users lock elements (ON-10). Locking waits up to 5 seconds for a lock another
user holds, then fails with [EDOC-704](../reference/errors.md#edoc-704). Each view has CDO's lock notifications on,
so a Save that would touch a locked element fails at once. Commit, Rollback and Close release the document's locks,
and a dropped session's locks are released by the server.

## Business keys

A metamodel can say that the elements of a list must not share a key, such as an ISBN (SH-10). Bindery's clients check
that before they commit. Two users who commit at the same moment can still get past them, and so can clients that aren't
Bindery's. To have the server refuse such commits, install the bundles `com.humanfactor.emf.bindery.engine.cdo.server`
and `com.humanfactor.emf.bindery.keys` in the server, and turn the check on for each repository in `cdo-server.xml`:

```xml
<repository name="library">
  <property name="serializeCommits" value="true"/>
  <!-- your other properties, and the store -->
  <keyCheck/>
</repository>
```

A server that creates its repositories in code calls `CdoKeyCheck.install(repository)` instead.

- **`serializeCommits` must be `true`.** Commits then run one after another, which the check relies on. Without it the
  server stops with an error that names the property.
- **Look for the line `CDO repository library refuses duplicate business keys` in the server's log.** CDO ignores an
  element it doesn't know, so if the bundles are missing, `<keyCheck/>` does nothing and there is no such line.
- **Only the policy `reject` is enforced.** Under `conflict`, a user may choose to keep both elements, so the server
  lets them through. See [Elements with the same key](../guides/sharing-and-conflicts.md#elements-with-the-same-key-sh-10).
- **Duplicates already stored stop nobody.** Only a commit that makes a new one is refused, with
  [EDOC-708](../reference/errors.md#edoc-708).
- **Large documents.** Other commits wait during a check. One list of 10,000 elements took about 25 ms, or 155 ms when it
  had to be read from the database. A key compared across the document (`key.scope` `document`) makes the server read the
  whole document each time such a key changes.

## Connections

A server that can't be reached fails with [EDOC-601](../reference/errors.md#edoc-601). When a connection drops,
open documents keep their uncommitted changes, and each client connects again in the background, signs in with the
password it kept and reopens the transactions. Attempts start within a second and slow down to one every 30 seconds,
at random moments, so a restarted server isn't met by every client at once. A Save before that fails with
[EDOC-602](../reference/errors.md#edoc-602), and the user can retry or save a local copy with Save On.... Restarting
the server therefore doesn't lose users' uncommitted work, as long as their applications stay open.

Each client also sends its session's server a small request every 10 seconds, and connects again if two in a row get no
answer or the server has ended the session. The traffic keeps idle connections open through firewalls.
`CdoDocumentEngine.setCheckInterval` changes the interval ([Configuration](configuration.md)).

Sessions receive other users' commits as they happen (CDO passive updates), so documents stay current without
polling (ON-03).

## Upgrades

When an application ships a new metamodel version, CDO documents are upgraded by the client, one at a time: Open
asks the user ([EDOC-202](../reference/errors.md#edoc-202)), upgrades the document in memory with Cambium, and Save
commits the upgraded objects in place of the old ones. Nothing runs on the server. The upgraded objects get new
object IDs, so references from other documents into the old ones report
[EDOC-303](../reference/errors.md#edoc-303). Offline mode doesn't upgrade: such a document fails Open offline with
[EDOC-109](../reference/errors.md#edoc-109) until someone opens and saves it online. See
[Upgrade stored documents](upgrades.md).

## A reference setup

The showcase's Demo Servers view starts a CDO server inside the application, in
[`DemoServers.java`](../../../examples/com.humanfactor.emf.bindery.examples.showcase/src/com/humanfactor/emf/bindery/examples/showcase/DemoServers.java)
(`startCdo`). It is a small, complete example of a repository set up for every Bindery feature:

- a DB store on an H2 file database, with CDO's horizontal mapping strategy keeping audits and branches;
- one repository, `library`, with `supportingAudits` and `supportingBranches` `true` and `idGenerationLocation`
  `CLIENT`, so it works offline too;
- a Net4j TCP acceptor on `127.0.0.1:47802`, so documents are `cdo://localhost:47802/library/<path>`;
- no sign-in.

The engine's tests start in-memory servers in
[`CdoTestServer.java`](../../../com.humanfactor.emf.bindery.engine.cdo.tests/src/com/humanfactor/emf/bindery/engine/cdo/tests/CdoTestServer.java),
which also shows a user manager for sign-in and the OCL query handler for server queries.

A production server differs: run it as its own process, with a database CDO's DB store supports, a user manager,
and the transport security your network needs. The application then connects with a matching
`CdoDocumentEngine.Connector` (see [Configure the engines](configuration.md#connecting-to-servers)).
