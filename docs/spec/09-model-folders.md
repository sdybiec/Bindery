# Folders of documents

**Status: agreed; step 4 of 7 is built.** Folders, documents and the offer to add linked documents (DIR-01 to DIR-05) work on CDO and EMFStore: see [02-engines.md](02-engines.md), EMFStore engine and Linked documents. Vellum asks before leaving links out; its folders come in step 5. "What the prototypes found" and "Decisions", near the end, record what was tested and decided in December 2026.

A user who browses a CDO repository sees folders and documents. On Vellum the same user sees a flat list of projects, each opened as one document. Vellum can hold a tree of folders and models inside a project, and Bindery doesn't use it yet. EMFStore was the same until step 4.

This page makes finding, opening and linking documents the same on CDO, Vellum and EMFStore.

**In short:**

- A CDO repository, a Vellum project and an EMFStore project are the same thing to the user: a **project** that holds folders and documents.
- Every document has its own address, editor, undo history and unsaved changes.
- Links between documents of one project work.
- When a document that links to others is saved to a shared engine, Bindery offers to add them to the project too.
- Offline, the documents of a project share one local copy. Commit, Update and Sync act on the project, as in CDO's offline mode today.

In this page a *link* is a reference from an element of one document to an element of another, other than containment. *Project* includes a CDO repository.

## Requirements

| ID | Requirement |
| --- | --- |
| DIR-01 | Lists a project's documents in folders, with the same calls and the same form of address on every shared engine. |
| DIR-02 | Opens each document in a project by itself, with its own root, editing domain, undo history and unsaved changes. |
| DIR-03 | Keeps links between documents of one project, for every user. |
| DIR-04 | Says which other documents an action on the project includes, such as Commit on an offline engine. |
| DIR-05 | When a document is stored on a shared engine and links to documents outside its project, offers to add them to the project, and never drops or breaks a link without asking. |
| DIR-06 | Creates, renames, moves and deletes folders, and renames and moves documents. |

## What the user sees

The same everywhere:

| To do this | The user |
| --- | --- |
| Find a document | Picks a server or project, then folders, then the document |
| Make a new one | Chooses a folder and a name |
| Follow a link | Opens the other document from the element it points to |
| Save | Saves this document, and no other |
| Send to the server | Commits. Offline, this sends every saved change in the project |

What stays different, because the engines are:

| | CDO online | CDO offline, Vellum, EMFStore |
| --- | --- | --- |
| Save | Sends this document's changes at once | Writes them to the local copy |
| Commit | The same as Save | Sends every document's saved changes in the project as one version |
| Memory | Loads what is needed, for models that allow it | CDO's local copy the same; Vellum and EMFStore load the whole project |
| Access | CDO: none in Bindery | Vellum and EMFStore: per project, not per document or folder |

## What the engines have

Read in Vellum's `main` after 1.9.0, the EMFStore fork after 2.11.1 and CDO 4.28.

| | CDO | Vellum | EMFStore |
| --- | --- | --- | --- |
| Tree | The repository's resource tree | `DirectoryFacade` | `ProjectDirectories`, in the optional feature EMFStore Project Folders |
| How a document is held | A resource | A `Model` node that refers to the root element | An `Element` that contains the root element |
| Versioned and merged | Yes | Yes, like the rest of the project | Yes, like the rest of the project |
| Two users make the same name | Not checked | The tree offers a new name when it finds a clash. What a merge does wasn't found | `sync()` renames one to `name (2)`. Since 2.13.0 `update()` renames the user's own if it isn't committed yet |
| Bindery uses it | Yes | No. The client Bindery uses, `EmfWorkspace`, opens a project as one model and doesn't open one with folders | Yes |

### What happens to links today

Tested in December 2026, creating a document whose element links to an element in another XMI file:

| | Link to a file outside | Link between two models in one project |
| --- | --- | --- |
| CDO | Kept as the file's address on this user's computer. Nobody else can follow it | Works |
| EMFStore | The same | Works, after another checkout too |
| Vellum | Lost: the feature is empty afterward | Works if the project's metamodel refers to the other model's. If it doesn't, sharing the project fails |

None of the three said anything until step 3 was built. So the offer in DIR-05 belongs on all of them, not only on Vellum and EMFStore.

## Addresses (DIR-01)

