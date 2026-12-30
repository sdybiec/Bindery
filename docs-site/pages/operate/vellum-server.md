# Run a Vellum server

The Vellum engine keeps each document as a project on a Vellum server and reaches it with Vellum's EMF client, from
Vellum 1.10.0, over HTTP. Running the server itself (deployment, configuration, health, backups, scaling) is covered by
Vellum's own operator documentation:

**[Operate Vellum](https://sdybiec.github.io/Vellum/operate/)**

This page covers only what Bindery needs from a Vellum server. Setting names below are Vellum's configuration keys;
Vellum's configuration reference gives the environment variable for each.

## Checklist

| Bindery needs | Vellum setting | Without it |
| --- | --- | --- |
| Users who can sign in | `vellum.auth.provider`, and for the in-memory provider `vellum.users` | `vellum.users` defaults to one user, `admin:admin` |
| Access to each project | Project roles, granted by an operator | [EDOC-502](../reference/errors.md#edoc-502) |
| Attachments | `vellum.blob.dir`, a folder for the blob store | Attachment content can't be uploaded or read |
| Out of date notices | `vellum.events.enabled` `true` | No Out of date overlay; Update still works. Replicas ask for new versions every 30 seconds |
| Browser apps on another origin | `vellum.allowed.origins` | The browser blocks the app's requests |
| Users who work offline for more than 30 days | `vellum.commit.token-retention` above the longest time (Vellum 1.9.0) | A commit whose answer was lost can come back to its user as a conflict with their own change |
| Upgrading projects to a new metamodel | A Cambium migration registered on the server | Projects stay at the old version; users see read-only copies |

## Projects and addresses

A Vellum document's address is `vellum://<server>/<project>/<model>`: the server's host, its port if not 8080, then
the project ID and the model. For now a document is a whole project holding one model, and the model segment is the
project ID, as in `vellum://models.example.com/orders/orders`. Projects that hold several models aren't opened yet;
any other model segment fails with [EDOC-101](../reference/errors.md#edoc-101).

New shares a new project on the server, unless the application turns sharing on New off.

The engine connects to `http://<server>` by default. To use HTTPS, or a proxy path, the application gives the engine
its own `VellumDocumentEngine.Connector`; see [Configure the engines](configuration.md#connecting-to-servers).

## Users and access

The engine first lists the server's projects; if the server asks for a sign-in, it asks the application's credential
provider, up to three times (SH-07, OFF-04). Access is Vellum's: an operator grants each user a role on each project,
`READER`, `WRITER` or `ADMIN`, with Vellum's admin API, console or CLI (`acl-grant <project> <user> <role>`).
A project's administrators can also do it from an application
([Who has access](../guides/sharing-and-conflicts.md#who-has-access-to-a-stored-document-adm-03)).

| Server answer | Users see |
| --- | --- |
| Sign-in refused or not given | [EDOC-501](../reference/errors.md#edoc-501) |
| Session ended (after 30 minutes) and the password no longer works | [EDOC-503](../reference/errors.md#edoc-503); the next action asks again |
| Access denied | [EDOC-502](../reference/errors.md#edoc-502), naming read or write access |
| No answer within 30 seconds | [EDOC-603](../reference/errors.md#edoc-603) |
| Can't connect | [EDOC-601](../reference/errors.md#edoc-601); users keep working on their local copies |
| A local copy whose history isn't the server's | [EDOC-705](../reference/errors.md#edoc-705); nothing is sent |

## Attachments

Bindery keeps each attachment's content as a Vellum blob named by its SHA-256 digest, and names each digest the model
uses with a `File` node beside the model, which keeps the blob through Vellum's blob garbage collection (SH-05).
Vellum routes its blob endpoints only when the server has a blob store, set with `vellum.blob.dir`. Commit and Sync
upload content before committing; content larger than the server accepts (256 MiB by default) fails with
[EDOC-404](../reference/errors.md#edoc-404) and stays in the user's local workspace.

## Change notification

While connected, each open document listens to the project's version-event stream and shows the Out of date overlay
when another user commits. Vellum sends version events only when `vellum.events.enabled` is `true`; it is off by
default. With it off, documents never show Out of date, and users bring changes in with Update or Sync. Watching is
best effort and never fails an action.

## The project's metamodel

New records the root's package namespace URI as the project's metamodel, and every Commit and Sync declares it. The
server refuses a commit from a different metamodel (metamodel skew), which users see as
[EDOC-401](../reference/errors.md#edoc-401) naming the refusal. Open looks the recorded URI up in the application;
a project whose metamodel the application doesn't have fails with [EDOC-201](../reference/errors.md#edoc-201). A
project shared without a recorded metamodel accepts any.

## Migrating projects to a new metamodel version

A client never upgrades a Vellum project and commits it: the server would refuse it as metamodel skew. An operator
migrates the project on the server instead (SPI-05):

1. Give the server a Cambium migration, a `CambiumMigrationStrategy` from one version to the next: in a jar in its `lib`
   directory that names it with a `MigrationProvider`, or, in a program that embeds the server, with
   `node.admin().withMigration(name, strategy)`. Set `vellum.backup.dir` to a directory with room for the whole store.
2. List the migrations the server has with the admin command `migrations`.
3. Try it with `upgrade-preview <migration> <project>`, which writes nothing and lists what the upgrade drops and adds.
4. Ask everyone to commit their changes and close their documents. Bindery carries uncommitted changes across when it
   can, but not when they conflict with a commit from before the migration.
5. Run `upgrade <migration> <project>`, or `all` for every project that needs it. `jobs` says how it is doing.

These commands need Vellum 1.6.0; its guide *Upgrade a model* has the details. On an older server, run
`migrate <project> <branch> <migration>` for each branch. A 1.6.0 server changes its database when it first starts, and an
older server doesn't start on that database afterwards, so back it up before you update the server.

The upgrade closes the projects to changes, backs the store up, re-baselines every branch at the new version, records the
new metamodel and opens the projects again. While a project is closed, users can open and update it, and Commit and Sync fail
with [EDOC-604](../reference/errors.md#edoc-604), which says its model is being upgraded; their changes are kept.
To close a project yourself, run `maintenance-enter <project> back at 5 pm`, and `maintenance-exit <project>` to open it again;
EDOC-604 then shows your reason.
Clients at the new version then open and commit the project as usual, and clients still at the old one are refused.
A local copy from before the migration is replaced when it is next opened online, with its uncommitted changes carried across. If they
can't be, Open says why ([EDOC-206](../reference/errors.md#edoc-206)), and the copy is kept and opens read-only. The migration is refused, with nothing written, if the branch moved while it ran; run it again.

The versions before the migration stay in the project's history, stored under the older version, and Vellum 1.3.0
records which metamodel each version was stored under. Bindery opens such a version from the history upgraded, so
users still see it as it was. Migrate on a server that runs Vellum 1.3.0 or later: a migration on an older server
records nothing, and Bindery then reads that project's older versions with the newer metamodel.

Until you migrate a project, users of the new application see it as an upgraded, read-only copy. See
[Upgrade stored documents](upgrades.md#vellum).

## Names with spaces

Until Vellum 1.6.0, its Java client sent a space in a name as a plus sign. A project shared as `Spring Plan` by a Bindery
application with an older Vellum client is therefore stored as `Spring+Plan`, and an application with Vellum 1.6.0 finds it
only under that name: open `vellum://server/Spring+Plan/Spring+Plan`. A local copy made under the old address isn't found
there, so have users commit before they get the new application.

## Browser apps

Browser apps built on Bindery's browser Vellum engine reach the server from the user's browser, so a server on
another origin must allow the app's origin with `vellum.allowed.origins`, a comma-separated list. Empty, the default,
allows same-origin requests only. The showcase's demo server, in
[`DemoServers.java`](../../../examples/com.humanfactor.emf.bindery.examples.showcase/src/com/humanfactor/emf/bindery/examples/showcase/DemoServers.java),
allows `http://localhost:5199` and `https://sdybiec.github.io`, where the browser showcase runs.

## A reference setup

The same `startVellum` method in
[`DemoServers.java`](../../../examples/com.humanfactor.emf.bindery.examples.showcase/src/com/humanfactor/emf/bindery/examples/showcase/DemoServers.java)
launches a Vellum server in process with `ServerLauncher`: an H2 file database, a blob folder, version events on,
the browser origins above, one user (`demo`), and port 47801. Use it to see the settings together; run a production
server as Vellum's operator documentation describes.
