#!/usr/bin/env bash
# Rewrites consumers.used from the plugin jars found under some folders, every version of each:
# servers run old ones. Run it now and then on a machine that has them, and after a new plugin.
#
#   tools/compat/update-used.sh <ExyliaLib.jar> <dir>...
#
# Only Exylia*.jar, loaders left out (they hold no plugin classes); a jar that names nothing of the
# library is reported and ignored. The result holds counts and library symbols, no plugin names.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ $# -ge 2 ] || { echo "usage: $0 <ExyliaLib.jar> <dir>..." >&2; exit 2; }
lib=$1; shift
list="$(mktemp)"; trap 'rm -f "$list" "$list.used"' EXIT
find "$@" -name 'Exylia*.jar' -size +0 -not -path '*/.paper-remapped/*' \
  -not -name 'ExyliaLib*' -not -iname '*loader*' -not -name '*-sources.jar' -not -name '*-javadoc.jar' -not -name '*-thin.jar' -print0 \
  | while IFS= read -r -d '' jar; do
      # Reads the whole listing: under pipefail, grep -q would turn a match into a failure.
      if unzip -l "$jar" 2>/dev/null | grep 'net/exylia/' > /dev/null; then sha256sum "$jar"; fi
    done | sort -u -k1,1 | cut -c67- > "$list"
[ -s "$list" ] || { echo "no plugin jars under: $*" >&2; exit 3; }
mapfile -t jars < "$list"
java -Xmx2g "$HERE/LibCompat.java" used "$lib" "${jars[@]}" > "$list.used"
mv "$list.used" "$HERE/consumers.used"
chmod 644 "$HERE/consumers.used"
echo "consumers.used: $(wc -l < "$HERE/consumers.used") symbols from ${#jars[@]} jars"
