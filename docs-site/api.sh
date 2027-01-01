#!/usr/bin/env bash
# Copyright (c) 2026 Bindery contributors.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# https://www.eclipse.org/legal/epl-2.0/
#
# SPDX-License-Identifier: EPL-2.0
#
# Builds the doc site's API reference into docs-site/.api/, which docs-site/hooks.py serves under api/:
#   api/java/         Javadoc for the bundles applications use (BUNDLES below)
#   api/web/          TypeDoc for @humanfactor/bindery-web
#   api/web-vellum/   TypeDoc for @humanfactor/bindery-web-vellum
#
# Needs, run from anywhere in the repository:
#   - a Maven build that installed Bindery's bundles (mvn -DskipTests install), for the Java classpath;
#   - Node.js 22.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/docs-site/.api"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# The bundles an application builds against. Tests, examples and the feature aren't API.
BUNDLES=(
  com.humanfactor.emf.bindery.core
  com.humanfactor.emf.bindery.keys
  com.humanfactor.emf.bindery.ui
  com.humanfactor.emf.bindery.codegen
  com.humanfactor.emf.bindery.engine.xmi
  com.humanfactor.emf.bindery.engine.vellum
  com.humanfactor.emf.bindery.engine.vellum.ui
  com.humanfactor.emf.bindery.engine.cdo
  com.humanfactor.emf.bindery.engine.cdo.offline
  com.humanfactor.emf.bindery.engine.cdo.server
  com.humanfactor.emf.bindery.engine.cdo.ui
  com.humanfactor.emf.bindery.engine.emfstore
)

rm -rf "$out"
mkdir -p "$out"

# --- Java -----------------------------------------------------------------------------------------------------------
# Each bundle's compile classpath, as Tycho resolves it from the target platform.
modules="$(IFS=,; echo "${BUNDLES[*]}")"
(cd "$root" && mvn -B -ntp -q dependency:build-classpath -pl "$modules" -Dmdep.outputFile=target/api-classpath.txt)

classpath=""
sources=()
for bundle in "${BUNDLES[@]}"; do
  # The bundle's own jar is on the others' classpaths; its sources are documented instead.
  entries="$(tr ':' '\n' < "$root/$bundle/target/api-classpath.txt" | grep -v '/com\.humanfactor\.emf\.bindery\.' || true)"
  classpath="$classpath:$(echo "$entries" | paste -sd: -)"
  # The source folders Tycho compiles: build.properties' source.. entries.
  folders="$(python3 - "$root/$bundle/build.properties" <<'EOF'
import re, sys
text = re.sub(r"\\\n\s*", "", open(sys.argv[1], encoding="utf-8").read())
for line in text.splitlines():
    key, _, value = line.partition("=")
    if key.strip() == "source..":
        print("\n".join(v.strip().rstrip("/") for v in value.split(",") if v.strip()))
EOF
)"
  for folder in $folders; do
    sources+=("$root/$bundle/$folder")
  done
done
classpath="$(echo "${classpath#:}" | tr ':' '\n' | awk 'NF && !seen[$0]++' | paste -sd: -)"

# Every package but internal ones, which other packages may use but applications don't.
sourcepath="$(IFS=:; echo "${sources[*]}")"
internal="$(find "${sources[@]}" -type d -name internal | while read -r dir; do
  for folder in "${sources[@]}"; do
    case "$dir" in "$folder"/*) echo "${dir#"$folder"/}" | tr / .;; esac
  done
done | sort -u | paste -sd: -)"
javadoc -quiet -Xdoclint:none -encoding UTF-8 -docencoding UTF-8 -charset UTF-8 \
  -d "$out/java" -classpath "$classpath" -sourcepath "$sourcepath" \
  -subpackages com.humanfactor.emf.bindery ${internal:+-exclude "$internal"} \
  -doctitle "Bindery API" -windowtitle "Bindery API" \
  -header "<b>Bindery</b>" -bottom "EMF Bindery &middot; Eclipse Public License 2.0" \
  -group "Core" "com.humanfactor.emf.bindery.core*:com.humanfactor.emf.bindery.keys*" \
  -group "Engines" "com.humanfactor.emf.bindery.engine*" \
  -group "Eclipse UI and code generation" "com.humanfactor.emf.bindery.ui*:com.humanfactor.emf.bindery.codegen*"

# --- TypeScript -----------------------------------------------------------------------------------------------------
typedoc() {
  local package="$1" name="$2"
  (cd "$root/$package" && npm ci --no-audit --no-fund --loglevel=error)
  cat > "$work/tsconfig-$package.json" <<EOF
{
  "compilerOptions": {
    "target": "ES2022",
    "lib": ["ES2022", "DOM", "DOM.Iterable", "WebWorker"],
    "module": "ESNext",
    "moduleResolution": "Bundler",
    "strict": true,
    "noEmit": true,
    "allowImportingTsExtensions": true,
    "skipLibCheck": true,
    "types": []
  },
  "include": ["$root/$package/src"]
}
EOF
  (cd "$root/$package" && npx --yes -p typescript@5.9 -p typedoc@0.28 typedoc \
    --tsconfig "$work/tsconfig-$package.json" --entryPoints src/index.ts --out "$out/$package" \
    --name "$name" --readme none --skipErrorChecking --excludeInternal --disableSources --logLevel Warn)
}
typedoc web "@humanfactor/bindery-web"
typedoc web-vellum "@humanfactor/bindery-web-vellum"
typedoc web-emfstore "@humanfactor/bindery-web-emfstore"

echo "api.sh: wrote $(find "$out" -name '*.html' | wc -l) pages to $out"
