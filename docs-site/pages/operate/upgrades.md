# Upgrade stored documents

When an application ships a new version of its metamodel, documents stored under the older version must be upgraded
(SPI-05). Bindery upgrades them with Cambium, using the upgraders the application registers: one for each Cambium
evolution in Cambium's registry, which in Eclipse Cambium fills from its `emodel_evolution` and `emodel_migrator`
extension points (`XmiUpgrading`). Every engine uses the same upgraders, but where and when the upgrade runs differs:

| Engine | Who upgrades | When |
| --- | --- | --- |
| XMI | The user's application | On Open, after asking; Save writes the new version |
| CDO | The user's application | On Open, after asking; Save commits the upgraded objects in place of the old ones |
| EMFStore | You, on the server, with Bindery's migrator | When you restart the server once in migration mode |
| Vellum | You, on the server, with a Cambium migration | When you run Vellum's `upgrade` admin command |

For XMI and CDO there is nothing for you to run: install the new application. For EMFStore and Vellum, plan the
server upgrade with the application rollout.

## What users see

When Open finds a document stored under an older version than the application has, it asks first with
[EDOC-202](../reference/errors.md#edoc-202): "*Orders* uses version 1.0.0 of its metamodel. The current version is
2.0.0." The user chooses:

- **Upgrade** (XMI, CDO): the document is upgraded in memory and needs a save. Until it is saved,
  `isUpgradeNeeded()` is true; Close without saving leaves the stored document as it was.
- **Open read-only**: the upgraded document opens read-only and is never written over the original. Save As...
  writes it to a new document at the new version.
- **Cancel**: Open fails with EDOC-202 and nothing changes.

On EMFStore and Vellum, the application can't upgrade a project it then commits. Until you upgrade the server, users
of the new application see an upgraded, read-only copy, and Update shows newer versions upgraded in turn.

Other errors on the way:

| Code | Meaning | What to do |
| --- | --- | --- |
| [EDOC-201](../reference/errors.md#edoc-201) | The document's metamodel isn't installed in the application | Install the metamodel bundle, or the application version that has it |
| [EDOC-203](../reference/errors.md#edoc-203) | Cambium failed; the detail names the failing step, such as `(step 1.0.0 -> 1.1.0, com.acme.MigratorV1_0_0)` | Report it to the application's developers; the document wasn't changed |
| [EDOC-204](../reference/errors.md#edoc-204) | The document is newer than every version the application's upgraders know | Update the application on this machine |
| [EDOC-303](../reference/errors.md#edoc-303) | After an upgrade that gave elements new IDs, references from other documents don't resolve | Open the referring documents; see the engine sections below |

EDOC-204 usually means users run different application versions against the same server or shared folder. Roll out
the new version to everyone who shares documents.

## XMI

Users upgrade their own files: Open asks, Cambium upgrades the document in memory as it loads, and Save, Save As...
or Close with Save writes the new version. Files the document references are upgraded in memory without asking, read
only, and are upgraded themselves when opened. A partitioned document is upgraded one partition at a time when
Cambium's steps allow it, whole otherwise.

## CDO

CDO keeps each object under the package version it was committed with. Open asks, Cambium upgrades an XMI copy in
memory, and the upgraded objects replace the old ones in the document's transaction. Save commits the upgrade;
Rollback, or Close with Discard, leaves the stored document as it was. The upgraded objects have new object IDs, so
references into them from other documents report [EDOC-303](../reference/errors.md#edoc-303). Offline mode doesn't
upgrade: such a document fails Open offline with [EDOC-109](../reference/errors.md#edoc-109) until it has been
upgraded online.

## EMFStore

EMFStore projects are upgraded on the server by the EMFStore fork's Cambium migration,
`org.eclipse.emf.emfstore.migration.cambium`. Install it on the server with the application's upgraders,
stop the server, start it once with `-Demfstore.migration=true`, which upgrades every stored project and stops, then
start it as usual. Elements keep their IDs, and each version's checksum is recomputed, so history and local copies
stay valid. [Run an EMFStore server](emfstore-server.md#upgrades) has the details and limits.

Install the migrator in the application too: EMFStore's client upgrades each local copy with it as its workspace
starts, so copies with uncommitted changes keep working against the upgraded server. Each copy is kept as it was in the
folder `before-upgrade` in the workspace.

**Test this with copies of real users' workspaces.** If one local copy can't be upgraded, EMFStore doesn't open the
workspace, and every EMFStore document fails with [EDOC-301](../reference/errors.md#edoc-301), which names the copy. That
copy stays as it was. The documents open again once the application has an upgrader that can handle it.

## Vellum

Vellum projects are upgraded on the server. The server gets a `CambiumMigrationStrategy` as a named
migration, and you run `upgrade <migration> <project>` with Vellum's admin console or CLI. The project is
re-baselined at the new version and records the new metamodel. From then on, clients at the new version open and
commit it as usual, and clients still at the old one are refused when they commit. A local copy from before the migration
is replaced when the new application opens it online. Changes in it that weren't committed are upgraded too, and can be
committed afterwards. **They can't be when they conflict with a commit from before the migration, or the new version has no
place for one of them:** Open then says why ([EDOC-206](../reference/errors.md#edoc-206))
and offers the copy read-only, and Save As... to a new project is the way to keep them.
[Run a Vellum server](vellum-server.md#migrating-projects-to-a-new-metamodel-version) has the steps.

Browser apps don't carry uncommitted changes across: such a copy opens read-only at its old version, so ask browser
users to commit first. See [Vellum in the browser](../browser/vellum.md#model-upgrades).

Before you migrate, the new application keeps no local copy of the project: it shows the upgraded copy only.
Save As... to a new project on the same server stores the upgraded copy there at the new version, which users can
edit right away.

## Rolling out a new metamodel version

1. Test the upgrade on copies of real documents: open them read-only in the new application and check the result.
2. For Vellum, ask users to commit their changes and close their documents before you migrate: afterwards, commits from
   the old application are refused, and changes that weren't committed can't always be carried across.
3. Upgrade the servers (EMFStore migration mode, Vellum `upgrade`).
4. Roll out the new application to every user who shares the documents.
5. Users upgrade XMI files and CDO documents as they open them.
