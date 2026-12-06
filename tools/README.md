# Tools

| Script | What it does |
| --- | --- |
| `make_errors_json.py` | Regenerates `docs/spec/errors.json` from the tables in `docs/spec/03-errors.md`. Run `python3 tools/make_errors_json.py docs/spec/03-errors.md docs/spec/errors.json` after changing the catalog. |
| `brand/build_kit.py` | Rebuilds the SVG logo kit in `docs/brand/svg`. It outlines the wordmark from IBM Plex, so it needs the `@ibm/plex-serif` and `@ibm/plex-sans` npm packages unpacked into one folder, plus `pip install fonttools brotli uharfbuzz`. Run `python3 tools/brand/build_kit.py <fonts-folder> docs/brand/svg`; render PNGs with `rsvg-convert`. |
