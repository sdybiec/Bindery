# Copyright (c) 2026 Bindery contributors.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
"""MkDocs hooks for the Bindery doc site.

The pages in docs-site/pages/ are written to read on GitHub too: they link each other relatively, and link out to the
repository's sources and spec by relative path. This hook makes the same files a site without changing them, and keeps
what they say tied to the repository:

* Code from tested source. A code block marked <!-- source: <repository path>#<section> --> must equal that section of
  the file, between its "docs:start <section>" and "docs:end <section>" lines, after both are dedented, with tabs
  read as four spaces. The sources
  are compiled and tested by the build (GuideTourTest in the showcase tests, web/test/guide.test.ts), so the code a
  page shows is code that runs. A copy that drifts, or a section that is gone, is a warning, which fails the strict
  build. build.py holds the number checked to a floor, since a marker that stops matching checks nothing.
* Links. A relative link to another page is checked by MkDocs. One to a file `extra.mount` allows (the brand files,
  the architecture drawing) serves that file at its repository path. One to anywhere else in the repository becomes a
  GitHub link on `extra.repo_branch`. A link to nothing is left as it is, so the strict build reports it.
* The error reference. reference/errors.md is written on every build from `extra.errors_json`
  (docs/spec/errors.json, itself generated from docs/spec/03-errors.md), so the site and the catalog can't disagree.
* The API reference. docs-site/api.sh writes Javadoc and TypeDoc into docs-site/.api/, which is served under api/.
  Without it, as in a CI check of the pages, each API index is a short placeholder page, so links to it still check.
"""

import glob
import json
import logging
import os
import posixpath
import re
import shutil
import textwrap

from mkdocs.structure.files import File

log = logging.getLogger("mkdocs.hooks.bindery")

_MD_LINK = re.compile(r'(\]\()(<?)([^)\s>]+)(>?)((?:\s+"[^"]*")?\))')
_FENCE = re.compile(r'^\s*(```|~~~)')
_SOURCE_BLOCK = re.compile(
    r'^([ \t]*)<!-- source: ([^#\s]+)#([\w-]+) -->[ \t]*\n'
    r'\1(```|~~~)[^\n]*\n(.*?)\n\1\4[ \t]*$', re.MULTILINE | re.DOTALL)
_SECTION_LINE = re.compile(r'docs:(start|end) ([\w-]+)')
_ANNOTATION = re.compile(r'\s*//\s*\(\d+\)!?\s*$')

# The API references api.sh builds, each with the page that stands in for it when it isn't built.
API_INDEXES = {
    "api/java/index.html": "Javadoc for Bindery's Java bundles",
    "api/web/index.html": "TypeDoc for @humanfactor/bindery-web",
    "api/web-vellum/index.html": "TypeDoc for @humanfactor/bindery-web-vellum",
    "api/web-emfstore/index.html": "TypeDoc for @humanfactor/bindery-web-emfstore",
}

_state = {}


def on_config(config):
    # The repository the pages sit in: the config's parent, unless BINDERY_DOCS_ROOT names it. build.py sets it to
    # build an injected copy of docs-site/ from a temporary directory, against the real sources.
    home = os.path.dirname(os.path.dirname(os.path.abspath(config["config_file_path"])))
    _state["root"] = os.path.abspath(os.environ.get("BINDERY_DOCS_ROOT") or home)
    _state["home"] = os.path.dirname(os.path.abspath(config["config_file_path"]))
    _state["pages"] = os.path.relpath(os.path.abspath(config["docs_dir"]), home).replace(os.sep, "/")
    _state["checked"] = 0
    _state["api"] = None
    _state["branch"] = config["extra"]["repo_branch"]
    _state["repo_url"] = config["repo_url"].rstrip("/")
    _state["mounted"] = set()
    return config


