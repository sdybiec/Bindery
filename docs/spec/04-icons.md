# Icon set

Bindery draws only the icons Eclipse lacks. New, Open, Save, Save As..., and Close use the Eclipse platform's shared images, so generated editors look native.

Every Bindery icon is drawn as SVG and exported at 16 px and 32 px (for high-resolution screens), with light and dark theme variants. State overlays are 7 × 8 px and sit in the standard Eclipse decorator corners. The product mark and the 16 px icon already exist in [docs/brand](../brand/USAGE.md).

## Engine icons

Shown in the Save On... and Open From... dialogs, the namespace browser, and editor tabs.

| Icon | Bundle |
| --- | --- |
| Bindery product mark | `com.humanfactor.bindery.ui` |
| XMI engine | `com.humanfactor.bindery.ui` |
| Vellum engine | `com.humanfactor.bindery.engine.vellum.ui` |
| EMFStore engine | `com.humanfactor.bindery.engine.emfstore.ui` |
| CDO engine | `com.humanfactor.bindery.engine.cdo.ui` |

## Action icons

| Action | Engines | Bundle |
| --- | --- | --- |
| Save On... | All | `com.humanfactor.bindery.ui` |
| Open From... | All | `com.humanfactor.bindery.ui` |
| Checkout | Offline | Each offline engine's UI bundle |
| Share | Offline | Each offline engine's UI bundle |
| Commit | Offline, CDO | Each engine's UI bundle |
| Update | Offline | Each offline engine's UI bundle |
| Sync | Offline | Each offline engine's UI bundle |
| Rollback | CDO | `com.humanfactor.bindery.engine.cdo.ui` |

The offline engines share one drawing per action, so Commit looks the same on Vellum and EMFStore. Until the Save On... and Open From... icons are drawn, both commands show the Bindery product mark.

## State overlays

| Overlay | Meaning | Engines | Corner |
| --- | --- | --- | --- |
| Unsaved | The document has changes not yet saved | All | Top left |
| Read-only | The document can't be saved in place | All | Bottom left |
| Upgrade needed | The document uses an older metamodel version | All | Top right |
| Checked out | A local copy exists in the workspace | Offline | Bottom right |
| Pending commit | Saved locally, not yet committed | Offline | Bottom right |
| Out of date | The server has newer changes | Offline | Top right |
| Conflict | Update found conflicts to resolve | Offline | Top right |
| Locked by you | You hold a lock | CDO | Bottom right |
| Locked by someone else | Another user holds a lock | CDO | Bottom right |

When two overlays compete for a corner, Conflict outranks Out of date, which outranks Upgrade needed.

## Element overlays

Shared engines report each element's state (SH-08); editors mark tree and table items with these overlays. Clean elements have none.

| Overlay | State | Meaning | Corner |
| --- | --- | --- | --- |
| New | `NEW` | Added since the last commit | Top left |
| Changed | `CHANGED` | Changed since the last commit | Top left |
| Conflict | `CONFLICT` | Update left a conflict to resolve | Top right |
| Not loaded | `NOT_LOADED` | Not yet fetched from the server | Bottom left |

The New and Changed overlays share the Unsaved drawing's corner because an element is either new or changed. Conflict uses the document Conflict drawing.