```
cdo://<server>/<repository>/<folder>/.../<name>
vellum://<server>/<project>/<folder>/.../<name>
emfstore://<server>/<projectId>/<folder>/.../<name>
```

- **CDO** addresses don't change.
- **Vellum** addresses written today don't change either: `vellum://models.example.com/orders/orders` names the document `orders` at the top of the project `orders`.
- **EMFStore** puts the project's ID in the address, because two projects may have the same name and a project can be renamed. The user sees the project's name. New in a new project takes `emfstore://<server>/new/<project name>/<folder>/.../<name>`; `new/<name>` alone goes on working, and names both the project and the document. An unshared project is `local/<localId>/...`.
- **A project's own address,** without a path, names a container. Today's EMFStore document address is one of these. Open still accepts it if the project holds exactly one document, and the document then reports its full address. If the project holds several, Open fails with EDOC-102. Recent documents and applications' own saved addresses therefore go on working until a second document is added.
- **Renaming or moving** a document or a folder above it changes the address, as on CDO and in a file system. An old address then fails with EDOC-101.
- **Names** aren't empty, `.` or `..`, don't contain `/`, are unique in their folder, and are case-sensitive.

The namespace (SPI-01) has the same shape on each engine: `getChildren` of a project or folder returns folders and documents, and `isContainer` is true for servers, projects and folders. The roots stay as they are: repositories on CDO, servers on Vellum and EMFStore, since the CDO engine is told each repository by name. Listing a Vellum or EMFStore project reads its tree from the local copy if there is one, or else from the server.

**Projects made before this** hold one root and no tree. They are listed as a project with one document, named after the project. The first added document creates the tree and puts the old root in it, under that name.

## Documents (DIR-02)

- **Root resource.** Each document presents one root resource under its own address, holding its one root (SPI-04). On Vellum and EMFStore this is a view, as EMFStore's is today.
- **Editing domain, undo and unsaved changes** belong to one document. Closing with Discard drops that document's unsaved changes only.
- **Editing across a link.** An element reached through a link can be changed in place, as on CDO. The change belongs to the document it was made in, and is saved, undone or discarded with it. The other document shows it once it is saved, or once it is committed on CDO online.
- **New** creates missing folders on the way, as the CDO engine does. In a project that doesn't exist, Vellum and EMFStore create the project and share it, as today. A CDO repository must exist.
- **New in an existing project** adds the document to the local copy, and the next Commit sends it, as in CDO's offline mode. CDO online commits it at once.
- **Replacing** (EDOC-103) replaces that document only, never the whole project as on Vellum today.
- **Save As...** makes a copy at the new address, in the same project or another on the same server.
- **Different metamodels.** The documents of a project may have different ones. Each document's content type is its own (SPI-08).

## One local copy (DIR-04)

This is how CDO's offline mode works now, extended to Vellum and EMFStore:

| Action | Acts on |
| --- | --- |
| Save, Undo, Close, Discard | The document |
| Commit, Update, Sync, Share, Checkout | The project |

- **Commit and Sync** save the document, then send every saved change in the project as one version. Unsaved changes in other open documents aren't sent. The commit dialog names the other documents whose changes go too.
- **`EDocumentSynchronization` has `getPendingDocuments()`,** the addresses of the documents with changes that a Commit from this one would send, this one's unsaved changes included, so an application without the dialog can say the same.
- **Update** brings in changes to every document. Each open one hears `updating` and `updated`. A saved change that links to an element another document added and hasn't saved can't be sent alone, so Save asks to save both (decision 6). On EMFStore, Update and Sync ask to save the project's other open documents first (decision 7).
- **Out of date** shows on every open document of the project, because Update is the project's.
- **Conflicts** are the project's as well. The dialog groups them by document, including documents that aren't open.
- **History** (ON-06) lists the versions that changed the document, as on CDO, not every version of the project.

## Links (DIR-03)

- **Inside a project,** a link is stored by the element's ID. It survives renaming and moving either document.
- **Deleting a document that others link to** fails with EDOC-111 on every engine, naming the documents that hold the links (decision 4). Today only CDO does this, and only for two-way links, unless the repository keeps references whole; other one-way links break. On CDO, finding one-way links means searching the repository, so what that costs has to be measured.
- **Between projects or servers,** links aren't supported on any shared engine. DIR-05 asks about them.
- **On XMI,** links are file addresses, as now.

