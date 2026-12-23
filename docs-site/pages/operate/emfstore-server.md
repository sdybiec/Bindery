# Run an EMFStore server

The EMFStore engine keeps each document as a project on an EMFStore server. It uses the client of a
[fork of EMFStore](https://github.com/sdybiec/org.eclipse.emf.emfstore.core), which runs on Java 21 and Eclipse
2025-09. Run the fork's server for it: an EMFStore 1.9.0 server doesn't understand this client.

## Get the server

The fork's client and server bundles are in the p2 repository
[`releng/emfstore/site`](../../../releng/emfstore/README.md) in Bindery's repository. Use the client and server of the
same version.

Their own dependencies come from the Eclipse 2025-09 release, `https://download.eclipse.org/releases/2025-09/`.
Bindery's prototype found that the client and server resolve against Eclipse 2025-09 with nothing else. The server
answers over HTTPS through the Jetty it embeds, so it doesn't need a servlet container.

To upgrade stored projects when the metamodel changes, you also install Bindery's migrator on the server, with the
application's upgraders (see [Upgrades](#upgrades)).

## Configure the server

The server reads `conf/es.properties` in its folder, but fills in no missing setting, so start from the
`es.properties` that EMFStore ships and change what you need. The settings Bindery's tests and showcase set:

| Property | What to set |
| --- | --- |
| `emfstore.connection.port` | The port clients connect to. Bindery addresses omit it when it is 8080 |
| `emfstore.serialization.allow` | `com.humanfactor.emf.bindery.core.EDocumentAttachment;com.humanfactor.emf.bindery.core.EDocumentAttachment$SerializedForm`, if documents hold attachments. The server refuses other serialized values, so a Commit that sets an attachment fails without it |
| `emfstore.keystore.alias`, `emfstore.keystore.password` | The key in the server's own keystore (below) |
| `emfstore.accesscontrol.authentication.superuser` | The super user's name |
| `emfstore.accesscontrol.authentication.superuser.password` | The super user's password. Without one, the server asks on the console and stops if there is none |

The server keeps its files in the folder its location provider gives (extension point
`org.eclipse.emf.emfstore.server.locationProvider`).

## Certificates

EMFStore's client trusts a server only by a certificate it holds. The keystore EMFStore ships holds a certificate
that expired in 2011, signed with SHA-1 and a 1024-bit RSA key, so:

1. Give the server its own keystore, `emfstoreServer.keystore` in the server's folder. The tests and showcase make
   one with the JDK's `keytool -genkeypair` (RSA, 2048 bits, with `localhost` in the subject alternative names for a
   local server), and export its certificate with `keytool -exportcert -rfc`.
2. Give the certificate to the application, which installs it on each client with
   `EmfStoreDocumentEngine.addServer(host, port, certificate)`. It takes PEM or DER, and calling it again replaces the
   certificate, for example after you renew the key.

A client that was never given the certificate tries the one EMFStore ships, which doesn't match your server, so
every call to the server fails.

## Users and sign-in

EMFStore's server always asks for a sign-in. The engine asks the application's credential provider on the first call
to a server, up to three times, and fails with [EDOC-501](../reference/errors.md#edoc-501) if the sign-in is refused
or not given (SH-07). EMFStore never keeps the password on the client. Users and their access to projects are EMFStore's
own; Bindery adds none.

| Server answer | Users see |
| --- | --- |
| Refused sign-in | [EDOC-501](../reference/errors.md#edoc-501) |
| Session timed out or unknown | [EDOC-503](../reference/errors.md#edoc-503); the next call signs in again |
| Access control refused the call | [EDOC-502](../reference/errors.md#edoc-502), naming read or write access |
| Unknown project ID | [EDOC-101](../reference/errors.md#edoc-101) |
| No answer within 10 minutes | [EDOC-603](../reference/errors.md#edoc-603) |
| Another user holds the project while they sync | [EDOC-707](../reference/errors.md#edoc-707), once a Sync's time limit or, for Commit, two minutes (`emfstore.lease.commitWait`) are up |
| Can't connect | [EDOC-601](../reference/errors.md#edoc-601); users keep working on their local copies |

## Projects and addresses

A document is a whole project. Its address is `emfstore://<host>[:port]/<projectId>`, with the global ID the server
gives the project when it is shared, so renaming a project keeps its address. A document created but not shared yet
is `emfstore://<host>[:port]/local/<localId>`.

Attachments (SH-05) are files of the project, through EMFStore's file transfer, named by their SHA-256 digest.
Bindery can't remove unused attachment content on EMFStore.

EMFStore keeps a whole project in memory, on the server and the client. Update and Checkout fetch large change sets in
pages of at most 10,000 operations. Documents too large for memory belong on Vellum or CDO.

## Out of date

EMFStore's server never pushes changes, so the engine polls: every 5 minutes by default, each open shared document
that has signed in asks its server whether a newer version exists. When one does, the document shows the Out of date
overlay. The application changes the interval with `EmfStoreDocumentEngine.setPollInterval`, and `Duration.ZERO`
stops polling. A Commit from
a copy that is behind the server fails with [EDOC-703](../reference/errors.md#edoc-703).

## Upgrades

When the application ships a new metamodel version, the projects stored on the server must be upgraded on the
server: a client never upgrades and commits a project, because EMFStore would send the whole upgrade as change
operations. Bindery's migrator bundle, `com.humanfactor.emf.bindery.engine.emfstore.migration`, does this with
Cambium. It plugs into EMFStore's extension point `org.eclipse.emf.emfstore.migration.migrator`; EMFStore uses the
first migrator it finds.

1. Stop the server.
2. Install the migrator bundle, Cambium, and the application's upgraders (its Cambium evolution, registered with
   Cambium's extension points) on the server.
3. Start the server once in EMFStore's migration mode, with `-Demfstore.migration=true`. It upgrades every stored
   project, its states and the operations in its history, recomputes each version's checksum, and stops without
   serving.
4. Start the server as usual.

A project the migrator can't read or upgrade is left as it was, and EMFStore logs the failure. The migrator works
with change packages kept in memory, EMFStore's default; a server that keeps them in files
(`emfstore.server.fileBasedChangePackage`) is refused whole.

Install the same migrator bundle in the application too. Before EMFStore's client workspace starts, the engine runs
it over each local copy, so copies with uncommitted changes keep updating and committing against the upgraded
server. Until the server is upgraded, users of the new application see an upgraded read-only copy; see
[Upgrade stored documents](upgrades.md#emfstore).

## A reference setup

[`DemoServers.java`](../../../examples/com.humanfactor.emf.bindery.examples.showcase/src/com/humanfactor/emf/bindery/examples/showcase/DemoServers.java)
(`startEmfStore`) runs an EMFStore server inside the showcase on port 47803: it makes the keystore with `keytool`,
writes `es.properties` from EMFStore's defaults, starts the server, and calls `addServer` with the exported
certificate. The engine's tests do the same in
[`TestServer.java`](../../../com.humanfactor.emf.bindery.engine.emfstore.tests/src/com/humanfactor/emf/bindery/engine/emfstore/tests/TestServer.java),
and the migrator's tests restart the server in migration mode in
[their `TestServer.java`](../../../com.humanfactor.emf.bindery.engine.emfstore.migration.tests/src/com/humanfactor/emf/bindery/engine/emfstore/migration/tests/TestServer.java).
