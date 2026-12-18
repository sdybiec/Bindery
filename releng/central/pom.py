#!/usr/bin/env python3
"""The POMs Bindery publishes to Maven Central (docs/spec/00-overview.md, Maven Central).

Tycho's own consumer POM leaves out requirements it can't trace to a Maven artifact and has no URL, license,
developers or SCM, so the central profile replaces it with the one this script writes from the bundle's manifest:

  pom.py modules                       the bundles to publish, comma-separated, for mvn -pl
  pom.py check [--online]              every listed bundle's requirements map to Maven artifacts that are
                                       themselves published (listed here) or, with --online, found on Central
  pom.py write DIR VERSION OUT         write the POM of the bundle in DIR, at VERSION, over OUT (Tycho's)

Requirements are mapped through dependencies.properties; a bundle listed in bundles.txt maps to
com.humanfactor.emf:<symbolic name> at the version being published. A requirement that maps to nothing
stops the build, unless it is optional, in which case it is left out of the POM.
"""
import os
import re
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
GROUP = "com.humanfactor.emf"
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def published():
    with open(os.path.join(HERE, "bundles.txt")) as f:
        return [l.strip() for l in f if l.strip() and not l.startswith("#")]


def mapping():
    result = {}
    with open(os.path.join(HERE, "dependencies.properties")) as f:
        for line in f:
            line = line.strip()
            if line and not line.startswith("#"):
                key, value = (p.strip() for p in line.split("=", 1))
                result[key] = value
    return result


def manifest(bundle_dir):
    with open(os.path.join(bundle_dir, "META-INF", "MANIFEST.MF")) as f:
        text = re.sub(r"\r?\n ", "", f.read())
    headers = {}
    for line in text.splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip()] = v.strip()
    return headers


def clauses(value):
    """Split a manifest header into (name, attributes) at commas outside quotes."""
    parts, cur, quoted = [], "", False
    for ch in value or "":
        if ch == '"':
            quoted = not quoted
        if ch == "," and not quoted:
            parts.append(cur)
            cur = ""
        else:
            cur += ch
    if cur.strip():
        parts.append(cur)
    return [(p.split(";")[0].strip(), p) for p in parts]


def localized(bundle_dir, value):
    if value and value.startswith("%"):
        path = os.path.join(bundle_dir, "plugin.properties")
        if os.path.exists(path):
            with open(path) as f:
                for line in f:
                    if "=" in line and line.split("=", 1)[0].strip() == value[1:]:
                        return line.split("=", 1)[1].strip()
    return value


def dependencies(bundle_dir, version):
    """[(groupId, artifactId, version, optional)] for the bundle's requirements; raises on one that maps to nothing."""
    h = manifest(bundle_dir)
    table, own = mapping(), set(published())
    deps, missing = [], []
    for header, prefix in (("Require-Bundle", ""), ("Import-Package", "package.")):
        for name, clause in clauses(h.get(header)):
            optional = "resolution:=optional" in clause.replace(" ", "")
            if name in own:
                deps.append((GROUP, name, version, optional))
            elif prefix + name in table:
                g, a, v = table[prefix + name].split(":")
                deps.append((g, a, v, optional))
            elif not optional:
                missing.append(prefix + name)
    if missing:
        raise SystemExit(f"{os.path.basename(bundle_dir)}: no Maven artifact for {', '.join(missing)}; "
                         f"map it in releng/central/dependencies.properties or leave the bundle unpublished")
    return deps


def parent():
    root = ET.parse(os.path.join(ROOT, "pom.xml")).getroot()
    def text(path):
        e = root.find(path, NS)
        return e.text.strip() if e is not None and e.text else ""
    def block(tag):
        e = root.find("m:" + tag, NS)
        s = ET.tostring(e, encoding="unicode", default_namespace=NS["m"])
        return re.sub(r' xmlns="[^"]*"', "", s)
    ET.register_namespace("", NS["m"])
    return text("m:description"), text("m:url"), [block(t) for t in ("licenses", "developers", "scm")]


def write(bundle_dir, version, out):
    if not os.path.exists(out):
        raise SystemExit(f"{out} is missing: the POM Tycho deploys is no longer where the central profile expects it")
    h = manifest(bundle_dir)
    bsn = h["Bundle-SymbolicName"].split(";")[0].strip()
    name = localized(bundle_dir, h.get("Bundle-Name", bsn))
    description, url, blocks = parent()
    deps = dependencies(bundle_dir, version)
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<project xmlns="http://maven.apache.org/POM/4.0.0" '
             'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" '
             'xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">',
             "  <modelVersion>4.0.0</modelVersion>",
             f"  <groupId>{GROUP}</groupId>",
             f"  <artifactId>{bsn}</artifactId>",
             f"  <version>{escape(version)}</version>",
             "  <packaging>jar</packaging>",
             f"  <name>{escape(name)}</name>",
             f"  <description>{escape(name)}: part of EMF Bindery. {escape(description)}</description>",
             f"  <url>{escape(url)}</url>"]
    lines += ["  " + b.strip() for b in blocks]
    if deps:
        lines.append("  <dependencies>")
        for g, a, v, optional in deps:
            lines += ["    <dependency>", f"      <groupId>{g}</groupId>", f"      <artifactId>{a}</artifactId>",
                      f"      <version>{escape(v)}</version>"]
            if optional:
                lines.append("      <optional>true</optional>")
            lines.append("    </dependency>")
        lines.append("  </dependencies>")
    lines.append("</project>")
    with open(out, "w") as f:
        f.write("\n".join(lines) + "\n")


def on_central(g, a, v):
    url = f"https://repo1.maven.org/maven2/{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom"
    for attempt in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, method="HEAD"), timeout=30):
                return True
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return False
            if e.code != 429:
                raise
        time.sleep(5 * (attempt + 1))
    raise SystemExit(f"Central kept refusing {url}; try again later")


def check(online):
    own = set(published())
    external = set()
    for bsn in published():
        bundle_dir = os.path.join(ROOT, bsn)
        if not os.path.isdir(bundle_dir):
            raise SystemExit(f"bundles.txt lists {bsn}, which is not a bundle in this repository")
        for g, a, v, optional in dependencies(bundle_dir, "0"):
            if g != GROUP or a not in own:
                external.add((g, a, v))
        print(f"{bsn}: ok")
    if online:
        absent = [f"{g}:{a}:{v}" for g, a, v in sorted(external) if not on_central(g, a, v)]
        if absent:
            raise SystemExit("not on Maven Central: " + ", ".join(absent))
        print(f"{len(external)} dependencies found on Maven Central")


if __name__ == "__main__":
    args = sys.argv[1:]
    if args[:1] == ["modules"]:
        print(",".join(published()))
    elif args[:1] == ["check"]:
        check("--online" in args)
    elif args[:1] == ["write"] and len(args) == 4:
        write(*args[1:])
    else:
        raise SystemExit(__doc__)