def _linked(config):
    """Every repository path a page links, outside code fences."""
    linked = set()
    docs_dir = os.path.abspath(config["docs_dir"])
    for folder, _, names in os.walk(docs_dir):
        for name in names:
            if not name.endswith(".md"):
                continue
            path = os.path.join(folder, name)
            src_uri = os.path.relpath(path, docs_dir).replace(os.sep, "/")
            page_repo_dir = posixpath.dirname(_state["pages"] + "/" + src_uri)
            fenced = False
            with open(path, encoding="utf-8") as page:
                for line in page:
                    if _FENCE.match(line):
                        fenced = not fenced
                    if fenced:
                        continue
                    for match in _MD_LINK.finditer(line):
                        target = match.group(3)
                        if re.match(r'^[a-z][a-z0-9+.-]*:', target) or target.startswith(("#", "/")):
                            continue
                        linked.add(posixpath.normpath(posixpath.join(page_repo_dir, target.partition("#")[0])))
    return linked


def on_files(files, config):
    root = _state["root"]
    allowed = set()
    for pattern in config["extra"].get("mount", []):
        matches = glob.glob(os.path.join(root, pattern))
        if not matches:
            log.warning("extra.mount: %s matches nothing", pattern)
        allowed.update(os.path.relpath(path, root).replace(os.sep, "/") for path in matches)
    for rel in sorted(_linked(config) & allowed):
        files.append(File(rel, root, config["site_dir"], config["use_directory_urls"]))
        _state["mounted"].add(rel)
    files.append(File.generated(config, "reference/errors.md", content=_error_reference(config)))
    _add_api(files, config)
    return files


def _add_api(files, config):
    built = os.path.join(_state["home"], ".api")
    if os.path.isdir(built):
        # Only the indexes are files of the site, so links to them check; on_post_build copies the rest as it is,
        # since Javadoc's own .md license notes would otherwise be read as pages.
        for index in API_INDEXES:
            source = os.path.join(built, index[len("api/"):])
            if os.path.exists(source):
                files.append(File.generated(config, index, abs_src_path=source))
            else:
                log.warning("docs-site/.api has no %s; run docs-site/api.sh again", index)
        _state["api"] = built
        return
    for index, title in API_INDEXES.items():
        files.append(File.generated(config, index, content=(
            "<!DOCTYPE html><html lang=\"en\"><meta charset=\"utf-8\"><title>%s</title>"
            "<p>%s is built for the published site only. Run <code>docs-site/api.sh</code> to build it here.</p>"
            "</html>\n" % (title, title))))


def _error_reference(config):
    path = os.path.join(_state["root"], config["extra"]["errors_json"])
    with open(path, encoding="utf-8") as source:
        catalog = json.load(source)
    errors = catalog["errors"]
    engines = {"xmi": "XMI", "vellum": "Vellum", "emfstore": "EMFStore", "cdo": "CDO"}
    lines = [
        "# Error codes",
        "",
        "Every engine reports a failure with one of these %d codes (SPI-07), so an application handles the same "
        "situation the same way on any engine. This page is written from "
        "[errors.json](%s) on every build of the site; the catalog itself, with the rules every engine follows, "
        "is [03-errors.md](%s)." % (len(errors), _github("docs/spec/errors.json"), _github("docs/spec/03-errors.md")),
        "",
        "In code, each code is a constant of `EDocumentError`, such as `EDocumentError.NOT_FOUND` for EDOC-101, and "
        "`EDocumentException.getError()` returns it. [Errors and warnings](../concepts/errors-and-warnings.md) "
        "explains how to handle them; [Troubleshoot with error codes](../operate/troubleshooting.md) explains how to "
        "read them in logs.",
        "",
        "**Severity.** An error stops the action. A warning asks first: the action goes on only if the warning "
        "handler answers Continue, and fails with the warning's code otherwise. Info only reports.",
        "",
    ]
    categories = []
    for error in errors:
        if error["category"] not in categories:
            categories.append(error["category"])
    for category in categories:
        members = [e for e in errors if e["category"] == category]
        hundred = members[0]["code"][len("EDOC-")]
        lines += ["## %s (%sxx)" % (category, hundred), ""]
        for error in members:
            names = ", ".join(engines.get(e, e) for e in error["engines"])
            lines += [
                "### %s %s { #%s }" % (error["code"], error["name"], error["code"].lower()),
                "",
                "| | |",
                "| --- | --- |",
                "| Severity | %s |" % error["severity"].capitalize(),
                "| Engines | %s |" % names,
                "| Message | %s |" % _cell(error["message"]),
                "| What to do | %s |" % _cell(error["recovery"]),
                "| In code | `EDocumentError.%s` |" % error["constant"],
                "",
            ]
    return "\n".join(lines)


