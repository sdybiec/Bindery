# Operate Bindery

These pages are for operators: the people who install a Bindery-based Eclipse application for its users, configure
its engines, and run the servers those engines connect to.

Bindery itself runs inside the application. It has no server of its own. What you run depends on the engines the
application uses:

| Engine | URI scheme | What you run | Page |
| --- | --- | --- | --- |
| XMI | `file:`, `platform:/resource` | Nothing: documents are files on the user's disk | [Install](install.md) |
| Vellum | `vellum:` | A Vellum server (Vellum 1.3.1 client) | [Run a Vellum server](vellum-server.md) |
| EMFStore | `emfstore:` | An EMFStore 1.9.0 server | [Run an EMFStore server](emfstore-server.md) |
| CDO | `cdo:` | A CDO 4.28 server (Eclipse 2025-09) with one or more repositories | [Run a CDO server](cdo-server.md) |

Each engine reaches its server directly from the user's machine:

| Engine | Transport | Default port when the URI names none |
| --- | --- | --- |
| Vellum | HTTP | 8080 |
| EMFStore | EMFStore's XML-RPC; the client trusts the server by its certificate | 8080 |
| CDO | Net4j TCP | 2036 |

An application can replace the Vellum and CDO transports, for example with HTTPS or SSL, by giving the engine its
own `Connector` (see [Configure the engines](configuration.md#connecting-to-servers)).

## What users keep on their machines

The offline engines keep a local copy of each document, so users can save and reopen without the server
(OFF-03). Back these up as you would any user data, and don't delete them while a user has changes that aren't
committed yet.

| Engine | Local copy |
| --- | --- |
| Vellum | One folder per server and project in the Vellum engine's workspace folder |
| EMFStore | EMFStore's one client workspace, a `ps-*` folder per project |
| CDO, offline mode | One H2 database per server and repository in the CDO engine's offline folder |
| CDO, online | Nothing: uncommitted changes live in memory until Save commits them |

[Configure the engines](configuration.md#where-local-copies-live) says where each folder is and how to move it.

## The pages

- [Install Bindery in an application](install.md): the p2 repository, the feature, bundles you add on your own,
  Maven Central, and the showcase as a packaging example.
- [Configure the engines](configuration.md): engine registration, options, sign-in, local copies, timeouts.
- [Run a CDO server](cdo-server.md), [Run an EMFStore server](emfstore-server.md) and
  [Run a Vellum server](vellum-server.md): what each server needs to work with Bindery.
- [Upgrade stored documents](upgrades.md): what happens when the application ships a new metamodel version.
- [Troubleshoot with error codes](troubleshooting.md): reading `EDOC-nnn` codes and what to check for each.

The [options reference](../reference/options.md) lists every option an application can pass, and the
[error reference](../reference/errors.md) every error code.
