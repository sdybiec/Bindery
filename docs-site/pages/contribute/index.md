# Contribute

Bindery's [repository](https://github.com/sdybiec/Bindery) holds the bundles, their tests, the browser packages, the showcase, the specification and this site.

## How the work is organized

- **The specification is the source of truth.** Read [docs/spec/README.md](../../../docs/spec/README.md) first. Code follows the spec; a change that needs behavior the spec doesn't describe updates the spec in the same pull request. Undecided points are listed in [open-questions.md](../../../docs/spec/open-questions.md).
- **IDs everywhere.** Javadoc, test names and commit messages cite requirement IDs (SPI-03, FS-04, ON-09...) and error codes (EDOC-101...).
- **Errors come from the catalog.** Every failure maps to a code in [03-errors.md](../../../docs/spec/03-errors.md). `errors.json`, the `EDocumentError` enum, its messages and the TypeScript catalog are generated from it with the scripts in [tools/](../../../tools/README.md), never retyped.
- **Changes in the family's other projects** that Bindery needs (Vellum, Tessera, Cambium, Sapwood) are made there first, and Bindery moves to the release that has them.

[CLAUDE.md](../../../CLAUDE.md) has the naming and writing rules in one place.

## Build and test

Set up Eclipse as [Set up Eclipse](../getting-started/eclipse.md) says, or build from the command line:

```bash
xvfb-run -a mvn clean verify
```

The browser packages have their own tests:

```bash
npm ci --prefix web && npm --prefix web test
```

```bash
npm ci --prefix web-vellum && npm --prefix web-vellum test
```

```bash
npm ci --prefix web-emfstore && npm --prefix web-emfstore test
```

The EMFStore engine's other tests need a server and projects from the desktop. `EmfStoreBrowserTest`, in the Maven build, runs them in Node.js when the packages of `web/` and `web-emfstore/` are installed, and in Chromium when Playwright is there too: in `web-emfstore/`, run `npm install --no-save playwright@1` and `npx playwright install chromium`. `EmfStoreBrowserUpgradingTest` does the same for local copies whose server upgrades its projects; it runs in Node.js only.

CI also checks that the generated error files match the catalog, that every bundle imports into Eclipse (`tools/check_eclipse_projects.py`), that Sapwood reads the documents the XMI engine writes, and that this site builds.

## This site

The pages are Markdown in [docs-site/pages](../../../docs-site/pages), built with [MkDocs](https://www.mkdocs.org/) and [Material for MkDocs](https://squidfunk.github.io/mkdocs-material/). Build it the way CI does:

```bash
python3 docs-site/build.py
```

The first run installs MkDocs in a virtual environment under `~/.cache/bindery`. To preview while you write, install the pinned versions from `docs-site/requirements.txt` and run `mkdocs serve -f docs-site/mkdocs.yml`.

The build is strict: a broken link or a missing page fails it. Three things keep the pages honest:

- **Code from tested source.** A code block marked `<!-- source: <path>#<section> -->` must match the lines between `docs:start <section>` and `docs:end <section>` in that file. The Java examples come from `GuideTourTest` in the showcase's tests, which runs on every build, so the code a page shows is code that works. Change the test, then copy the section into the page.
- **The error reference** is written from `docs/spec/errors.json` on every build.
- **Links into the repository** become links to the file on GitHub, so a page can point at the source it describes.

`build.py` also breaks a copy of the site on purpose, one fault at a time, and fails unless each fault fails the build.
