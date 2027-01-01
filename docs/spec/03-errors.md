# Error catalog (SPI-07)

Every engine reports persistence failures with the 55 codes below, so applications handle the same situation the same way on any engine. [errors.json](errors.json) holds the same entries in machine-readable form; change both in the same commit.

## Rules for every error

- **Stable codes.** Each error has a code of the form `EDOC-nnn`. Codes never change meaning, and retired codes are never reused.
- **Same situation, same code.** Engines translate their own exceptions into catalog codes. The original exception travels as the cause, never as the message.
- **Structured detail.** Each error carries its code, severity, document URI, engine, message, cause, and the recovery actions on offer, wrapped in an EMF `Diagnostic`.
- **Localizable messages.** Message templates are externalized, and values fill the `{placeholders}`. A word that depends on a number names both forms after the number's placeholder, singular first: `{count:reference/references}` reads "reference" when `count` is 1 and "references" otherwise.
- **Trying again.** The same situation can pass by itself, so trying again can succeed after EDOC-601, EDOC-603, EDOC-703 and EDOC-707: the server or other users stood in the way, not the document. `EDocumentError.isRetryable()` says so, for an application that offers Try Again. After EDOC-703 from Commit, that means Sync, or Update and then Commit, because the same Commit is refused again. Any other code needs something to change first, even where its recovery is Retry, and EDOC-604 lasts until the operator ends it.
- **Severity.** Error stops the action. Warning lets the action continue after the user agrees. Info only reports.
- **Answering warnings.** The caller passes a warning handler with the action. When an engine meets a warning, it calls the handler with the warning's diagnostic before changing anything, and the handler answers Continue or Cancel. Continue carries on with the action; Cancel stops it, changes nothing, and the action fails with the warning's code. Without a handler, every warning cancels. Other recoveries, such as Reload, Save As..., or choosing another name, are separate actions the caller takes after Cancel. Errors and info never reach the handler.

In the tables, **All** means every engine, **Shared** means Vellum, EMFStore, and CDO, **Offline** means Vellum, EMFStore, and the CDO engine's offline mode, and **FS** means the filesystem engine.

## Location and identity (1xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-101 | Not found | Error | All | {uri} was not found. | Choose another document |
| EDOC-102 | Invalid URI | Error | All | {uri} is not a valid {engine} document address. | Correct the address |
| EDOC-103 | Already exists | Warning | All | A document already exists at {uri}. | Replace it, or choose another name |
| EDOC-104 | No engine for scheme | Error | All | No persistence engine is configured for {scheme} addresses. | Install or configure the engine |
| EDOC-105 | Already open | Info | All | {uri} is already open. | Switch to the open editor |
| EDOC-106 | Branch not found | Error | Vellum, CDO | Branch {branch} of {uri} was not found. | Choose another branch |
| EDOC-107 | Branch exists | Error | Vellum, CDO | {uri} already has a branch named {branch}. | Choose another name |
| EDOC-108 | No local copy | Error | Offline | There's no local copy of {uri}. | Check it out from {server} |
| EDOC-109 | Offline unavailable | Error | CDO | {uri} can't be opened offline. | Open it online, or ask {server}'s administrator to set it up for offline work |
| EDOC-110 | Delete document | Warning | Shared | {uri} will be deleted from {server} for everyone. This can't be undone. | Delete it, or cancel |
| EDOC-111 | Not deleted | Error | Shared | {uri} could not be deleted: {detail}. | Fix the cause, then delete it again |
| EDOC-112 | Open in another window | Warning | EMFStore | {uri} belongs to a project that is open in another window. | Open it read-only from the server, or cancel |

## Content type and migration (2xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-201 | Unknown content type | Error | All | {uri} uses metamodel {nsUri}, which is not installed. | Install the metamodel |
| EDOC-202 | Upgrade needed | Warning | All | {uri} uses version {from} of its metamodel. The current version is {to}. | Upgrade, or open the upgraded version read-only |
| EDOC-203 | Upgrade failed | Error | All | Upgrading {uri} from {from} to {to} failed: {detail}. | Report the failure; the document was not changed |
| EDOC-204 | Newer version | Error | All | {uri} uses version {version}, newer than this application supports. | Update the application |
| EDOC-206 | Changes not carried | Warning | Vellum, EMFStore | Your uncommitted changes to {uri} can't move to version {to} of its metamodel: {detail}. | Open your copy read-only and keep them with Save As... or Save On..., or cancel |