def _github(repo_path):
    return "%s/blob/%s/%s" % (_state["repo_url"], _state["branch"], repo_path)


def _cell(text):
    return text.replace("|", "\\|")


def _rewrite(target, page_repo_dir, page_site_dir):
    if re.match(r'^[a-z][a-z0-9+.-]*:', target) or target.startswith(("#", "/")):
        return target
    path, hash_, fragment = target.partition("#")
    repo_path = posixpath.normpath(posixpath.join(page_repo_dir, path))
    pages = _state["pages"] + "/"
    if repo_path.startswith(pages):
        site_path = repo_path[len(pages):]
    elif repo_path in _state["mounted"]:
        site_path = repo_path
    elif os.path.exists(os.path.join(_state["root"], repo_path)):
        kind = "tree" if os.path.isdir(os.path.join(_state["root"], repo_path)) else "blob"
        return "%s/%s/%s/%s%s%s" % (_state["repo_url"], kind, _state["branch"], repo_path, hash_, fragment)
    else:
        return target  # the strict build reports it
    return posixpath.relpath(site_path, page_site_dir or ".") + hash_ + fragment


def _section(repo_path, name):
    full = os.path.join(_state["root"], repo_path)
    if not os.path.exists(full):
        return None
    lines, inside = [], False
    with open(full, encoding="utf-8") as source:
        for line in source:
            marker = _SECTION_LINE.search(line)
            if marker and marker.group(2) == name:
                if marker.group(1) == "start":
                    inside = True
                    continue
                return textwrap.dedent("".join(lines)).rstrip("\n") if inside else None
            if inside:
                lines.append(line.expandtabs(4))
    return None


def _check_sources(markdown, page):
    for block in _SOURCE_BLOCK.finditer(markdown):
        indent, repo_path, name, body = block.group(1), block.group(2), block.group(3), block.group(5)
        expected = _section(repo_path, name)
        if expected is None:
            log.warning("%s: no section '%s' in %s (docs:start/docs:end)", page.file.src_uri, name, repo_path)
            continue
        shown = "\n".join(_ANNOTATION.sub("", line[len(indent):] if line.startswith(indent) else line)
                          for line in body.expandtabs(4).split("\n"))
        shown = textwrap.dedent(shown).rstrip("\n")
        _state["checked"] += 1
        if shown != expected:
            log.warning("%s: the code block from %s#%s no longer matches the source; copy it again",
                        page.file.src_uri, repo_path, name)


def on_page_markdown(markdown, page, config, files):
    if page.file.src_uri == "reference/errors.md":
        return markdown  # the error reference: written here, its links already site-relative where they can be
    _check_sources(markdown, page)
    page_repo_dir = posixpath.dirname(_state["pages"] + "/" + page.file.src_uri)
    page_site_dir = posixpath.dirname(page.file.src_uri)
    out, fenced = [], False
    for line in markdown.split("\n"):
        if _FENCE.match(line):
            fenced = not fenced
        if not fenced:
            line = _MD_LINK.sub(
                lambda m: m.group(1) + m.group(2) + _rewrite(m.group(3), page_repo_dir, page_site_dir)
                + m.group(4) + m.group(5), line)
        out.append(line)
    return "\n".join(out)


_REPO_TITLE = "Opens the file in the Bindery repository on GitHub"


def on_page_content(html, page, config, files):
    """Marks each link into the repository, so it doesn't read as a page of the site."""
    prefix = re.escape(_state["repo_url"] + "/")
    return re.sub(r'<a href="(%s(?:blob|tree)/[^"]*)"' % prefix,
                  lambda m: '<a class="bd-repo" title="%s" href="%s"' % (_REPO_TITLE, m.group(1)), html)


def on_post_build(config):
    if _state.get("api"):
        shutil.copytree(_state["api"], os.path.join(config["site_dir"], "api"), dirs_exist_ok=True)
    # build.py holds this to a floor: a marker pattern that stops matching checks nothing and passes.
    log.info("checked %d code block(s) against their sources", _state["checked"])
