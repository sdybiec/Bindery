# Reference

| Page | What it has |
| --- | --- |
| [Error codes](errors.md) | Every `EDOC-nnn` code: severity, engines, message, and what to do. Written from the catalog on every build. |
| [Options](options.md) | Every option an action or engine takes, with its type and default |
| [API reference](api.md) | Javadoc for the Java bundles, and TypeDoc for the browser packages |

## The specification

The [specification](../../../docs/spec/README.md) is the source of truth for how Bindery behaves; these pages explain it. Each rule has an ID that code, tests and these pages cite:

| Prefix | Covers | Where |
| --- | --- | --- |
| SPI- | The base API every engine implements | [01-base-spi.md](../../../docs/spec/01-base-spi.md) |
| FS- | The filesystem (XMI) engine | [02-engines.md](../../../docs/spec/02-engines.md#filesystem-engine-xmlxmi) |
| SH- | Features every sharable engine has | [02-engines.md](../../../docs/spec/02-engines.md#shared-engine-features) |
| OFF- | The offline sharable engines | [02-engines.md](../../../docs/spec/02-engines.md#offline-sharable-engines-vellum-emfstore) |
| ON- | The online sharable engine | [02-engines.md](../../../docs/spec/02-engines.md#online-sharable-engine-cdo) |
| WEB- | Bindery in the browser | [05-browser.md](../../../docs/spec/05-browser.md) |
| EDOC- | Error codes | [03-errors.md](../../../docs/spec/03-errors.md) |

The icons and overlays engines and editors show are in [04-icons.md](../../../docs/spec/04-icons.md).