## Loading (3xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-301 | Unreadable | Error | All | {uri} could not be read: {detail}. | Restore an earlier copy or version |
| EDOC-302 | Missing root | Error | All | {uri} has no root element. | Restore an earlier copy or version |
| EDOC-303 | Unresolved references | Warning | All | {count} {count:reference/references} in {uri} could not be resolved. | Open anyway, or cancel |
| EDOC-304 | Missing partition | Error | FS | Partition {partition} of {uri} is missing. | Restore the partition file |
| EDOC-305 | Missing attachment | Error | All | Attachment {name} of {uri} is missing. | Restore the content, or replace the attachment |
| EDOC-306 | Query failed | Error | CDO | A query on {uri} could not run: {detail}. | Correct the query |
| EDOC-307 | Element unloaded | Error | FS | The change to {element} in {uri} wasn't made, because it was unloaded to save memory. | Make the change again |
| EDOC-308 | Folder not usable | Error | Vellum, EMFStore | The copy of {uri} can't be kept in {folder}: {detail}. | Choose another folder |

## Saving (4xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-401 | Save failed | Error | All | {uri} could not be saved: {detail}. | Retry, or Save On... another location |
| EDOC-402 | Read-only | Error | All | {uri} is read-only. | Save As... a new document |
| EDOC-403 | Changed elsewhere | Warning | FS | {uri} changed on disk after it was opened. | Overwrite, reload, or Save As... |
| EDOC-404 | Attachment not saved | Error | All | Attachment {name} could not be stored with {uri}. | Retry, or remove the attachment |
| EDOC-405 | Invalid model | Error | All | {uri} has {count} validation {count:error/errors} and was not saved. | Fix the errors, then save |
| EDOC-406 | Content not removed | Error | FS | {count} unused {count:attachment/attachments} of {uri} could not be removed. | Retry |
| EDOC-407 | Other unsaved changes | Warning | EMFStore | {documents} {count:has/have} unsaved changes that must be {action} too. | Agree, or cancel |
| EDOC-408 | Model not supported | Error | CDO | {uri} can't be stored on {engine}, which doesn't support the feature map {feature}. | Choose another engine, or replace the feature map in the metamodel |
| EDOC-409 | Unsaved edits found | Warning | CDO | {uri} has edits from {time} that were never saved. | Restore them, discard them, or cancel |

## Access (5xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-501 | Sign-in needed | Error | Shared | Sign in to {server} to use {uri}. | Sign in |
| EDOC-502 | Access denied | Error | All | You don't have {permission} access to {uri}. | Request access |
| EDOC-503 | Session expired | Error | Shared | Your session on {server} has expired. | Sign in again |
| EDOC-504 | Last administrator | Error | Vellum, EMFStore | {user} is the only administrator of {uri}. | Make someone else an administrator first |
| EDOC-505 | Unknown user | Error | EMFStore | {server} has no user named {user}. | Check the name, or ask {server}'s administrator to add the user |
| EDOC-506 | Access not changed | Error | Vellum, EMFStore | {user}'s access to {uri} could not be changed: {detail}. | Fix the cause, then try again |

## Connection (6xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-601 | Server unreachable | Error | Shared | {server} can't be reached. | Retry; on offline engines, keep working locally |
| EDOC-602 | Connection lost | Error | CDO | The connection to {server} was lost. Your uncommitted changes are still open. | Reconnect, or Save On... a local file |
| EDOC-603 | Timed out | Error | Shared | {server} did not respond in {seconds} seconds. | Retry |
| EDOC-604 | In maintenance | Error | Vellum, EMFStore | {server} isn't accepting changes to {uri} right now: {detail}. | Try again later; changes in a local copy are kept |

## Conflicts and locks (7xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-701 | Commit refused | Error | CDO | Your changes to {uri} conflict with changes committed by {user}. | Roll back, or reload and reapply |
| EDOC-702 | Merge needed | Warning | Offline | Update found {count} {count:conflict/conflicts} in {uri}. | Resolve the conflicts, then commit |
| EDOC-703 | Out of date | Error | Offline | {uri} is behind the server. | Update, then commit |
| EDOC-704 | Locked | Error | CDO | {element} in {uri} is locked by {user}. | Wait, or ask {user} to release it |
| EDOC-705 | Different history | Error | Offline | Your local copy of {uri} isn't a copy of what {server} holds. Nothing was sent. | Save On... a local file to keep your changes, then open the document from {server} again |
| EDOC-706 | Not shared | Error | Offline | {uri} isn't on {server} yet. Nothing was sent. | Share it, then commit |
| EDOC-707 | Busy | Error | Offline | {uri} is being synced by another user. Your changes were not sent. | Retry |
| EDOC-708 | Duplicate key | Error | Shared | {uri} has {count} {count:element/elements} with a key already in use. Nothing was sent. | Change the key, or choose which to keep, then commit |
| EDOC-709 | Merge not committed | Error | Vellum | {uri} has changes merged from another branch that aren't committed yet. Nothing was merged. | Commit them, then merge |

