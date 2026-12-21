# Icon set

Bindery draws only the icons Eclipse lacks. New, Open, Save, Save As..., and Close use the Eclipse platform's shared images, so generated editors look native.

Every Bindery icon is drawn as SVG and exported at 16 px and 32 px (for high-resolution screens), with light and dark theme variants. State overlays are 7 × 8 px and sit in the standard Eclipse decorator corners. The product mark and the 16 px icon already exist in [docs/brand](../brand/USAGE.md). Icons follow the brand's colors and its one-orange-element rule.

The drawings are in `docs/brand/icons` (`<name>.svg` and `<name>-dark.svg`), written with the PNGs by `tools/brand/export_icons.mjs`. A bundle ships them in its `icons` folder as `<name>.png` and `<name>@2x.png`, with the dark variants in `icons/dark`. `EDocumentImages` in `com.humanfactor.emf.bindery.ui` gives them to code; it uses the dark variants when the list background is dark. An engine's UI bundle contributes its engine icon, and the document overlays only its engine can tell, in the `com.humanfactor.emf.bindery.ui.engines` extension point: an `engine` element with the engine's short ID, the icon's 16 px PNG (the `@2x` file and the `dark` folder beside it are found by name), and an `EDocumentOverlayProvider`. Code can register both with `EDocumentImages` instead. Engines without an icon show the product mark. The drawings are written by `tools/brand/export_icons.mjs`, which puts each PNG in the bundle that ships it.

## Engine icons

Shown in the Save On... and Open From... dialogs, the namespace browser, and editor tabs. A generated editor's tab shows its document's engine icon with the document overlays below, through `EDocumentEditorSupport.setTitleImageListener`, and redraws it when they change.

| Icon | Bundle |
| --- | --- |
| Bindery product mark | `com.humanfactor.emf.bindery.ui` |
| XMI engine | `com.humanfactor.emf.bindery.ui` |
| Vellum engine | `com.humanfactor.emf.bindery.engine.vellum.ui` |
| EMFStore engine (not drawn yet: EMFStore documents show the product mark until it is) | `com.humanfactor.emf.bindery.engine.emfstore.ui` |
| CDO engine | `com.humanfactor.emf.bindery.engine.cdo.ui` |

## Action icons

| Action | Engines | Bundle |
| --- | --- | --- |
| Save On... | All | `com.humanfactor.emf.bindery.ui` |
| Open From... | All | `com.humanfactor.emf.bindery.ui` |
| Checkout | Offline | Each offline engine's UI bundle |
| Share | Offline | Each offline engine's UI bundle |
| Commit | Offline, CDO | Each engine's UI bundle |
| Update | Offline | Each offline engine's UI bundle |
| Sync | Offline | Each offline engine's UI bundle |
| Rollback | CDO | `com.humanfactor.emf.bindery.engine.cdo.ui` |

The offline engines share one drawing per action, so Commit looks the same on Vellum and EMFStore, and CDO's Commit uses it too. Checkout draws the server's store and an arrow bringing a model down beside a local page; Share the same page with the arrow going up. The Vellum and EMFStore UI bundles ship both with their Checkout and Share commands, which they place in no menu (02-engines.md, Vellum engine, Checkout and Share; EMFStore engine, Commands). Save On... draws an arrow carrying the document down into a store, and Open From... one bringing it up out of a store.

## State overlays

| Overlay | Meaning | Engines | Corner |
| --- | --- | --- | --- |
| Unsaved | The document has changes not yet saved | All | Top left |
| Read-only | The document can't be saved in place | All | Bottom left |
| Upgrade needed | The document as stored uses an older metamodel version than the upgraded model open in memory (`EDocument.isUpgradeNeeded()`, SPI-05) | All | Top right |
| Checked out | A local copy exists in the workspace | Offline | Bottom right |
| Pending commit | Saved locally, not yet committed | Offline | Bottom right |
| Out of date | The server has newer changes | Offline | Top right |
| Conflict | Update found conflicts to resolve | Offline | Top right |
| Locked by you | You hold a lock | CDO | Bottom right |
| Locked by someone else | Another user holds a lock | CDO | Bottom right |

