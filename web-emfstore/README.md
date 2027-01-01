# @humanfactor/bindery-web-emfstore

Bindery's EMFStore engine for browser apps: the EDocument API of
[`@humanfactor/bindery-web`](https://www.npmjs.com/package/@humanfactor/bindery-web) over the projects of an EMFStore
server, through the browser client of the [EMFStore fork](https://github.com/sdybiec/org.eclipse.emf.emfstore.core).
Browser and desktop users edit the same documents, with Commit, Update and Sync, out-of-date notices, element states
and element-by-element conflict resolution.

```ts
import { EDocumentEngines } from "@humanfactor/bindery-web";
import { EmfStoreDocumentEngine } from "@humanfactor/bindery-web-emfstore";
import { EmfStoreClient } from "emfstore-web-client";

const client = new EmfStoreClient({ url: "https://models.example.com:8443" });
await client.logIn(user, password);
const engines = new EDocumentEngines();
engines.register(new EmfStoreDocumentEngine({ client: () => client }));
const document = await engines.open("emfstore://models.example.com/_projectId/sales/Orders");
```

Give the client a `storage`, such as `new IndexedDbStorage()`, to keep local copies on the device: documents then open and
save without a connection, and saved changes outlive the page.

The engine and its actions are specified in
[05-browser.md](https://github.com/sdybiec/Bindery/blob/main/docs/spec/05-browser.md), EMFStore engine.
Licensed under the [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl-2.0/).