## Moving between engines (8xx)

| Code | Name | Severity | Engines | Message | Recovery |
| --- | --- | --- | --- | --- | --- |
| EDOC-801 | Feature not carried | Warning | All | {target} can't keep the {feature} of {uri}. | Continue without it, or cancel |
| EDOC-802 | Move failed | Error | All | {uri} could not be moved to {target}: {detail}. | Retry; the original is unchanged |
| EDOC-804 | Linked documents | Warning | Shared | {uri} links to {count} {count:document/documents} outside {target}. | Add them, save without the links, or cancel |

Save On... (SPI-09) asks EDOC-801 for each feature the document holds that its copy leaves behind. So far that is the version history of a shared Vellum or EMFStore document and of a CDO document, which stays with the original whichever engine the copy goes to: "XMI can't keep the version history of Orders." EMFStore in the browser asks it for attachments too, whose content it doesn't have (05-browser.md).

EDOC-409 is asked by Open when a program ended without closing the document. An `EDocumentRecoveryHandler` can answer it with Restore, Discard or Cancel; where a warning handler answers it, Continue restores the edits (02-engines.md, CDO engine, Recovery files).

EDOC-804 (DIR-05) is asked by every action that stores a document on a shared engine, not only by Save On.... `{target}` is the CDO repository's name, or "its project" on Vellum and EMFStore. An `EDocumentLinkHandler` can answer it with more than Continue or Cancel (02-engines.md, Linked documents).

## Retired codes

These codes were in the first draft and were never raised: the situations they named don't arise in the API. They stay retired, and are never reused.

- **EDOC-205 Wrong content type.** Every engine reads a document's metamodel from the document itself, so no document opens as a type it isn't. A metamodel that isn't registered is EDOC-201.
- **EDOC-803 Target needs a newer version.** Save On... and Open From... copy the model as it is and the target engine stores it at that version; no engine refuses a version when it creates a document. An older document is upgraded when it's next opened (EDOC-202).

## Logging

Engines don't log failures; they report them to the caller as an `EDocumentException`. The UI writes each failure it shows in an error dialog (`EDocumentDialogs.showError`) to the Eclipse Error Log as an error before the dialog opens: the message is the code, then the catalog message ("EDOC-402 Orders is read-only."), and the dialog's details (the document's URI, the code, the recovery and the cause) are its children. An operator then has a record of every failure a user saw. An application that handles failures without Bindery's dialogs logs them the same way with `EDocumentDialogs.log`.

# Message voice

Bindery messages say what happened, to which document, in plain words, and leave the fix to the buttons. Every engine follows these rules, so the four engines sound like one product.

## Rules

1. **Lead with what happened.** "Orders could not be saved: the disk is full." Not "An error occurred while saving."
2. **Name the document by its display name.** A `{uri}` placeholder shows the document's name, such as Orders. The full URI goes in Details.
3. **Say "document" in the UI.** Not resource, file, or object. Developer documentation may say model.
4. **Keep internals out of the message.** Exception names, stack traces, object IDs, and class names go in Details only.
5. **Put the fix in the buttons.** Buttons are verbs that match the action: Save, Discard, Retry, Upgrade, Sign In. Never OK, Yes, or No when a choice is being made.
6. **Keep it short.** At most two sentences and 25 words.
7. **Ask only when the user must choose.** Warnings may end with a question; errors and info never do.
8. **Stay neutral.** No blame, no apologies, no "Oops," no exclamation marks.
9. **Don't interrupt for info.** Info messages go to the status line, not a dialog.

## Examples

| Instead of | Write | Buttons |
| --- | --- | --- |
| IOException: Permission denied | Orders is read-only. | Save As..., Cancel |
| Resource contains 12 unresolved proxies | 12 references in Orders could not be resolved. | Open Anyway, Cancel |
| CommitException: conflict on object OID 4417 | Your changes to Orders conflict with changes committed by Dana. | Roll Back, Reload |
| Are you sure you want to close? | Save changes to Orders before closing? | Save, Discard, Cancel |
| Oops! Something went wrong. | Orders could not be saved: the disk is full. | Retry, Save On... |
| Model version mismatch | Orders uses version 2 of its metamodel. The current version is 3. | Upgrade, Open Read-Only |
