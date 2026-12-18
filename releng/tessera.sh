#!/usr/bin/env bash
#
# Copyright (c) 2026 Bindery contributors.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
#
# Builds Tessera at the commit releng/tessera.ref pins, as version 2.6.0-SNAPSHOT, and installs it into the local
# Maven repository, where releng/bindery.target finds it. Run it once before the Bindery build, and again whenever
# the pinned commit changes. The version is set here, in the build's own checkout, so that the build can never be
# mistaken for a release of Tessera.
#
# TESSERA_DIR  a checkout of Tessera to build in (default: .tessera, which mvn clean leaves alone). An existing
#              checkout is moved to the pinned commit; a missing one is cloned.
# TESSERA_URL  where to clone it from (default: https://github.com/sdybiec/EMF-Model-Partitioning.git).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
ref=$(grep -v '^#' "$root/releng/tessera.ref" | tr -d '[:space:]')
dir=${TESSERA_DIR:-$root/.tessera}
url=${TESSERA_URL:-https://github.com/sdybiec/EMF-Model-Partitioning.git}
version=2.6.0-SNAPSHOT

if [ ! -d "$dir/.git" ]; then
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" remote add origin "$url"
fi
if [ "$(git -C "$dir" rev-parse -q --verify HEAD 2>/dev/null || true)" != "$ref" ]; then
  git -C "$dir" fetch -q --depth 1 origin "$ref"
fi
# Start from the pinned commit's own pom each time, then state the snapshot version.
git -C "$dir" checkout -q --force --detach "$ref"
mvn -B -ntp -q -f "$dir/pom.xml" versions:set -DnewVersion="$version" -DgenerateBackupPoms=false
mvn -B -ntp -q -f "$dir/pom.xml" install -DskipTests -Dmaven.javadoc.skip=true -Djacoco.skip=true
echo "Tessera $ref installed into the local Maven repository as $version."
