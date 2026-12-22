# @humanfactor/bindery-web

Bindery for browser apps and Node.js: the EDocument API over [Sapwood](https://github.com/sdybiec/Sapwood), EMF for
TypeScript, with an XMI engine that keeps documents as files, the EDOC error catalog with its localizable messages,
and the Bindery icons as SVG.

```ts
import { EDocumentEngines, XmiDocumentEngine } from "@humanfactor/bindery-web";

const engines = new EDocumentEngines();
engines.register(new XmiDocumentEngine());
const document = await engines.open("opfs:/City.library");
```

The icons are at `@humanfactor/bindery-web/icons/<name>.svg`. It needs Sapwood's `@emf-sapwood/core`, `xmi`, `edit`
and `storage`, at the version its `package.json` names or a compatible one, and runs in browsers and in Node.js 22.18
or later. For Vellum documents, add [`@humanfactor/bindery-web-vellum`](https://www.npmjs.com/package/@humanfactor/bindery-web-vellum).

The API is specified in [05-browser.md](https://github.com/sdybiec/Bindery/blob/main/docs/spec/05-browser.md).
Licensed under the [Eclipse Public License 2.0](https://www.eclipse.org/legal/epl-2.0/).
