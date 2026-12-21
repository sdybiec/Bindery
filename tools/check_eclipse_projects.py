#!/usr/bin/env python3
# Copyright (c) 2026 Bindery contributors.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
"""Checks that Eclipse can import every bundle the Maven build has.

The README's Eclipse import (File > Import > Existing Projects into Workspace) finds a bundle only by its
.project file, and the IDE compiles it from .classpath, so a bundle without them builds with Maven and is
silently missing in Eclipse. For each plug-in module of the root pom.xml this checks:

- .project names the module's folder and has the PDE plug-in and Java natures;
- .classpath has the Java 21 and plug-in dependency containers, and the source folders build.properties
  lists under source.. (the ones Tycho compiles);
- .settings pins Java 21 and UTF-8, as Tycho compiles.

It also checks the Oomph setup (releng/Bindery.setup): Oomph finds the target platform by name only among
workspace projects, so releng/.project must exist and the setup must name releng/bindery.target's target.

Run from the repository root: python3 tools/check_eclipse_projects.py. Exits 1 and names each problem.
"""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

JRE = "org.eclipse.jdt.launching.JRE_CONTAINER/org.eclipse.jdt.internal.debug.ui.launcher.StandardVMType/JavaSE-21"
PLUGINS = "org.eclipse.pde.core.requiredPlugins"
NATURES = {"org.eclipse.pde.PluginNature", "org.eclipse.jdt.core.javanature"}
JDT_PREFS = {
    "org.eclipse.jdt.core.compiler.compliance": "21",
    "org.eclipse.jdt.core.compiler.source": "21",
    "org.eclipse.jdt.core.compiler.codegen.targetPlatform": "21",
}
POM = "{http://maven.apache.org/POM/4.0.0}"


def modules(root: Path) -> list[Path]:
    pom = ET.parse(root / "pom.xml").getroot()
    return [root / m.text.strip() for m in pom.iter(f"{POM}module")]


def source_folders(build_properties: Path) -> list[str]:
    text = re.sub(r"\\\n\s*", "", build_properties.read_text(encoding="utf-8"))
    for line in text.splitlines():
        key, _, value = line.partition("=")
        if key.strip() == "source..":
            return [entry.strip().rstrip("/") for entry in value.split(",") if entry.strip()]
    return []


def prefs(path: Path) -> dict[str, str]:
    if not path.is_file():
        return {}
    pairs = (line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines() if "=" in line)
    return {key.strip(): value.strip() for key, value in pairs}


def check(module: Path, root: Path) -> list[str]:
    name = module.relative_to(root).as_posix()
    problems: list[str] = []
    project = module / ".project"
    if not project.is_file():
        return [f"{name}: no .project, so Eclipse's import skips it"]
    description = ET.parse(project).getroot()
    if description.findtext("name") != module.name:
        problems.append(f"{name}: .project is named {description.findtext('name')!r}, not {module.name!r}")
    natures = {nature.text for nature in description.iter("nature")}
    if not NATURES <= natures:
        problems.append(f"{name}: .project lacks the natures {sorted(NATURES - natures)}")
    classpath = module / ".classpath"
    if not classpath.is_file():
        return problems + [f"{name}: no .classpath"]
    entries = ET.parse(classpath).getroot().findall("classpathentry")
    containers = {entry.get("path") for entry in entries if entry.get("kind") == "con"}
    for container in (JRE, PLUGINS):
        if container not in containers:
            problems.append(f"{name}: .classpath lacks {container}")
    sources = [entry.get("path").rstrip("/") for entry in entries if entry.get("kind") == "src"]
    built = source_folders(module / "build.properties")
    if sorted(sources) != sorted(built):
        problems.append(f"{name}: .classpath source folders {sources} differ from build.properties source.. {built}")
    jdt = prefs(module / ".settings" / "org.eclipse.jdt.core.prefs")
    for key, value in JDT_PREFS.items():
        if jdt.get(key) != value:
            problems.append(f"{name}: .settings/org.eclipse.jdt.core.prefs should set {key}={value}")
    if prefs(module / ".settings" / "org.eclipse.core.resources.prefs").get("encoding/<project>") != "UTF-8":
        problems.append(f"{name}: .settings/org.eclipse.core.resources.prefs should set encoding/<project>=UTF-8")
    return problems


def check_setup(root: Path) -> list[str]:
    setup = root / "releng" / "Bindery.setup"
    if not setup.is_file():
        return []
    problems: list[str] = []
    if not (root / "releng" / ".project").is_file():
        problems.append("releng: no .project, so Oomph's import leaves out bindery.target")
    target = ET.parse(root / "releng" / "bindery.target").getroot().get("name")
    xsi = "{http://www.w3.org/2001/XMLSchema-instance}type"
    named = [task.get("name") for task in ET.parse(setup).getroot().iter("setupTask")
             if task.get(xsi) == "pde:TargetPlatformTask"]
    if named != [target]:
        problems.append(f"releng/Bindery.setup: its target platform task names {named}, not {target!r}")
    return problems


def main() -> int:
    root = Path.cwd()
    problems: list[str] = check_setup(root)
    checked = 0
    for module in modules(root):
        if (module / "META-INF" / "MANIFEST.MF").is_file():
            checked += 1
            problems += check(module, root)
    for problem in problems:
        print(f"::error::{problem}")
    print(f"{checked} plug-in projects checked, {len(problems)} problem(s).")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
