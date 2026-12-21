# Tools

| Script | What it does |
| --- | --- |
| `make_errors_json.py` | Regenerates `docs/spec/errors.json` from the tables in `docs/spec/03-errors.md`. Run `python3 tools/make_errors_json.py docs/spec/03-errors.md docs/spec/errors.json` after changing the catalog. |
| `make_error_java.py` | Generates the `EDocumentError` enum and `messages.properties` in `com.humanfactor.emf.bindery.core` from `docs/spec/errors.json`. Run `python3 tools/make_error_java.py docs/spec/errors.json com.humanfactor.emf.bindery.core` after regenerating `errors.json`; add `--check` to fail if the generated files are out of date. |
| `make_errors_ts.py` | Generates the TypeScript catalog `web/src/errors.ts` from `docs/spec/errors.json`. Run `python3 tools/make_errors_ts.py docs/spec/errors.json web/src/errors.ts` after regenerating `errors.json`; add `--check` to fail if it is out of date. |
| `check_eclipse_projects.py` | Checks that every plug-in of the Maven build has the Eclipse project files the IDE import needs (`.project`, `.classpath` matching `build.properties`, and `.settings` for Java 21 and UTF-8). Run `python3 tools/check_eclipse_projects.py` from the repository root; CI runs it. |
| `sapwood/interop.mjs` | Reads the documents the XMI tests write to `target/sapwood-interop` with Sapwood, and fails if a Sapwood app would not see what Bindery saved. Run `npm ci --prefix tools/sapwood`, then `node tools/sapwood/interop.mjs`, after the Maven build. |
| `brand/export_icons.mjs` | Draws the Eclipse icons and overlays of `docs/spec/04-icons.md` as SVG, light and dark, into `docs/brand/icons` and `web/icons`, and renders the PNGs at 16 and 32 px into `com.humanfactor.emf.bindery.ui/icons`. Run `node tools/brand/export_icons.mjs` from the repository root; it needs Node.js and Playwright with Chromium. |
| `brand/build_kit.py` | Rebuilds the SVG logo kit in `docs/brand/svg`. It outlines the wordmark from IBM Plex, so it needs the `@ibm/plex-serif` and `@ibm/plex-sans` npm packages unpacked into one folder, plus `pip install fonttools brotli uharfbuzz`. Run `python3 tools/brand/build_kit.py <fonts-folder> docs/brand/svg`; render PNGs with `rsvg-convert`. |