## Adding linked documents (DIR-05)

**When.** New, Save As..., Save On... and Share on CDO, Vellum and EMFStore, if the document links to one outside the target project. An ordinary Save, Commit or Sync also asks if the user has added such a link since.

**What it finds.** Bindery follows links from the document, then from each document found, until there are no more. It leaves out:

- metamodels and other content that is part of the installed application (`platform:/plugin`, registered packages)
- documents already in the target project

**What it asks.** EDOC-804, with the documents listed by name and where each would go:

> Orders links to 2 documents that aren't in this project: Customers and Products. Add them to keep the links?
>
> **Add Documents** · **Save Without Links** · **Cancel**

| Answer | Result |
| --- | --- |
| Add Documents | Stores copies of the listed documents, with their attachments, and points the links at the copies |
| Save Without Links | Stores this document only. The links are removed, never stored as an address on this computer |
| Cancel | Nothing is stored. The action fails with EDOC-804 |

**Rules for adding:**

- **All or nothing.** If one document can't be stored, none is, and the action fails with that document's error.
- **Where they go.** Documents keep their places relative to each other: `../shared/Products.library` beside a document in `/sales` goes to `/shared/Products`. One that would fall outside the project goes to the same folder as the main document. If a name is taken, the copy is called `Products (2)`. The file extension is dropped, unless the main document's own name ends with the same one.
- **The originals stay** as they were, and links between them still work. The copies are separate documents from then on. The question says so.
- **A listed document that can't be read,** such as a missing file or one with an unknown metamodel, is shown with the reason. Add Documents then adds the rest, and the links to that one are removed.
- **Unsaved changes.** If a linked document is open, its copy has what is on screen, as Save On... does.

**Without a user interface.** The caller passes an `EDocumentLinkHandler`. Without one, the ordinary warning handler gets EDOC-804, where Continue means Save Without Links. Without either, the action fails and nothing is stored, as with every warning. Scripts that today lose links silently will therefore stop with an error until they choose.

## Folder operations (DIR-06)

- **Create, rename, move and delete** work on Vellum, EMFStore and CDO. `getFolders()` returns null on XMI, whose folders belong to the operating system and the workspace.
- **Only empty folders** can be deleted. Documents are deleted with `EDocumentAdministration.delete` (ADM-02), which asks first.
- **On Vellum and EMFStore** a folder operation changes the local copy, and the next Commit sends it. On CDO online it is committed at once.
- **An open document** that is renamed or moved keeps its editor, reports its new address, and listeners hear `saved`, as after Save As....

## What it means for administration and replicas

- **Deleting** (ADM-02) the address of a document deletes that document, and needs permission to write. On Vellum and EMFStore that is a commit, so its past versions stay in the project's history. Deleting the address of a project deletes the whole project, and needs an administrator, as today.
- **Access** (ADM-03) belongs to the project. The access calls take the address of a project, or of any document in it. The UI must say that access covers the whole project. Neither Vellum nor EMFStore controls access per folder; Vellum has a proposal for it (ADR 0002).
- **Replicas** (REP-01) follow one document as now. On Vellum and EMFStore the replica holds the whole project in memory.

## The API

`EDocumentEngine` gains one method, with a default that returns null:

```java
/** @return the folders this engine stores documents in, or null if it offers no operations on them */
default EDocumentFolders getFolders() { return null; }
```

```java
/** Creates and changes the folders documents are stored in (DIR-06). */
public interface EDocumentFolders {

    /** Creates a folder, and any missing above it. */
    void create(URI folder, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** Renames or moves a document or folder within its project. */
    void move(URI from, URI to, Map<String, ?> options, Monitor monitor) throws EDocumentException;

    /** Deletes an empty folder. */
    void delete(URI folder, Map<String, ?> options, Monitor monitor) throws EDocumentException;
}

/** Decides what happens to documents that a stored document links to (DIR-05). */
@FunctionalInterface
public interface EDocumentLinkHandler {

    /** Option: the handler to ask. */
    String OPTION_LINK_HANDLER = "com.humanfactor.emf.bindery.core.linkHandler";

    enum Decision { ADD, LEAVE_OUT, CANCEL }

    Decision handle(EDocumentDiagnostic question, List<LinkedDocument> documents);

    /** A linked document, where its copy would go, and why it can't be added, or null if it can. */
    record LinkedDocument(URI source, URI target, String problem) {
        boolean canBeAdded();
    }
}
```

