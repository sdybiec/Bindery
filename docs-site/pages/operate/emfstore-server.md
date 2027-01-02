# Run an EMFStore server

The EMFStore engine keeps each document as a project on an EMFStore server. It uses the client of a
[fork of EMFStore](https://github.com/sdybiec/org.eclipse.emf.emfstore.core), which runs on Java 21 and Eclipse
2025-09. Run the fork's server for it: an EMFStore 1.9.0 server doesn't understand this client.

## Get the server

Download the server for Linux, Windows or macOS from the fork's
[release 2.16.3](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/releases/tag/v2.16.3). To build it into a product
of your own, take its bundles from the release's p2 site, `https://sdybiec.github.io/org.eclipse.emf.emfstore.core/releases/2.16.3/`.
Use the client and server of the same version.

A 2.0.0 server stored commits as links that are empty after a restart, though not those of clients that use Bindery's
engine, which keeps pending changes in memory. If other clients commit to your server, read
[Versions that 2.0.0 damaged](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/master/docs/administration.md#versions-that-200-damaged)
before you upgrade it.

Their own dependencies come from the Eclipse 2025-09 release, `https://download.eclipse.org/releases/2025-09/`.
Bindery's prototype found that the client and server resolve against Eclipse 2025-09 with nothing else. The server
answers over HTTPS through the Jetty it embeds, so it doesn't need a servlet container.

To upgrade stored projects when the metamodel changes, you also install EMFStore's Cambium migration on the server,
with the application's upgraders (see [Upgrades](#upgrades)).

To run it in a container, use the image `ghcr.io/sdybiec/emfstore-server:2.16.3`
([In a container](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#in-a-container)).

## Configure the server

The server reads `conf/es.properties` in its folder, but fills in no missing setting, so start from the
`es.properties` that EMFStore writes when it first starts and change what you need. An environment variable can set each
of them too, such as `EMFSTORE_CONNECTION_PORT` for `emfstore.connection.port`, except the keystore's
([Settings from environment variables](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#settings-from-environment-variables)).
The settings Bindery's tests and showcase set:

| Property | What to set |
| --- | --- |
| `emfstore.connection.port` | The port clients connect to. Bindery addresses omit it when it is 8080 |
| `emfstore.serialization.allow` | `com.humanfactor.emf.bindery.core.EDocumentAttachment;com.humanfactor.emf.bindery.core.EDocumentAttachment$SerializedForm`, if documents hold attachments. The server refuses other serialized values, so a Commit that sets an attachment fails without it |
| `emfstore.checksum.timezone` | The old server's time zone, such as `America/New_York`, if you move a server and your models have dates ([Time zone](#time-zone)). Bindery's tests and showcase don't set it |
| `emfstore.keystore.alias`, `emfstore.keystore.password` | The key in the server's own keystore (below) |
| `emfstore.accesscontrol.authentication.superuser` | The super user's name |
| `emfstore.accesscontrol.authentication.superuser.password` | The super user's password. The server replaces it with a salted hash. Without one, it makes one and writes it to `conf/initial-super-user-password.txt` |

The server keeps its files in the folder its location provider gives (extension point
`org.eclipse.emf.emfstore.server.locationProvider`).

## Time zone

If your models have dates (`EDate`), EMFStore's checksum of a project depends on a time zone. The server uses its
computer's and tells the clients, which can be in any other. This needs 2.16.3 on both sides: with an older client or
server in another time zone than the other, a Commit fails although the server stored it.

Keep the time zone when you move the server. Containers usually run in UTC, so set `emfstore.checksum.timezone` to the old
server's time zone before you first start the new one. Without it, `check` reports wrong checksums and Update can fail,
though nothing is damaged
([Time zone](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#time-zone)).

## Certificates

EMFStore's client trusts a server only by a certificate it holds, and a new client holds none, so:

1. Start the server. It makes its own keystore, `emfstoreServer.keystore` in its folder, and writes its certificate
   next to it, `emfstoreServer.crt`. To use a key of your own, put your keystore there first and set its alias and
   password. The tests and showcase do that with the JDK's `keytool`.
2. Give the certificate to the application, which installs it on each client with
   `EmfStoreDocumentEngine.addServer(host, port, certificate)`. It takes PEM or DER, and calling it again replaces the
   certificate.

To replace the server's certificate without interrupting users, prepare the next one with `certificate-prepare` and switch
later with `certificate-switch`. Clients learn the next certificate when they sign in to the server. A client that didn't
sign in between the two needs `addServer` with the new certificate
([The server's certificate](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#the-servers-certificate)).

Every call to the server fails on a client that was never given the certificate. A server that still uses the keystore
EMFStore 1.x shipped needs a new one, because everybody has that key.

## Users and sign-in

EMFStore's server always asks for a sign-in. The engine asks the application's credential provider on the first call
to a server, up to three times, and fails with [EDOC-501](../reference/errors.md#edoc-501) if the sign-in is refused
or not given (SH-07). The client keeps the password in memory only. Users and their access to projects are EMFStore's
own; Bindery adds none.

A new server keeps passwords in its own data, so you create users and set passwords with `user-create` and
`user-password`. A server set up before 2.3.0 keeps them in a file until you run `passwords-import`. To block a user
without deleting the account, run `user-disable`: it ends their sessions, and signing in fails until `user-enable`. They see
the same message as for a wrong password, so tell them. Their local copies stay on their computers.

Create users on the server. A project's administrators can then give them roles on that project from an application
([Who has access](../guides/sharing-and-conflicts.md#who-has-access-to-a-stored-document-adm-03)). Only an administrator of the
server can lower or remove a project administrator. To keep all role changes to the server's administrators, leave
`AssignRoleToOrgUnit` out of `emfstore.accesscontrol.projectadmin`.

| Server answer | Users see |
| --- | --- |
| Refused sign-in, or a disabled account | [EDOC-501](../reference/errors.md#edoc-501) |
| Session ended and the password no longer works | [EDOC-503](../reference/errors.md#edoc-503); the next call asks again |
| Access control refused the call | [EDOC-502](../reference/errors.md#edoc-502), naming read, write, administrator or server administrator access |
| Unknown project ID | [EDOC-101](../reference/errors.md#edoc-101) |
| No answer within 10 minutes | [EDOC-603](../reference/errors.md#edoc-603) |
| Another user holds the project while they sync | [EDOC-707](../reference/errors.md#edoc-707), once a Sync's time limit or, for Commit, two minutes (`emfstore.lease.commitWait`) are up |
| Can't connect | [EDOC-601](../reference/errors.md#edoc-601); users keep working on their local copies |
| The server is in maintenance | [EDOC-604](../reference/errors.md#edoc-604) with your message |
| The server's disk is almost full | [EDOC-604](../reference/errors.md#edoc-604), saying so |
| The project was upgraded or restored to an older state, and the local copy isn't of it | [EDOC-705](../reference/errors.md#edoc-705); nothing is sent |

## Projects and addresses

A project holds documents in folders. A document's address is `emfstore://<host>[:port]/<projectId>/<path>`, with the
global ID the server gives the project when it is shared. A document of a project that isn't shared yet is
`emfstore://<host>[:port]/local/<localId>/<path>`. Users' roles belong to the project, not to its folders.

Projects made before Bindery had folders hold one document. Update Bindery for everyone who uses a project before a
second document is added to it.

Attachments (SH-05) are files of the project, through EMFStore's file transfer, named by their SHA-256 digest.
Bindery can't remove unused attachment content on EMFStore.

When an application deletes a document ([Details and deletion](../guides/sharing-and-conflicts.md#details-and-deletion-of-stored-documents-adm-01-adm-02)), the server moves the project to its trash. For 30 days
(`emfstore.trash.keepDays`) you can bring it back with `trash-restore`. If the content must be gone, for example for
privacy, have a server administrator do the deletion, then run `trash-purge`. When the user is an administrator of
that project but not of the server, its attachments stay on the server's disk until you remove them. Backups still
hold the project
([Deleted projects](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#deleted-projects)).

EMFStore keeps a whole project in memory, on the server and the client. Update and Checkout fetch large change sets in
pages of at most 10,000 operations. Documents too large for memory belong on Vellum or CDO.

## Maintenance

To stop changes for a while, for example before you move the server, put it in maintenance with
`maintenance on --message "Back at 5 pm."` and end it with `maintenance off`
([EMFStore's administration guide](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#maintenance-and-stopping)).
A restart ends it too. Meanwhile:

- Users can sign in, open, check out and update documents, and save to their local copies.
- Commit, Sync, sharing a new document, deleting one and changing who has access fail with
  [EDOC-604](../reference/errors.md#edoc-604), which shows your message. Say in it when users can try again.
- Nothing is committed later by itself. Users commit again once maintenance ends.

## Backups and the disk

Set `emfstore.admin.backup.time`, such as `02:15`, and the server makes a backup every day. With
`emfstore.admin.backup.password` it encrypts them; without that password nobody can restore them. EMFStore's command line
also backs up a running server, restores one project from a backup (`project-restore`), and checks
that every stored version can still be read (`check`). See
[EMFStore's administration guide](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/v2.16.3/docs/administration.md#backup-and-restore).
After you restore an older state, users whose local copies are ahead of it get
[EDOC-705](../reference/errors.md#edoc-705). They save their work with Save On... and check the document out again.

Below 100 MB of free disk space the server refuses changes, and users see [EDOC-604](../reference/errors.md#edoc-604)
until there is space again.

## Out of date

The server announces each new version to the open shared documents of the other users, which then show the Out of date
overlay. Each open document keeps one connection for this; `emfstore.events.maxStreams` in the server's settings limits
how many there are, 256 by default. A proxy in front of the server must pass on answers at once and keep a quiet
connection open for more than 20 seconds.

While a document isn't connected this way, it asks the server every 5 minutes. The application changes the interval
with `EmfStoreDocumentEngine.setPollInterval`, and `Duration.ZERO` turns change notification off. A Commit from
a copy that is behind the server fails with [EDOC-703](../reference/errors.md#edoc-703).

## Upgrades

When the application ships a new metamodel version, the projects stored on the server must be upgraded on the
server: a client never upgrades and commits a project, because EMFStore would send the whole upgrade as change
operations. The fork's optional feature *EMFStore Cambium Migration*,
`org.eclipse.emf.emfstore.migration.cambium.feature`, does this with Cambium. It plugs into EMFStore's extension point
`org.eclipse.emf.emfstore.migration.migrator`; EMFStore uses the first migrator it finds, so install only one.

1. Stop the server.
2. Install the feature, which includes Cambium, and the application's upgraders (its Cambium evolution, registered with
   Cambium's extension points) on the server.
3. Try the upgrade with `-Demfstore.migration=dry-run`. It changes nothing and reports what would fail.
4. Start the server once in EMFStore's migration mode, with `-Demfstore.migration=true`. It upgrades every stored
   project, its states and the operations in its history, recomputes each version's checksum, makes a backup before it
   replaces the files, and stops without serving.
5. Start the server as usual.

If a project can't be read or upgraded, the run ends with an error and the projects are as they were. If an upgrade step
computes values, the log names the versions whose history no longer leads to the upgraded state: users with a copy of an
older version have to check the project out again.
[Upgrading stored models](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/master/docs/administration.md#upgrading-stored-models)
in EMFStore's documentation has the details.

Install the bundle `org.eclipse.emf.emfstore.migration.cambium` in the application too. EMFStore's client upgrades
each local copy with it as its workspace starts, so copies with uncommitted changes keep updating and committing
against the upgraded server. Until the server is upgraded, users of the new application see an upgraded read-only copy; see
[Upgrade stored documents](upgrades.md#emfstore).

## A reference setup

[`DemoServers.java`](../../../examples/com.humanfactor.emf.bindery.examples.showcase/src/com/humanfactor/emf/bindery/examples/showcase/DemoServers.java)
(`startEmfStore`) runs an EMFStore server inside the showcase on port 47803, with its interface for browsers on 47805: it makes the keystore with `keytool`,
writes `es.properties` from EMFStore's defaults, starts the server, and calls `addServer` with the exported
certificate. The engine's tests do the same in
[`TestServer.java`](../../../com.humanfactor.emf.bindery.engine.emfstore.tests/src/com/humanfactor/emf/bindery/engine/emfstore/tests/TestServer.java),
and the tests of upgrading restart the server in migration mode in
[their `TestServer.java`](../../../com.humanfactor.emf.bindery.engine.emfstore.migration.tests/src/com/humanfactor/emf/bindery/engine/emfstore/migration/tests/TestServer.java).
