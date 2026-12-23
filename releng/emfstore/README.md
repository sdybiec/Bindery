# EMFStore bundles

`site/` is a p2 repository with the client and server of the
[EMFStore fork](https://github.com/sdybiec/org.eclipse.emf.emfstore.core), and their source bundles. Bindery's target
platform, `releng/bindery.target`, takes EMFStore from here because the fork publishes no p2 repository.

The target reads `site/plugins` as a folder of bundles, so it doesn't look for what they need. If a new build of the fork
needs another bundle, add it to the location after it in the target.

| | |
| --- | --- |
| Branch | `claude/gifted-rubin-fyqevj` |
| Commit | `e4df3ec` |
| Version | 1.10.0.v20261223-1435 |

EMFStore is licensed under the Eclipse Public License 1.0 (each bundle's `about.html`).

## Replace them

Build the fork, then copy its bundles here with the POM in this folder, and update the table above:

```bash
./mvnw -f releng/emfstore-parent/pom.xml install
```

```bash
mvn -f releng/emfstore/pom.xml package -Demfstore.site=file:/path/to/org.eclipse.emf.emfstore.core/releng/org.eclipse.emf.emfstore.p2repository/target/repository
```
