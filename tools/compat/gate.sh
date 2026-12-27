#!/usr/bin/env bash
# Refuses a release that would break plugin jars already installed on servers: they are compiled
# against older versions and the library updates itself under them.
#
#   tools/compat/gate.sh <candidate.jar> <last-stable.jar>
#
# It also refuses code the oldest supported server cannot run (check-compat.sh, which downloads that
# server API the first time).
#
# Exit 0: it may be released. Anything else: it may not, whether something breaks (1) or the
# check could not be made (3). A deliberate break needs its exact line and a reason in
# allowed-breaks.txt, in the commit that breaks.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
die() { echo "CANNOT CHECK: $*" >&2; exit 3; }
[ $# -eq 2 ] || die "usage: $0 <candidate.jar> <last-stable.jar>"
candidate=$1 stable=$2

version() { # what the jar says it is
  local yml
  [ -s "$1" ] || die "missing or empty: $1"
  yml="$(unzip -p "$1" plugin.yml)" || die "not a plugin jar: $1"
  grep -qx 'name: ExyliaLib' <<< "$yml" || die "not ExyliaLib: $1"
  sed -nE "s/^version: *['\"]?([^'\"]+)['\"]?\$/\1/p" <<< "$yml"
}
from="$(version "$stable")"
to="$(version "$candidate")"
[ -n "$from" ] && [ -n "$to" ] || die "a jar declares no version"
! cmp -s "$candidate" "$stable" || die "both jars are the same file: nothing would be compared"

# The oldest server. An exception is one finding, never a whole class: guarded code grows.
exceptions="$HERE/server-allow.txt"
[ -f "$exceptions" ] || die "missing $exceptions"
if loose="$(grep -vE '^[[:space:]]*(#|$)' "$exceptions" | grep -vE '^net\.exylia\.lib\.[^ *]+: [^#*]+[^ #*] +# *[^ ]')"; then
  die "server-allow.txt: not an exact finding with its reason after a #: $loose"
fi

echo "ExyliaLib $to against $from, what servers run"
status=0
java "$HERE/LibCompat.java" diff --used "$HERE/consumers.used" --allow "$HERE/allowed-breaks.txt" "$stable" "$candidate" || status=$?
case $status in
  0) echo "PASS: plugins compiled against $from keep working" ;;
  4) echo "REFUSED: fix each BREAK above, or allow it in tools/compat/allowed-breaks.txt" ;;
  *) die "LibCompat did not finish (exit $status)" ;;
esac

server=0
said="$("$HERE/check-compat.sh" --allow "$exceptions" "$candidate")" || server=$?
[ -z "$said" ] || printf '%s\n' "$said"
case $server in
  0) echo "PASS: nothing the oldest server lacks" ;;
  1) # Java answers 1 as well when it cannot run the check; then nothing was found.
    grep -v '^STALE' <<< "$said" | grep . > /dev/null || die "CompatCheck did not finish"
    echo "REFUSED: guard each line above and move it to a @RequiresServer class, or list it in tools/compat/server-allow.txt" ;;
  5) die "no server API to check against (see above); nothing was found wrong" ;;
  *) die "CompatCheck did not finish (exit $server)" ;;
esac
[ $status = 0 ] && [ $server = 0 ] || exit 1
