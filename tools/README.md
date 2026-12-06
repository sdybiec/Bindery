# Tools

| Script | What it does |
| --- | --- |
| `make_errors_json.py` | Regenerates `docs/spec/errors.json` from the tables in `docs/spec/03-errors.md`. Run `python3 tools/make_errors_json.py docs/spec/03-errors.md docs/spec/errors.json` after changing the catalog. |
| `make_error_java.py` | Generates the `EDocumentError` enum and `messages.properties` in `com.humanfactor.bindery.core` from `docs/spec/errors.json`. Run `python3 tools/make_error_java.py docs/spec/errors.json com.humanfactor.bindery.core` after regenerating `errors.json`; add `--check` to fail if the generated files are out of date. |
| `vendor_tessera.py` | Builds Tessera from a clean checkout and copies the bundle into `releng/vendor`, stamping its version with the commit and recording the commit in `tessera.properties`. Run `python3 tools/vendor_tessera.py <tessera-checkout> releng/vendor`; the checkout must be at a commit that has the OSGi manifest. Bindery vendors Tessera until 2.0.0 is released (FS-03). |
| `brand/build_kit.py` | Rebuilds the SVG logo kit in `docs/brand/svg`. It outlines the wordmark from IBM Plex, so it needs the `@ibm/plex-serif` and `@ibm/plex-sans` npm packages unpacked into one folder, plus `pip install fonttools brotli uharfbuzz`. Run `python3 tools/brand/build_kit.py <fonts-folder> docs/brand/svg`; render PNGs with `rsvg-convert`. |
