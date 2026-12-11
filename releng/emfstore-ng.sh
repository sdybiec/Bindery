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
# Builds the EMFStore-NG bundles the Vellum engine needs, at the commit releng/emfstore-ng.ref pins, and
# installs them into the local Maven repository, where releng/bindery.target finds them. Run it once
# before the Bindery build, and again whenever the pinned commit changes.
#
# EMFSTORE_NG_DIR  a checkout of EMFStore-NG to build in (default: .emfstore-ng, which mvn clean leaves alone). An existing
#                  checkout is moved to the pinned commit; a missing one is cloned.
# EMFSTORE_NG_URL  where to clone it from (default: https://github.com/sdybiec/EMFStore-NG.git). The
#                  repository is private, so cloning needs credentials Git can use.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
ref=$(grep -v '^#' "$root/releng/emfstore-ng.ref" | tr -d '[:space:]')
dir=${EMFSTORE_NG_DIR:-$root/.emfstore-ng}
url=${EMFSTORE_NG_URL:-https://github.com/sdybiec/EMFStore-NG.git}

if [ ! -d "$dir/.git" ]; then
  mkdir -p "$dir"
  git -C "$dir" init -q
  git -C "$dir" remote add origin "$url"
fi
if [ "$(git -C "$dir" rev-parse -q --verify HEAD 2>/dev/null || true)" != "$ref" ]; then
  git -C "$dir" fetch -q --depth 1 origin "$ref"
  git -C "$dir" checkout -q --detach "$ref"
fi

# The client the engine uses, and the server its tests start in process (with H2, which Maven brings).
mvn -B -ntp -q -f "$dir/pom.xml" -pl repository-clientkit-emf,repository-server -am install -DskipTests
echo "EMFStore-NG $ref installed into the local Maven repository."
