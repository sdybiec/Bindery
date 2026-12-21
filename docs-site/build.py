#!/usr/bin/env python3
# Copyright (c) 2026 Bindery contributors.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
"""Builds the doc site strict, then proves its checks fire. CI runs it in the spec job.

    python3 docs-site/build.py                    # the CI check
    python3 docs-site/build.py --site-dir _site   # the same, then the site itself, for the Pages workflow

1. **The build.** `mkdocs build --strict` over docs-site/mkdocs.yml, into a temporary directory. It must report
   checking at least MIN_SOURCE_BLOCKS code blocks against their sources (docs-site/hooks.py): the marker pattern is
   a parse, and a parse that stops matching checks nothing and passes. The site's copies of the brand marks must be
   the files in docs/brand/svg.
2. **The injections.** A temporary copy of docs-site/ gets one fault at a time: a code block that drifts from its
   source, a block naming a section that is gone, a link to a page that doesn't exist, an image that doesn't exist.
   Each build must fail, naming the fault, or the first half's green means nothing. Never build with -q: it hides
   warnings, and in strict mode a hidden warning doesn't fail the build.

MkDocs isn't a prerequisite of this repository, so the script provisions its own: a virtualenv under ~/.cache/bindery
(override with BINDERY_DOCS_VENV), keyed by the hash of docs-site/requirements.txt, so a pin change makes a fresh one.
The first run needs PyPI.
"""

import argparse
import filecmp
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import venv

SITE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(SITE)
REQUIREMENTS = os.path.join(SITE, "requirements.txt")
MIN_SOURCE_BLOCKS = 10

# The site's copies of the brand marks (MkDocs needs the logo inside pages/), each with its original.
BRAND_COPIES = {
    "pages/assets/bindery-mark.svg": "docs/brand/svg/bindery-mark.svg",
    "pages/assets/bindery-mark-on-ink.svg": "docs/brand/svg/bindery-mark-dark.svg",
}

FIRST = "pages/getting-started/first-document.md"
HOME = "pages/index.md"

# (name, file under docs-site/, text to replace, replacement, what the failed build must say)
INJECTIONS = [
    ("a code block drifts from its source", FIRST,
     'library.setName("Orders");', 'library.setName("Invoices");',
     "no longer matches the source"),
    ("a block names a section that is gone", FIRST,
     "#open-edit-save -->", "#no-such-section -->",
     "no section 'no-such-section'"),
    ("a link to a page that does not exist", FIRST,
     "(../concepts/addresses.md)", "(../concepts/no-such-page.md)",
     "no-such-page.md"),
    ("an image that does not exist", HOME,
     "docs/spec/architecture.svg", "docs/spec/no-such-drawing.svg",
     "no-such-drawing.svg"),
]


def fail(message):
    print("docs-site: FAIL — " + message, file=sys.stderr)
    sys.exit(1)


def python_with_mkdocs():
    with open(REQUIREMENTS, "rb") as pins:
        key = hashlib.sha256(pins.read()).hexdigest()[:12]
    home = os.environ.get("BINDERY_DOCS_VENV") or os.path.join(
        os.path.expanduser("~"), ".cache", "bindery", "docs-site-" + key)
    bindir = "Scripts" if os.name == "nt" else "bin"
    python = os.path.join(home, bindir, "python.exe" if os.name == "nt" else "python")
    stamp = os.path.join(home, "installed")
    if not os.path.exists(stamp):
        print("docs-site: provisioning MkDocs in " + home)
        venv.create(home, with_pip=True, clear=True)
        subprocess.run([python, "-m", "pip", "install", "--quiet", "--disable-pip-version-check",
                        "-r", REQUIREMENTS], check=True)
        open(stamp, "w").close()
    return python


def build(python, config, keep=None):
    """Runs a strict build of `config`, into `keep` or a temporary directory; returns (exit code, output)."""
    out = keep or tempfile.mkdtemp(prefix="bindery-docs-site-")
    try:
        env = dict(os.environ, NO_MKDOCS_2_WARNING="1", BINDERY_DOCS_ROOT=ROOT)
        run = subprocess.run([python, "-m", "mkdocs", "build", "--strict", "-f", config, "-d", out],
                             env=env, capture_output=True, text=True)
        return run.returncode, run.stdout + run.stderr
    finally:
        if keep is None:
            shutil.rmtree(out, ignore_errors=True)


def main():
    parser = argparse.ArgumentParser(description="Build the doc site strict, then prove its checks fire.")
    parser.add_argument("--site-dir", help="after every check passes, build the site into this directory")
    args = parser.parse_args()

    for copy, original in BRAND_COPIES.items():
        if not filecmp.cmp(os.path.join(SITE, copy), os.path.join(ROOT, original), shallow=False):
            fail("docs-site/%s differs from %s: copy the brand file again" % (copy, original))

    python = python_with_mkdocs()
    code, output = build(python, os.path.join(SITE, "mkdocs.yml"))
    if code != 0:
        print(output, file=sys.stderr)
        fail("the site does not build strict (see above)")
    checked = re.search(r"checked (\d+) code block\(s\) against their sources", output)
    if not checked or int(checked.group(1)) < MIN_SOURCE_BLOCKS:
        print(output, file=sys.stderr)
        fail("the build checked %s code block(s) against their sources, fewer than %d: the hook's marker pattern "
             "is checking less than the pages hold" % (checked.group(1) if checked else "no", MIN_SOURCE_BLOCKS))
    print("docs-site: builds strict; %s code blocks checked against their sources" % checked.group(1))

    for name, relative, old, new, expected in INJECTIONS:
        copy = tempfile.mkdtemp(prefix="bindery-docs-inject-")
        try:
            site = os.path.join(copy, "docs-site")
            shutil.copytree(SITE, site, ignore=shutil.ignore_patterns("site", ".api", "__pycache__"))
            target = os.path.join(site, relative)
            with open(target, encoding="utf-8") as page:
                text = page.read()
            if text.count(old) != 1:
                fail("injection '%s' did not apply: %r is not in %s exactly once, so it would test nothing"
                     % (name, old, relative))
            with open(target, "w", encoding="utf-8") as page:
                page.write(text.replace(old, new))
            code, output = build(python, os.path.join(site, "mkdocs.yml"))
            if code == 0:
                fail("injected '%s' and the strict build passed" % name)
            if expected not in output:
                print(output, file=sys.stderr)
                fail("injected '%s': the build failed, but not by naming %r" % (name, expected))
            print("docs-site: injected %s — refused, as it must be" % name)
        finally:
            shutil.rmtree(copy, ignore_errors=True)

    if args.site_dir:
        # Written last, so a site that failed any check above is never there to publish.
        code, output = build(python, os.path.join(SITE, "mkdocs.yml"), keep=os.path.abspath(args.site_dir))
        if code != 0:
            print(output, file=sys.stderr)
            fail("the site built strict a moment ago and not now")
        print("docs-site: wrote the site to " + args.site_dir)

    print("docs-site: PASS — builds strict, and all %d injections were refused" % len(INJECTIONS))


if __name__ == "__main__":
    main()