When two overlays compete for a corner, Conflict outranks Out of date, which outranks Upgrade needed, Pending commit outranks Checked out, and Locked by someone else outranks Locked by you, because it is the lock that refuses a commit (EDOC-704). Locked by you is a key and Locked by someone else a padlock in the thread color, so neither reads as Read-only's ink padlock.

`EDocumentImages.decorate(ImageDescriptor, EDocument)` adds Unsaved, Read-only and Upgrade needed, then the overlays the engine's `EDocumentOverlayProvider` gives. The provider answers from what the document already knows, without asking its server, since it is called whenever the image is drawn. The CDO engine's answers from the locks CDO reported to the document since it opened (`CdoDocument.isLockedByYou()` and `isLockedByOthers()`), through the lock notifications each view has on; "you" is the document's session, so a lock the application took through CDO in that session. When CDO reports a lock taken or released, the document's listeners hear `locksChanged` (SPI-11), and a generated editor redraws its tab image. The Vellum engine's gives Pending commit while the local copy holds operations the server hasn't received, saved or not (`VellumDocument.isCommitNeeded()`), and Conflict from an Update or Sync that failed with EDOC-702 until the conflicts are resolved or another Commit, Update or Sync clears them (`hasConflicts()`). It gives Out of date while the server has announced a version the local copy isn't based on (`isOutOfDate()`, 02-engines.md, Vellum engine, Change notification); the document's listeners hear `serverChanged` (SPI-11) as it becomes so, and a generated editor redraws its tab image. It doesn't give Checked out, since every open Vellum document has a local copy. The EMFStore engine's, in `com.humanfactor.emf.bindery.engine.emfstore.ui`, gives the same three: Pending commit while the local copy holds operations the server hasn't received, saved or not (`EmfStoreDocument.isCommitNeeded()`), Out of date once polling found a newer version on the server or the server refused a Commit for it (`isOutOfDate()`, 02-engines.md, EMFStore engine, Change notification), and Conflict from an Update or Sync that failed with EDOC-702 until the conflicts are resolved or a Commit, Update or Sync succeeds (`hasConflicts()`); nor does it give Checked out. The CDO engine's offline mode (02-engines.md, CDO engine, Offline mode) is offline too: for an offline document the CDO provider gives Pending commit while the local copy holds changes the server hasn't received, saved or not (`CdoDocument.isCommitNeeded()`), Out of date while the server has a commit the local copy hasn't taken (`isOutOfDate()`, which is never true online), and Conflict while `hasConflicts()`, and no lock overlays, since an offline document has no locks. An online CDO document gets only the lock overlays: its uncommitted changes are its unsaved ones, so Pending commit would only repeat Unsaved and hide Locked by you.

## Element overlays

Shared engines report each element's state (SH-08); editors mark tree and table items with these overlays. Clean elements have none.

| Overlay | State | Meaning | Corner |
| --- | --- | --- | --- |
| New | `NEW` | Added since the last commit | Top left |
| Changed | `CHANGED` | Changed since the last commit | Top left |
| Conflict | `CONFLICT` | Update left a conflict to resolve | Top right |
| Not loaded | `NOT_LOADED` | Not yet fetched from the server | Bottom left |

The New and Changed overlays share the Unsaved drawing's corner because an element is either new or changed. Conflict uses the document Conflict drawing.

A generated editor draws them through `EDocumentEditorSupport.decorate(adapterFactory)`, which wraps the editor's adapter factory so every tree, table and property item's image gains its element's overlay; the editor's viewers use the wrapped factory. A state can change with no change to the element, such as when Save or Commit makes every element clean, Rollback discards changes, or another user's update arrives, so the editor redraws the items it marked after each command, Save, Commit, update and change of save-needed state. Engines that report no states, such as XMI, keep the item images as they are.
