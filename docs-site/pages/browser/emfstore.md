# EMFStore in the browser

`EmfStoreDocumentEngine` from `@humanfactor/bindery-web-emfstore`, short ID `emfstore`, opens and edits the documents of EMFStore projects in the browser (WEB-08). Browser and desktop users work on the same projects: a commit from either reaches the other, and the server merges both the same way. Addresses are the desktop's.

## Prepare the server

The server needs the EMFStore fork's interface for web clients, which is off unless `emfstore.web.port` is set. If your app's pages come from another address than that port, list it in `emfstore.web.origins`. The fork's guide, [Web clients](https://github.com/sdybiec/org.eclipse.emf.emfstore.core/blob/master/docs/web-clients.md), covers both. Web users log in with their EMFStore accounts and have the same rights as on the desktop.

## Wire up the engine

Your app depends on `@humanfactor/bindery-web-emfstore` and on `emfstore-web-client`, the fork's browser client. Register your metamodel's packages first, as for [every engine](index.md#register-your-metamodel).

```ts
import { EDocumentEngines } from "@humanfactor/bindery-web";
import { type EmfStoreDocument, EmfStoreDocumentEngine } from "@humanfactor/bindery-web-emfstore";
import { EmfStoreClient } from "emfstore-web-client";

const client = new EmfStoreClient({ url: "https://models.example.com:8443" });
await client.logIn(user, password);

const engines = new EDocumentEngines();
const emfstore = new EmfStoreDocumentEngine({ client: () => client });
engines.register(emfstore);

const addresses = await emfstore.documents("emfstore://models.example.com/_projectId");
const document = (await engines.open(addresses[0], { confirm })) as EmfStoreDocument;
```

`client(server)` gets the host from the address, so an app with several servers can return the client of each. When a session ends, actions fail with [EDOC-501](../reference/errors.md#edoc-501): ask for the password, call `client.logIn` again and repeat the action.

## Actions

| Action | Call | Behavior |
| --- | --- | --- |
| New | `engines.create(uri, root)` | Adds the document and its folders to an existing project |
| Open | `engines.open(uri)` | Opens a document at its newest version. [EDOC-201](../reference/errors.md#edoc-201) if a package of the project isn't registered |
| Save | `document.save()` | Keeps the changes for the next Commit |
| Save As... | `document.saveAs(uri)` | Copies the document within the server, and shows the copy |
| Commit | `document.commit(message)` | Saves, then sends the project's changes as one version. [EDOC-703](../reference/errors.md#edoc-703) if the server has a newer one |
| Update | `document.update()` | Saves, then brings in newer versions. [EDOC-702](../reference/errors.md#edoc-702) if there are conflicts, and nothing changes |
| Sync | `document.sync(message)` | Update, then Commit |

The documents of a project share one copy of it, so they are saved, committed and updated together. When other open documents have unsaved changes, Save and Close with Discard ask first ([EDOC-407](../reference/errors.md#edoc-407)), through the `confirm` option.

## Newer versions and conflicts

`document.isOutOfDate` becomes true when another user commits, and listeners hear `serverChanged`. The model changes only with Update or Sync.

After [EDOC-702](../reference/errors.md#edoc-702), `document.conflicts()` lists the elements that both users changed, with `mine` and `theirs` for each feature:

```ts
try {
  await document.sync("Prices for 2027");
} catch (e) {
  if (!(e instanceof EDocumentException) || e.code !== "EDOC-702") throw e;
  const choices = new Map(document.conflicts().map((each) => [each.element, askUser(each)])); // KEEP_MINE or KEEP_THEIRS
  await document.resolve(choices);
  await document.commit("Prices for 2027");
}
```

If another user deleted an element, only theirs can be kept. If yet another version arrives with new conflicts while the user decides, `resolve` fails with [EDOC-702](../reference/errors.md#edoc-702) again for the new ones only.

## Work offline

Give the client a storage, and the engine keeps a copy of each project on the device. Documents opened before then open, and can be edited and saved, without a connection. Saved changes are there when the page is loaded again (WEB-09).

```ts
import { EmfStoreClient, IndexedDbStorage, ServerError } from "emfstore-web-client";

const client = new EmfStoreClient({ url: "https://models.example.com:8443", storage: new IndexedDbStorage() });
try {
  localStorage.setItem("user", await client.logIn(user, password));
} catch (e) {
  const known = localStorage.getItem("user");
  if (!(e instanceof ServerError) || e.status !== 0 || known === null) throw e;
  client.workAs(known); // no connection: chooses whose copies to show, and proves nothing
}
```

- **Open** shows the local copy, and doesn't bring it up to date. `document.isOutOfDate` soon says whether the server has more, and Update brings it in.
- **Commit, Update and Sync** need the server and fail with [EDOC-601](../reference/errors.md#edoc-601) without it. Nothing is sent by itself later. After `workAs`, the first of them fails with [EDOC-501](../reference/errors.md#edoc-501) until you call `logIn`.
- **Commit after a lost answer** never stores the same changes twice. If the user made more changes meanwhile it can fail with [EDOC-703](../reference/errors.md#edoc-703): run Sync.
- **Save** fails with [EDOC-401](../reference/errors.md#edoc-401) if the device has no space, and the changes stay unsaved. The engine option `onStorageError` is called when what came from the server couldn't be kept.
- **Two tabs:** one at a time has a project's copy. In another, Open asks through `confirm` ([EDOC-112](../reference/errors.md#edoc-112)) and then shows the document read-only, as the server has it.
- **Each user has their own copies.** They aren't encrypted, so think twice on shared computers, and remove them when the user signs out there.

Copies stay on the device until your app removes them:

```ts
for (const copy of await emfstore.localCopies("models.example.com")) {
  console.log(copy.name, copy.hasPending, copy.savedAt); // needs no connection
  await emfstore.removeLocalCopy(copy.uri, { confirm }); // asks only if changes would be lost
}
const fresh = await emfstore.checkout(uri, { confirm }); // replaces the copy with the server's newest version
```

Checkout is the way out when a copy can't be updated or opened any more. It drops the saved changes of every document in the project, after asking ([EDOC-103](../reference/errors.md#edoc-103)), and not before the server has answered. Close the project's documents first ([EDOC-105](../reference/errors.md#edoc-105)).

Your app still has to:

- Load its own pages without a connection, with a service worker, and use HTTPS. Browsers keep copies only for such pages and for `localhost`.
- Call `navigator.storage.persist()`. Otherwise the browser may delete copies when the disk is nearly full, and Safari does after seven days without a visit.
- Keep the older model registered for a while after you ship a new one. Without it, a copy with changes made with the old model doesn't open ([EDOC-201](../reference/errors.md#edoc-201)). Changes made before the server's model was upgraded can't be committed any more ([After a model upgrade](#after-a-model-upgrade)).

### After a model upgrade

An administrator can upgrade a project's model while changes wait in the browser. The server refuses those changes, and the browser can't upgrade them. Commit, Update and Sync then fail with [EDOC-206](../reference/errors.md#edoc-206), and the project's documents become read-only: `isReadOnly` and `isUpgradeNeeded` are true. Listeners hear `statesChanged`. Offer the user two ways out:

- **Keep the changes:** Save On... puts them in another document, such as an XMI file, at the older version.
- **Go on with the project:** close its documents and run Checkout, which drops the changes and loads the upgraded project.

Without waiting changes, Update loads the upgraded project by itself, if your app has the new model registered ([EDOC-201](../reference/errors.md#edoc-201) otherwise).

The browser showcase does all of this with the desktop showcase's EMFStore server ([Try the showcase](../getting-started/showcase.md#work-offline)). In [`examples/showcase-web`](../../../examples/showcase-web), `src/emfstore.ts` signs in and lists projects and local copies, and `src/sw.js` is the service worker.

## Limits

- **Without a storage, changes that aren't committed are lost when the page closes or reloads,** saved or not. Ask `emfstore.hasPending()` whether there are any, and warn the user.
- **Browsers need HTTP/2 for more than five open projects,** counting all tabs. Without it, requests to the server wait without an error. EMFStore 2.15.0 and later offer it. If a web server is in front, turn it on there too; for nginx, `http2 on;`.
- Projects can't be created in the browser.
- Attachments aren't supported: New asks before it stores a model with attachment values, and Save On... to another engine before it copies one without their content ([EDOC-801](../reference/errors.md#edoc-801)).
- There is no version history, and [business keys](index.md#business-keys) aren't checked by Commit.
- A command that changed several elements isn't kept or dropped as a whole in a conflict, as it is on the desktop.

The full rules are in [05-browser.md](../../../docs/spec/05-browser.md), EMFStore engine.
