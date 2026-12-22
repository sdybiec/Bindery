# @humanfactor/bindery-web-vellum

Bindery's Vellum engine for browser apps: the EDocument API of
[`@humanfactor/bindery-web`](https://www.npmjs.com/package/@humanfactor/bindery-web) over a Vellum workspace, through
`@emf-vellum/sapwood`, Vellum's Sapwood binding. Documents are local copies of projects on a Vellum server, kept in the
browser, with Commit, Update and Sync, out-of-date notices, element states, element-by-element conflict resolution
and version history.

```ts
import { EDocumentEngines } from "@humanfactor/bindery-web";
import { VellumDocumentEngine } from "@humanfactor/bindery-web-vellum";

const engines = new EDocumentEngines();
engines.register(new VellumDocumentEngine({ workspace, metamodel }));
const document = await engines.open("vellum://models.example.com/orders/orders");
```

The app builds each project's workspace with `@emf-vellum/client`. The engine, its options and its actions are
specified in [05-browser.md](https://github.com/sdybiec/Bindery/blob/main/docs/spec/05-browser.md), Vellum engine.
Licensed under the [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl-2.0/).