The offer is written once, in the core (`EDocumentLinks`), for all three engines. An engine only says what its project holds and stores several documents in one step. `EDocumentEngine` also gained `getStoredAttachments(uri)` and `getDocumentUri(uri)`, with defaults, so that a file can be copied with its content and a partition recognized as part of its document.

## Errors

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-804 | Linked documents | Warning | Shared | {uri} links to {count} {count:document/documents} outside {target}. | Add them, save without the links, or cancel |
| EDOC-407 | Other unsaved changes | Warning | EMFStore | {documents} {count:has/have} unsaved changes that must be {action} too. | Agree, or cancel |

EDOC-803 is retired and is not reused. A folder that isn't empty, or a move out of the project, is EDOC-102 or EDOC-111 with a `{detail}`; which one is for the pull request that builds folder operations to settle.

## What Vellum and EMFStore need

**Vellum,** in its EMF client:

1. Open a project with folders in the workspace Bindery uses: keep, resume, offline open, share, commit and conflicts, with one resource for each model. `ResourcePerModelMapper` already maps a project that way, but only for whole-project conversion.
2. Accept several metamodels in one project. *Vellum 1.13.0 has this:* `EmfWorkspace.withSeveralModels(EPackage...)` takes the metamodels beside the one the project records. Each must be in the server's metamodel catalogue before the first commit that uses it, every application that opens the project needs all of them, and a project with elements of several can't be upgraded yet. Bindery doesn't use it yet.
3. Tell apart classes of the same name in different metamodels. *Vellum 1.13.0 has this:* it stores a class of any metamodel but the recorded one as `<nsURI>#<name>`, so two documents of unrelated metamodels that both have a `Library` can be in one project.
4. Say what a merge does when two users give the same name.

**EMFStore,** in the fork:

1. **Upgrade documents in folders** (SPI-05). Released in 2.11.2. Up to 2.11.1 the migrator upgraded only a project's top elements, and a filed document is inside an `Element`. The server then refused the whole migration, so no project on it was upgraded. A server with filed documents therefore needs 2.11.2 or later.
2. **A public way to send or drop some of the changes:** `commitOperations` and `undoOperations`, in 2.12.0. The prototype replaced the list of changes through internal classes.
3. **Links to files.** EMFStore moved a linked element's whole model into the project, even out of a file open in another editor. 2.12.0 can leave it where it is.
4. Rename clashes after `update()` as well as `sync()`. Released in 2.13.0, for an entry the user hasn't committed yet. Two committed entries of one name keep it until the next `sync()`, and Bindery shows different names meanwhile.

Bindery uses the bundle `org.eclipse.emf.emfstore.client.directory`.

**CDO** needs nothing on its server.

**Older versions of Bindery** can't open a Vellum project once it has folders, and on EMFStore would show the folder tree as if it were the model. All users of a project have to update before a second document is added to it. The browser's EMFStore engine shows folders (WEB-08). Its Vellum engine needs the same work, and until then must refuse such a project with a clear message.

## What the prototypes found

`VellumFoldersPrototypeTest` and `EmfStoreFoldersPrototypeTest`, in the engines' tests, hold the findings on unsaved changes, and on links and moves in EMFStore's folders. The rest was tried with tests that weren't kept, or read in the code where it says so.

1. **Unsaved changes per document work,** so Save covers one document (decision 1). With edits to two documents made by turns, either document's changes can be sent, or discarded, without the other's. On Vellum, a kept copy with both documents' changes was also reopened with only one's.
   - **Vellum** sends one document's changes while the other keeps showing its own.
   - **EMFStore** compares the whole model with the server's checksum after a commit, so the other documents' unsaved changes have to be undone and applied again around it. Elements that were added and not saved are different objects afterward. Editors and undo histories that hold them have to be told, or EMFStore changed so that it isn't needed.
   - **On both,** a change that links to an element another document added and hasn't saved can't be sent alone. Vellum refuses it, and EMFStore's checksum check fails. See decision 6.
