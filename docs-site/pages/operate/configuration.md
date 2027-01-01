# Configure the engines

Most of Bindery's configuration is done by the application in code: which engines are installed, which servers
appear in the namespace browser, where local copies live, and how users sign in. This page lists each setting, what
it controls and its default, so you know what to ask the application's developers for.

## Engine registration

The URI scheme of a document's address picks the engine that owns it (SPI-02). In Eclipse, engines register on the
extension point `com.humanfactor.emf.bindery.core.engines`, one `engine` element with an `id`, a `class` and one or
more `scheme` children. Installing an engine bundle is all it takes:

| Bundle | Engine ID | Schemes |
| --- | --- | --- |
| `com.humanfactor.emf.bindery.engine.xmi` | `xmi` | `file`, `platform` |
| `com.humanfactor.emf.bindery.engine.vellum` | `vellum` | `vellum` |
| `com.humanfactor.emf.bindery.engine.emfstore` | `emfstore` | `emfstore` |
| `com.humanfactor.emf.bindery.engine.cdo` | `cdo` | `cdo` |

Each engine is created the first time one of its schemes is used. A scheme can have only one engine: a second
registration for it is refused, and the extension reader logs "Bindery engine '...' from ... was not registered".
An address whose scheme has no engine fails with [EDOC-104](../reference/errors.md#edoc-104), which usually means
an engine bundle is missing from the installation.

Outside Eclipse, or to use an engine built with non-default constructor arguments, code registers engines with
`EDocumentEngines.getDefault().register(engine, schemes...)`. To replace an engine the extension point registered,
call `unregister(scheme)` first.

## Connecting to servers

| Engine | Default connection | Change it with |
| --- | --- | --- |
| Vellum | `http://<server>`, port 8080 when the address names none; 10-second connect timeout | A `VellumDocumentEngine.Connector`, such as one for HTTPS, given to the engine's constructor |
| CDO | Net4j TCP, port 2036 when the address names none | A `CdoDocumentEngine.Connector`, such as one for SSL, given to the engine's constructor |
| EMFStore | EMFStore's client, trusting the server by the certificate given to `addServer` | `EmfStoreDocumentEngine.addServer(host, port, certificate)` |

The namespace browser lists servers and repositories as roots. Servers a document was created or opened on are
roots automatically; the application adds others with:

- `VellumDocumentEngine.addServer(URI)`, with a `vellum://<server>` address
- `EmfStoreDocumentEngine.addServer(host, port, certificate)`, which also installs the server's X.509 certificate,
  PEM or DER, in the client's keystore. Call it before the first document on the server opens; calling it again
  replaces the certificate. See [Run an EMFStore server](emfstore-server.md#certificates).
- `CdoDocumentEngine.addRepository(URI)`, with a `cdo://<server>/<repository>` address

## Engine settings

Some behavior is set on the engine for every call, and can be overridden for one call with an option. The full list
of options is in the [options reference](../reference/options.md).

| Engine | Setting | Default | Effect |
| --- | --- | --- | --- |
| Vellum, EMFStore | `setCheckoutOnOpen(boolean)`, or `OPTION_CHECKOUT_ON_OPEN` | `true` | With `false`, Open of a document with no local copy fails with [EDOC-108](../reference/errors.md#edoc-108) and the user runs Checkout |
| Vellum, EMFStore | `setShareOnNew(boolean)`, or `OPTION_SHARE_ON_NEW` | `true` | With `false`, New keeps the document local until the user runs Share |
| CDO | `setCheckInterval(Duration)` | 10 seconds (`DEFAULT_CHECK_INTERVAL`) | How often each session checks that its server still answers. Zero turns off the check and connecting again in the background |
| EMFStore | `setPollInterval(Duration)` | 5 minutes (`DEFAULT_POLL_INTERVAL`) | How often each open shared document asks whether a newer version exists while its server can't announce it, for the Out of date overlay; `Duration.ZERO` turns change notification off |
| CDO | `OPTION_OFFLINE` (per call only) | `false` | Opens the document on a local copy of its repository; needs the offline fragment |
| CDO, offline | `OPTION_CHECKOUT_ON_OPEN` (per call only) | `true` | As for Vellum and EMFStore |

## Sign-in

Vellum and EMFStore servers ask users to sign in, and a CDO server does when it has users (SH-07). The engine asks
the `EDocumentCredentialProvider` passed with `EDocument.OPTION_CREDENTIAL_PROVIDER` to New, Open or Save On...; the
namespace browser uses the one New or Open was last given. Without a provider, the action fails with
[EDOC-501](../reference/errors.md#edoc-501).

In the workbench, `com.humanfactor.emf.bindery.ui` supplies `EDocumentSignIn`, which shows a sign-in dialog with a
Remember password check box, cleared by default:

- A password is stored only when the user checks Remember password and the server accepts it. It is stored in
  Eclipse secure storage under `com.humanfactor.emf.bindery.ui/signIn`, by engine ID, server and user name.
- A remembered password the server refuses is deleted, and the dialog is shown again.
- Session tokens are never stored.

Vellum and EMFStore ask the provider up to three times on a server's first call. The engine then keeps the password in
memory while the application runs, and signs in again by itself when a session ends, so users aren't asked again.
CDO does the same after a dropped connection, while a document or offline copy on that server is open.

If the server refuses the kept password, such as after you changed it, the engine forgets it. The action fails with
[EDOC-503](../reference/errors.md#edoc-503), or [EDOC-602](../reference/errors.md#edoc-602) on CDO, and the
next one asks the user again.

## Where local copies live

| Engine | Default folder | Change it with |
| --- | --- | --- |
| Vellum | `workspace` in the Vellum engine bundle's OSGi data area; outside OSGi, `~/.bindery/vellum/workspace` | The `workspaceFolder` argument of the `VellumDocumentEngine` constructor |
| EMFStore | `workspace` in the EMFStore engine bundle's OSGi data area; outside OSGi, `~/.bindery/emfstore/workspace` | `EmfStoreDocumentEngine.setWorkspaceFolder(Path)`, before any engine first reaches EMFStore |
| CDO, offline | `offline` in the CDO engine bundle's OSGi data area; outside OSGi, `~/.bindery/cdo-offline` | `CdoDocumentEngine.setOfflineFolder(File)`, for local copies opened after the call |

The OSGi data area is the one `BundleContext.getDataFile` gives, which Equinox keeps under the application's
configuration area, so each installation has its own local copies.

What each folder holds:

- **Vellum:** one folder per server and project, with the model as last saved, its operations the server hasn't
  received, and a record of the version the copy is based on. `attachments/pending` holds attachment content not yet
  uploaded, and `attachments/cache` content the server already has.
- **EMFStore:** EMFStore's one client workspace. Each project's local copy is a `ps-*` folder holding the model
  (`project.ecp`) and its uncommitted operations (`operations.eoc`).
- **CDO offline:** one folder per server and repository, each a local CDO repository in an H2 database. Every
  offline document of one repository shares it.

!!! warning
    A local copy holds changes the server doesn't have until the user commits. Deleting the folder loses them.

## Unsaved edits

Eclipse applications keep the unsaved edits of open CDO documents on the user's disk, to restore them after a crash, in the workspace folder `.metadata/.plugins/com.humanfactor.emf.bindery.ui/recovery`. The files appear within about two seconds of an edit and are deleted after Save, Rollback or Close. They hold the changed parts of the model and new attachments, **unencrypted**, in folders that only the user can read where the file system supports that.

To keep them elsewhere, or not at all, set these preferences in the product's `plugin_customization.ini`:

```ini
# another folder
com.humanfactor.emf.bindery.ui/recoveryFolder=/var/lib/shop/recovery
# or none
com.humanfactor.emf.bindery.ui/keepUnsavedEdits=false
```

Programs without the Eclipse UI keep nothing unless they pass `EDocument.OPTION_RECOVERY_FOLDER`.

## Timeouts

| Engine | Timeout | Error |
| --- | --- | --- |
| Vellum | Requests time out after 30 seconds; connecting after 10 seconds | [EDOC-603](../reference/errors.md#edoc-603) names 30 seconds |
| EMFStore | EMFStore's client gives up on a call after 60 seconds | [EDOC-603](../reference/errors.md#edoc-603) names 60 seconds |
| CDO | Bindery sets none; Net4j's own apply | [EDOC-603](../reference/errors.md#edoc-603) |
| CDO locks | Locking an element waits up to 5 seconds for a lock another user holds | [EDOC-704](../reference/errors.md#edoc-704) |

These are fixed in code; there is no setting to change them.
