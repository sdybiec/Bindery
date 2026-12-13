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
# Builds the Sapwood packages the interop check needs (@sapwood/core and @sapwood/xmi), at the commit
# releng/sapwood.ref pins. Needs Node.js 22 or later. Run it once before tools/sapwood/interop.mjs, and again
# whenever the pinned commit changes.
#
# SAPWOOD_DIR  a checkout of Sapwood to build in (default: .sapwood, which mvn clean leaves alone). An existing
#              checkout is moved to the pinned commit; a missing one is cloned.
# SAPWOOD_URL  where to clone it from (default: https://github.com/sdybiec/Sapwood.git). Sapwood is private,
#              so cloning needs Git credentials that can read it.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
ref=$(grep -v '^#' "$root/releng/sapwood.ref" | tr -d '[:space:]')
dir=${SAPWOOD_DIR:-$root/.sapwood}
url=${SAPWOOD_URL:-https://github.com/sdybiec/Sapwood.git}

if [ ! -d "$dir/.git" ]; then
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" remote add origin "$url"
fi
if [ "$(git -C "$dir" rev-parse -q --verify HEAD 2>/dev/null || true)" != "$ref" ]; then
  git -C "$dir" fetch -q --depth 1 origin "$ref"
  git -C "$dir" checkout -q --detach "$ref"
fi

(cd "$dir" && npm ci --no-audit --no-fund --loglevel=error && npm run -s build -w @sapwood/core && npm run -s build -w @sapwood/xmi)
echo "Sapwood $ref built in $dir."
