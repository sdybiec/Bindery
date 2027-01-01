# Reference

## 14. Understand status indicators and errors

In a generated Eclipse editor the tab shows the engine icon with overlays; shared engines can additionally decorate individual elements (SH-08). Standard New, Open, Save, Save As... and Close use Eclipse platform icons. An engine without an icon of its own, such as EMFStore for now, shows the Bindery product mark. The table shows the official light-theme overlays, or the dark ones in dark mode.

| Overlay | Interpretation / next action |
| --- | --- |
| ![](../../../docs/brand/icons/ovr_unsaved.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_unsaved-dark.svg#only-dark){ width="14" } **Unsaved** | In-memory edits not saved. Save, discard or cancel on Close. |
| ![](../../../docs/brand/icons/ovr_read_only.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_read_only-dark.svg#only-dark){ width="14" } **Read-only** | Cannot save in place. Save As... only if supported. |
| ![](../../../docs/brand/icons/ovr_upgrade.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_upgrade-dark.svg#only-dark){ width="14" } **Upgrade needed** | Stored metamodel older than the in-memory upgraded view. |
| ![](../../../docs/brand/icons/ovr_pending_commit.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_pending_commit-dark.svg#only-dark){ width="14" } **Pending commit** | Offline shared changes not received by the server (Vellum, EMFStore, CDO offline). Save locally and Commit when connected. |
| ![](../../../docs/brand/icons/ovr_out_of_date.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_out_of_date-dark.svg#only-dark){ width="14" } **Out of date** | Server has changes not incorporated locally. Update or Sync. |
| ![](../../../docs/brand/icons/ovr_conflict.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_conflict-dark.svg#only-dark){ width="14" } **Conflict** | Changes need a decision. Resolve and review before committing. |
| ![](../../../docs/brand/icons/ovr_disconnected.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_disconnected-dark.svg#only-dark){ width="14" } **Disconnected** | The connection to the CDO server was lost. Keep editing; Bindery connects again by itself, and you can save then |
| ![](../../../docs/brand/icons/ovr_locked_by_you.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_locked_by_you-dark.svg#only-dark){ width="14" } **Locked by you** | Online CDO: your session holds a write lock. |
| ![](../../../docs/brand/icons/ovr_locked_by_others.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_locked_by_others-dark.svg#only-dark){ width="14" } **Locked by someone else** | Online CDO: another session holds a lock; wait or request release. |
| ![](../../../docs/brand/icons/ovr_new.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_new-dark.svg#only-dark){ width="14" } **New** | Shared element added since the last commit. |
| ![](../../../docs/brand/icons/ovr_changed.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_changed-dark.svg#only-dark){ width="14" } **Changed** | Shared element edited since the last commit. |
| ![](../../../docs/brand/icons/ovr_not_loaded.svg#only-light){ width="14" } ![](../../../docs/brand/icons/ovr_not_loaded-dark.svg#only-dark){ width="14" } **Not loaded** | Shared element not fetched yet (where supported). |

### How to use a diagnostic

Bindery maps engine failures to stable `EDOC-nnn` codes (SPI-07). In Eclipse, Details contains the code, URI and cause, and every failure the dialog shows is also written to the Eclipse Error Log with its code ("EDOC-402 Orders is read-only."). Warnings ask before proceeding, with a button named for the action, such as Replace or Upgrade, and Cancel; errors stop the action. Read the action-specific recovery options before overwriting, discarding or retrying anything.

More: the specification's [icon set](../../../docs/spec/04-icons.md); [Errors and warnings](../concepts/errors-and-warnings.md); [Error codes](../reference/errors.md).

## 15. Troubleshoot and recover

| EDOC code | Recovery |
| --- | --- |
| **101 / 102 / 104** | Missing document, invalid URI or unsupported scheme. Check the address, then confirm its engine is installed and configured. |
| **103 / 105** | Existing target: use a new name or explicitly replace. Already open: Open gives you the open document and its editor; New or Save On... to an open address fails, so close that document or choose another address. |
| **106 / 107** | Branch not found, or a branch of that name exists. Choose another branch or name. |
| **108 / 109** | No local copy: check it out while connected. CDO offline unavailable: ask the administrator for the required setup, or open online. |
| **110 / 111** | Deleting a stored document: confirm that it goes for everyone. Not deleted: the server refused; on CDO, first remove the references other documents have to it. |
| **201–204 / 206** | Install the metamodel, review the upgrade, diagnose the migration failure, or update the application for a newer model. For 206, open your copy read-only and use Save As... to keep the changes. |
| **301–305** | Unreadable, missing root, unresolved references, missing partition or attachment. Restore matching files or content; do not overwrite an incomplete copy. |
| **306** | CDO query failed; correct the expression or check the server's query handler. |
| **307** | An element was unloaded. Re-select it and retry with the live object. |
| **401–406** | Save failed, read-only, changed externally, attachment not saved, invalid model, or content not removed. Retry or make a safe copy; fix validation errors and reconcile external changes. |
| **501–503 / 601–604** | Sign in, request access, or retry connectivity. On offline engines keep the local copy; online CDO can attempt Save On... to XMI. During maintenance, commit later. |
| **504–506** | Changing who has access: the last administrator stays, the user is unknown to the server, or the change was not made. |
| **701 / 702 / 703 / 704** | Commit conflict, merge needed, stale base or lock. Resolve, update and commit, or wait for the lock; keep existing changes until safe. |
| **705 / 706** | Different history: export local changes with Save On... first, then reopen from the server. Not shared: Share before committing. |
| **801 / 802** | Feature not carried or move failed. Review what stays behind; cancel, or retry with a safe target. |

EDOC-205 and EDOC-803 are retired: they were never raised, and their codes are never reused.

### Report an issue

Record the Bindery commit or version, engine and mode, document URI without secrets, content type, platform, operation, EDOC code and Details or cause, and the matching Error Log entry. Describe whether changes were unsaved, locally saved or committed. Include a minimal model or sanitized reproduction. Preserve the original and pending workspace before attempting destructive recovery.

Report in the project's [GitHub issue tracker](https://github.com/sdybiec/Bindery/issues).

More: [Troubleshoot with error codes](../operate/troubleshooting.md); [Error codes](../reference/errors.md); the full [error catalog](../../../docs/spec/03-errors.md).

## 16. Repository reference and scope

This guide describes `main`. The project is licensed [EPL-2.0](../../../LICENSE). Source and tests show an extensive framework, but the README still describes the specification as a draft and the API as not yet stable.

| Repository area | What to consult |
| --- | --- |
| **[`README.md`](../../../README.md)** | Project entry point: build, Oomph, showcase, web packages, doc site. |
| **[`docs/spec/00-overview.md`](../../../docs/spec/00-overview.md)** | Architecture, platform, naming, component boundaries. |
| **[`docs/spec/01-base-spi.md`](../../../docs/spec/01-base-spi.md)** | Document lifecycle, generated editor, listeners, warnings, conflict UI, already-open documents. |
| **[`docs/spec/02-engines.md`](../../../docs/spec/02-engines.md)** | All persistence engines, partitioning, attachments, migration, history and the capability matrix. |
| **[`docs/spec/03-errors.md`](../../../docs/spec/03-errors.md)** | EDOC catalog, recovery, logging and message conventions. |
| **[`docs/spec/04-icons.md`](../../../docs/spec/04-icons.md)** | Official action and state icon semantics. |
| **[`docs/spec/05-browser.md`](../../../docs/spec/05-browser.md)** | TypeScript API, stores, Vellum, EMFStore, partition reads and limits. |
| **[`docs/brand/USAGE.md`](../../../docs/brand/USAGE.md)** | Official logo assets and colors. |
| **[`docs-site/`](../../../docs-site)** | This site's pages, built with MkDocs. |
| **[`examples/`](../../../examples), [`web/`](../../../web), [`web-vellum/`](../../../web-vellum) and [`web-emfstore/`](../../../web-emfstore)** | Desktop and web showcase, bundled Library metamodel, and the browser packages. |
| **[`releng/`](../../../releng) and [`.github/workflows/`](../../../.github/workflows)** | Target, Oomph setup, p2 assembly, CI, GitHub Pages and publication. |

For decisions that depend on current behavior, use the source on `main` and the specification rather than assumptions from older EDocument, earlier drafts or future planned features. Follow the repository's release instructions when a stable release becomes available.

More: [Contribute](../contribute/index.md); the [specification index](../../../docs/spec/README.md); [Bindery on GitHub](https://github.com/sdybiec/Bindery).
