# Options

Every EDocument action takes a map of options, `Map<String, ?>`, keyed by the string constants below. An option an
engine doesn't know is ignored, so the same map can go to any engine. Browser apps pass an options object instead
([Browser options](#browser-options)).

Engine settings that apply to every call, such as the EMFStore poll interval or the local workspace folders, are
methods on the engines rather than options; see [Configure the engines](../operate/configuration.md#engine-settings).

## Core options

Defined in `com.humanfactor.emf.bindery.core`, read by every engine where they apply.

| Constant | Actions | Value | Default | What it does |
| --- | --- | --- | --- | --- |
| `EDocument.OPTION_WARNING_HANDLER` | Every action | `EDocumentWarningHandler` | None: every warning cancels the action | Answers warnings partway through an action, such as EDOC-103 or EDOC-202, with Continue or Cancel |
| `EDocumentLinkHandler.OPTION_LINK_HANDLER` | New, Save, Save As..., Save On..., Share, Commit, Sync (shared engines) | `EDocumentLinkHandler` | None: the warning handler is asked instead | Decides what happens to documents outside the project that the document links to: add copies of them (CDO), leave the links out, or cancel (EDOC-804, DIR-05) |
| `EDocument.OPTION_RECOVERY_FOLDER` | New, Open (CDO) | `File` | None: unsaved edits are only in memory. The Eclipse UI passes a folder in the workspace | Keeps unsaved edits in this folder, unencrypted, so that Open can restore them after a crash. See [After a crash](../guides/cdo.md#after-a-crash) |
| `EDocumentRecoveryHandler.OPTION_RECOVERY_HANDLER` | Open (CDO) | `EDocumentRecoveryHandler` | None: the warning handler is asked instead, and Continue restores | Decides what happens to unsaved edits that a crash left: restore, discard or cancel (EDOC-409) |
| `EDocument.OPTION_CHANGE_THREAD` | New, Open (CDO) | `EDocumentChangeThread` | None: a thread of CDO's own. The generated editors pass the display's | Other users' changes come into the document on this thread. See [Changes and the user interface](../guides/cdo.md#changes-and-the-user-interface) |
| `EDocument.OPTION_READ_ONLY` | Open | `Boolean` | Not read-only | `TRUE` opens the document read-only: Save fails with EDOC-402. A document that needs an upgrade opens upgraded in memory without asking (SPI-05) |
| `EDocument.OPTION_CREDENTIAL_PROVIDER` | New, Open, Save On... (shared engines) | `EDocumentCredentialProvider` | None: a server that asks for a sign-in fails with EDOC-501 | Asked for a user name and secret when the server needs a sign-in or a session expired (SH-07) |
| `EDocument.OPTION_ADAPTER_FACTORY_PROVIDER` | New, Open | `AdapterFactoryProvider` | EMF's global registry of item providers | The adapter factory the editing domain uses (SPI-06) |
| `EDocument.OPTION_EDITING_DOMAIN_FACTORY` | New, Open | `EDocumentEditingDomainFactory` | The engine's own `AdapterFactoryEditingDomain` | Creates the editing domain, and optionally its command stack (SPI-06) |
| `EDocument.OPTION_BRANCH` | New, Open (CDO), Open, Checkout (Vellum) | `String`, a branch path such as `MAIN/release` on CDO, a name on Vellum | `MAIN` on CDO, `trunk` on Vellum | Opens the document on that branch (ON-06). A branch the repository doesn't have fails with EDOC-106. Engines without branches ignore it; CDO offline mode fails with EDOC-109 for any branch but `MAIN` |
| `EDocument.OPTION_COMMIT_COMMENT` | Save, Commit (CDO); Commit, Sync (Vellum, EMFStore) | `String` | CDO: no comment. Vellum and EMFStore: the comment given to Open, else "Committed by Bindery" | The comment the commit records, which `EDocumentCommit.comment()` returns (ON-06) |
| `EDocument.OPTION_SYNC_TIMEOUT` | Sync, Open (Vellum, EMFStore, CDO offline) | `Duration` | The one given to Open, else 30 seconds | How long Sync waits while other users are syncing or commit first (OFF-01). Then it fails with EDOC-707 or EDOC-703. `Duration.ZERO` tries once |
| `EDocumentAttachments.OPTION_CONTENT_SOURCE` | New | `EDocumentAttachments` | None | Holds the content of the attachment values in the new document's model; New stores it with the document (FS-04). Save On... sets it to the original document's attachments |
| `EDocumentReplicas.OPTION_FOLDER` | Opening a replica (Vellum, EMFStore) | `File` | None: the model is only in memory | The folder one replica keeps its model in, unencrypted, to start again without loading everything (REP-05). It fails with EDOC-308 if it can't be used |
| `EDocumentReplicas.OPTION_UPDATE_DELAY` | Opening a replica (Vellum, EMFStore) | `Duration` | 1 second | How long a replica waits for more commits after hearing of one, so that several cause one update (REP-03) |
| `EDocumentKeyPolicies.OPTION_KEY_SETTINGS` | New, Open (Vellum, EMFStore, CDO) | `Function<EReference, EDocumentKeySettings>` | None | Makes a reference's key policy stricter, or gives keys to one that has none (SH-10). Its string value is `com.humanfactor.emf.bindery.keys.keySettings` |

The string values of the constants in the core bundle all start with `com.humanfactor.emf.bindery.core.`, for example
`com.humanfactor.emf.bindery.core.readOnly`.

## XMI engine options

Defined on `XmiDocumentEngine`.

| Constant | Actions | Value | Default | What it does |
| --- | --- | --- | --- | --- |
| `OPTION_PARTITIONED` | New, Save As..., Save On... | `Boolean` | `TRUE`: a content type with partition boundaries is written partitioned | `FALSE` writes one XMI file even when the content type has boundaries (FS-03). Save As... of a partitioned document then loads every partition, so it needs memory for the whole model |
| `OPTION_INLINE_ATTACHMENTS` | Save As..., Save On... to XMI | `Boolean` | `FALSE`: attachments are written as references | `TRUE` writes each attachment value in the `data:` form, with its content, for one self-contained file (FS-04, Export). Applies only when the result is one XMI file; the content is written in memory |
| `OPTION_EVICTION_BUDGET` | New, Open of a partitioned document | `Integer` | `0`: nothing is unloaded | The number of partitions Tessera keeps in memory (FS-03, Eviction). Partitions with unsaved changes stay until Save. Ignored for a document that is one file |
| `OPTION_UNDO_PARTITIONS` | New, Open, with `OPTION_EVICTION_BUDGET` | `Integer` | The eviction budget | The most partitions the undo history keeps in memory. Past it, the oldest commands leave the history and execution listeners hear `historyShortened` |

## Vellum engine options

Defined on `VellumDocumentEngine`. Each overrides the engine's setting of the same name for one call.

| Constant | Actions | Value | Default | What it does |
| --- | --- | --- | --- | --- |
| `OPTION_CHECKOUT_ON_OPEN` | Open | `Boolean` | `true`, or `setCheckoutOnOpen` | With `false`, Open of a model with no local copy fails with EDOC-108, and `checkout` checks it out |
| `OPTION_SHARE_ON_NEW` | New | `Boolean` | `true`, or `setShareOnNew` | With `false`, New makes a project in the local workspace only, until `VellumDocument.share` |

## EMFStore engine options

Defined on `EmfStoreDocumentEngine`. Each overrides the engine's setting of the same name for one call.

| Constant | Actions | Value | Default | What it does |
| --- | --- | --- | --- | --- |
| `OPTION_CHECKOUT_ON_OPEN` | Open | `Boolean` | `true`, or `setCheckoutOnOpen` | With `false`, Open of a project with no local copy fails with EDOC-108, and `checkout` checks it out |
| `OPTION_SHARE_ON_NEW` | New, Save As... | `Boolean` | `true`, or `setShareOnNew` | With `false`, New makes a project in the local workspace only, until `EmfStoreDocument.share` |

## CDO engine options

Defined on `CdoDocumentEngine`.

| Constant | Actions | Value | Default | What it does |
| --- | --- | --- | --- | --- |
| `OPTION_OFFLINE` | New, Open | `Boolean` | `false`: online | `true` opens the document in offline mode, on a local copy of its repository. Needs the fragment `com.humanfactor.emf.bindery.engine.cdo.offline`; without it, fails with EDOC-109 |
| `OPTION_CHECKOUT_ON_OPEN` | Open, offline mode | `Boolean` | `true` | With `false`, Open of a repository with no local copy fails with EDOC-108, and `checkout` checks it out |

## Browser options

The browser packages take options objects. Their fields mirror the desktop options above.

### `EDocumentOptions` (`@humanfactor/bindery-web`)

Options every action takes, in every browser engine.

| Field | Actions | Type | Default | What it does |
| --- | --- | --- | --- | --- |
| `confirm` | Every action | `(diagnostic) => Promise<boolean>` | None: the action doesn't go ahead and fails with the warning's code | Asks the user whether to go ahead despite a warning, such as EDOC-103 |
| `readOnly` | Open | `boolean` | Not read-only | Opens the document read-only: Save fails with EDOC-402 |
| `contentSource` | New | `EDocumentAttachments` | None | Holds the content of the attachment values in the new model (FS-04). Save On... sets it to the original's |
| `evictionBudget` | Open of a partitioned XMI document | `number` | `0`: the document is loaded whole | How many partitions to keep in memory; Open then loads only the root partition |
| `branch` | New, Open, Checkout on an engine with branches | `string` | The engine's: `trunk` on Vellum | The branch the document is on, as the desktop's `OPTION_BRANCH` (ON-06) |

### `XmiDocumentEngineOptions` (`@humanfactor/bindery-web`)

Given to the `XmiDocumentEngine` constructor.

| Field | Type | Default | What it does |
| --- | --- | --- | --- |
| `opfsRoot` | `() => Promise<FileSystemDirectoryHandle>` | The origin's own Origin Private File System | The root for `opfs:` addresses |
| `fetch` | `typeof fetch` | The global `fetch` | The fetch function for `http:` and `https:` |
| `headers` | Headers, or a function returning them | None | Sent with every `http(s)` request, such as an `Authorization` header |
| `memory` | `URIHandler` | One of the engine's own | The store for `mem:`, so several engines can share one |

### `VellumDocumentEngineOptions` (`@humanfactor/bindery-web-vellum`)

Given to the browser `VellumDocumentEngine`. `workspace` and `metamodel` are required.

| Field | Type | Default | What it does |
| --- | --- | --- | --- |
| `workspace(server, project, branch)` | Function | Required | Returns a new, unopened `@emf-vellum/client` workspace for a project's branch |
| `metamodel(server, project)` | Function | Required | Returns the metamodel namespace URI the server records for a project, or null (EDOC-201) |
| `policy` | `string` | `AbortOnHardConflict` | The merge policy Update and Sync use |
| `watch(server, project, onVersion)` | Function | None: no Out of date notices | Watches a project's version events |
| `branch` | `string` | `trunk` | The branch documents open on, unless `branch` in the options of one says another |
| `branchCopies` | `VellumBranchCopies` | None: `branches` is undefined | Where the engine records each branch's local copy (ON-06) |
| `blobs(server)` | Function | None: attachment values travel without their content | The server's blob store (SH-05) |
| `content(server, project, branch)` | Function | In memory: content saved but not committed is lost when the page goes | Where attachment content waits on the device |
| `checkoutOnOpen` | `boolean` | `true` | As the desktop's `OPTION_CHECKOUT_ON_OPEN` |
| `shareOnNew` | `boolean` | `true` | As the desktop's `OPTION_SHARE_ON_NEW` |
| `keySettings` | `EDocumentKeySettingsProvider` | None | As the desktop's `EDocumentKeyPolicies.OPTION_KEY_SETTINGS`: makes a reference's key policy stricter, or gives keys to one that has none (SH-10) |
| `localMetamodels` | `VellumLocalMetamodels` | In memory: a local-only project reopens only until the page reloads | Where the metamodel of each local-only project is kept |

`VellumOptions` extends `EDocumentOptions` with `checkoutOnOpen`, `shareOnNew` and `keySettings`, to set any of them for one Open or New.

### `EmfStoreDocumentEngineOptions` (`@humanfactor/bindery-web-emfstore`)

Given to the browser `EmfStoreDocumentEngine`.

| Field | Type | Default | What it does |
| --- | --- | --- | --- |
| `client(server)` | Function | Required | Returns the `EmfStoreClient` of a server, with a user logged in. `server` is the host in the document's address |
