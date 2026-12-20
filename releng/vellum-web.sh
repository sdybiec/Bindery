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
# Builds what Bindery's browser Vellum engine (web-vellum/) needs from Vellum, at the commit
# releng/vellum-web.ref pins: Vellum's merge engine transpiled to JavaScript (vellum-engine-mergecore), and the
# @emf-vellum/client, @emf-vellum/testkit and @emf-vellum/sapwood packages, which web-vellum/package.json links by path. Run it
# once before `npm ci --prefix web-vellum`, and again whenever the pinned commit changes. Needs Java 21, Maven and
# Node.js 22.18 or later.
#
# VELLUM_DIR  a checkout of Vellum to build in (default: .vellum). An existing checkout is moved to the
#                  pinned commit; a missing one is cloned.
# VELLUM_URL  where to clone it from (default: https://github.com/sdybiec/Vellum.git).
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
ref=$(grep -v '^#' "$root/releng/vellum-web.ref" | tr -d '[:space:]')
dir=${VELLUM_DIR:-$root/.vellum}
url=${VELLUM_URL:-https://github.com/sdybiec/Vellum.git}

if [ ! -d "$dir/.git" ]; then
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" remote add origin "$url"
fi
if [ "$(git -C "$dir" rev-parse -q --verify HEAD 2>/dev/null || true)" != "$ref" ]; then
  git -C "$dir" fetch -q --depth 1 origin "$ref"
fi
git -C "$dir" checkout -q --force --detach "$ref"

# The engine, transpiled with J2CL. It needs no other module installed: it compiles their sources itself.
mvn -B -ntp -q -f "$dir/pom.xml" -Pweb-engine-mergecore -pl vellum-engine-mergecore clean package -DskipTests
# The client, then the testkit built against it, then the binding's own dependencies.
for package in client testkit; do
  npm --prefix "$dir/vellum-$package-web" ci --no-audit --no-fund --loglevel=error
  npm --prefix "$dir/vellum-$package-web" run build --silent
done
npm --prefix "$dir/vellum-sapwood-web" ci --no-audit --no-fund --loglevel=error
echo "Vellum $ref built for web-vellum in $dir."
