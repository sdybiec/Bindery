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
| Open | `engines.open(uri)` | Opens the browser's copy of a document, or its newest version if there is none. [EDOC-201](../reference/errors.md#edoc-201) if a package of the project isn't registered |
| Save | `document.save()` | Keeps the changes for the next Commit |
| Save As... | `document.saveAs(uri)` | Copies the document within the server, and shows the copy |
| Commit | `document.commit(message)` | Saves, then sends the project's changes as one version. [EDOC-703](../reference/errors.md#edoc-703) if the server has a newer one |
| Update | `document.update()` | Saves, then brings in newer versions. [EDOC-702](../reference/errors.md#edoc-702) if there are conflicts, and nothing changes |
| Sync | `document.sync(message)` | Update, then Commit |

The documents of a project share one copy of it, so they are saved, committed and updated together. When other open documents have unsaved changes, Save and Close with Discard ask first ([EDOC-407](../reference/errors.md#edoc-407)), through the `confirm` option.

## Work without a connection

Give the client a storage, and the browser keeps a copy of each project it opens, with the saved changes. They survive a reload, and documents open and save without a connection.

```ts
import { EmfStoreClient, IndexedDbStorage } from "emfstore-web-client";

const client = new EmfStoreClient({ url: "https://models.example.com:8443", storage: new IndexedDbStorage() });
if (navigator.onLine) {
  await client.logIn(user, password);
} else {
  client.workAs(user); // the user who logged in last, which the app remembers
}
for (const project of await emfstore.localCopies("models.example.com")) {
  console.log(project.name, project.hasPending ? "has changes to commit" : "");
}
```

- Your app needs a service worker so that its own files load without a connection. The fork's guide has an example.
- Commit, Update and Sync fail with [EDOC-601](../reference/errors.md#edoc-601) until there is a connection, and then with [EDOC-501](../reference/errors.md#edoc-501) until the user logs in.
- `open` shows the browser's copy, which may be behind the server: check `document.isOutOfDate`.
- One tab at a time can edit a project. In another, `open` asks through `confirm` whether to open the document read-only from the server ([EDOC-112](../reference/errors.md#edoc-112)).
- `emfstore.checkout(uri, { confirm })` replaces the browser's copy with the newest version. It asks first ([EDOC-103](../reference/errors.md#edoc-103)), because saved changes are lost.
- `emfstore.removeLocalCopy(uri, { confirm })` deletes the copy of a project, and asks first if changes would be lost. Nothing else deletes copies, so offer it on shared computers: copies aren't encrypted.
- If the project's model was upgraded meanwhile, the saved changes can't be committed, and the document becomes read-only ([EDOC-206](../reference/errors.md#edoc-206)). Save On... keeps them in an XMI file, for example, and `checkout` drops them. Ship the old and the new model for a while, or the copy doesn't open ([EDOC-201](../reference/errors.md#edoc-201)).
- Call `navigator.storage.persist()`, so that the browser doesn't delete the copies when the disk is nearly full.
- Browsers can delete what sites store. Safari does so after seven days without a visit, unless the app is on the home screen. Commit soon after the connection is back.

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

## Limits

- **Without a storage, changes that aren't committed are lost when the page closes or reloads,** saved or not. Ask `emfstore.hasPending()` whether there are any, and warn the user.
- **Browsers need HTTP/2 for more than five open projects,** counting all tabs. Without it, requests to the server wait without an error. EMFStore 2.15.0 and later offer it. If a web server is in front, turn it on there too; for nginx, `http2 on;`.
- Projects can't be created in the browser.
- Attachments aren't supported: New asks before it stores a model with attachment values ([EDOC-801](../reference/errors.md#edoc-801)).
- There is no version history, and [business keys](index.md#business-keys) aren't checked by Commit.
- A command that changed several elements isn't kept or dropped as a whole in a conflict, as it is on the desktop.

The full rules are in [05-browser.md](../../../docs/spec/05-browser.md), EMFStore engine.