2. **Several metamodels didn't work on Vellum before 1.13.0** (What Vellum and EMFStore need). With 1.13.0 this wasn't tried again. Before it, sharing failed when the project's metamodel doesn't lead to the other. From reading: the server recorded one metamodel for a project, and elements carried only a simple class name. Upgrading one of several couldn't be tried.
3. **EMFStore's folders work, across an upgrade only since 2.11.2.** Filed documents keep their element IDs and links, one user's move merges with another's edit, and two metamodels in one project work. Up to EMFStore 2.11.1, a server with one filed document of an older metamodel can't be upgraded at all; 2.11.2 fixes that (What Vellum and EMFStore need). How history shows a filed document wasn't tried.
4. **CDO keeps no file addresses.** Two documents that link to each other, copied together, link to each other inside the repository, and another user can follow both links. This was the copying only, not the offer.
5. **Loading the whole project is affordable for medium models.** Best of three or four checkouts from a server on the same machine, with small elements:

   | Project | Vellum | EMFStore |
   | --- | --- | --- |
   | 1 document, 5,000 elements | 117 ms, 2 MB | 40 ms |
   | 10 documents, 50,000 elements | 312 ms, 24 MB | 156 ms |

   Larger projects, a real network and EMFStore's memory weren't measured.

## Contract tests

Two abstract test classes hold the rules, `FoldersContract` and `LinkedDocumentsContract`, and each engine adds small subclasses. They run on CDO online and offline and on EMFStore; the offer's also on Vellum. The test for Move comes with folder operations, in step 6.

| Test | What must hold |
| --- | --- |
| Lists folders | The same tree gives the same answers from `getChildren`, `isContainer` and `exists` |
| Opens by path | Two documents of one project open side by side, each with its own root and undo |
| Old addresses | Addresses written before this page open the same document |
| Save is one document's | Saving or discarding one leaves the other's unsaved changes |
| Link inside a project | Another user opens the first document and reaches the element in the second |
| Move | A link still works after either document is moved |
| Offer: add | Every linked document is stored, with attachments, and the links point to the copies |
| Offer: without | The document is stored, and no address outside the project is left in it |
| Offer: cancel, or no handler | EDOC-804, and the server is unchanged |
| Circular links | Two documents that link to each other are each added once |
| One can't be stored | None is |
| Commit names the others | `getPendingDocuments()` lists exactly the documents that are sent |

## Order of work

1. Agree this page.
2. Run the prototypes, and correct this page where they disagree with it. Done.
3. Build the offer (DIR-05) for CDO, where folders already work. In the same step Vellum and EMFStore stop losing or breaking links silently: until they have folders, they ask EDOC-804 without Add Documents. Done.
4. Build folders, documents and the offer on EMFStore, on the fork's 2.12.0. Done.
5. Make Vellum's changes and release them, then build the same on Vellum.
6. Add folder operations (DIR-06) and the grouped commit and conflict dialogs.
7. Bring the browser packages in line. Done for EMFStore (05-browser.md, EMFStore engine).

Each step moves its requirements into 02-engines.md with a capability matrix row.

## Decisions

Settled in December 2026:

1. **Save covers one document** on Vellum and EMFStore, as on CDO. The prototypes showed that it can. The fallback was to save and discard every open document of the project together.
2. **A new document in an existing project reaches the server with the next Commit,** as in CDO's offline mode. Sending it at once would also send the user's other saved changes in that project.
3. **A linked document that was added before is added again,** as a second copy, `Products (2)`. Recording where each copy came from, to link to the one already there, was the alternative. It needs a place to keep the origin on every engine.
4. **Deleting a document that others link to fails** with EDOC-111, naming them. Deleting it and clearing the links would change documents the user didn't name.
5. **Folder operations come later,** in step 6. New already creates folders.
6. **Saving a document that links to something another document hasn't saved asks to save both** (EDOC-407), or cancels. The user adds a product to Products, links to it from Orders, and saves only Orders: the link has no target on the server until Products is saved too. Refusing, or saving Orders and holding back its Commit, were the alternatives.
7. **On EMFStore, Update, Sync and Share ask to save the project's other open documents first** (EDOC-407), or cancel, because its merge can't tell their unsaved changes from saved ones. Nothing is merged or sent without the user's agreement, and a Sync then sends those changes too. Saving them silently, or a merge in two stages, were the alternatives.
