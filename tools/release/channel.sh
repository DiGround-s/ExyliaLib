#!/usr/bin/env bash
# The candidate channel: a release is born as a prerelease, which no server sees, and becomes
# stable later with the same bytes. OFF: tools/release/channel.state says so and release.yml still
# publishes every version as stable. See tools/release/README.md before turning it on.
#
#   channel.sh status                        whether the channel is on
#   channel.sh enable [gradle-plugin.jar]    turns it on, once every precondition holds
#   channel.sh pending                       candidates that could still be promoted, from
#                                            `gh api .../releases` on stdin, oldest first
#   channel.sh pick <hours> [now-epoch]      the newest of them that waited <hours>, same input
#   channel.sh reject <version>              a candidate known to be bad is never promoted;
#                                            whoever pushes its fix runs this
#   channel.sh promote <version>             candidate -> stable, for every server
#   channel.sh yank <bad> <good>             stable -> withdrawn, <good> is latest again. Works with
#                                            the channel off; asks for CONFIRM=<bad>
#   channel.sh drop <version> < manifest     the manifest without a version, on stdout
#
# Two readers, two sources: ExyliaLibUpdater follows releases/latest, the licence loader takes the
# highest key of versions{} in lib-manifest.json. Moving one without the other leaves half of the
# servers on the wrong version.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
STATE="${CHANNEL_STATE:-$HERE/channel.state}"
WORKFLOW="${CHANNEL_WORKFLOW:-$ROOT/.github/workflows/release.yml}"
REPO="${GITHUB_REPOSITORY:-DiGround-s/ExyliaLib}"
CHECK=net/exylia/release/tasks/CheckLibMinimumTask.class
die() { echo "channel.sh: $*" >&2; exit 1; }
semver() { [[ "${1:-}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "not a version: '${1:-}'"; }

# "on" alone is not enough: enable writes what it checked next to it.
is_on() { grep -Eqx 'on lib-minimum-check=[0-9a-f]{64}' "$STATE"; }
need_on() { is_on || die "the candidate channel is off (tools/release/README.md)"; }

enable() {
  local jar="${1:-$HOME/.m2/repository/net/exylia/gradle-plugin/1.0.0-local/gradle-plugin-1.0.0-local.jar}"
  [ -s "$jar" ] || die "no release plugin at $jar"
  # Without it a candidate in ~/.m2 becomes the minimum of any plugin released that day, and every
  # stable server switches that plugin off. This is the jar plugins really build with.
  unzip -l "$jar" | grep -F "$CHECK" > /dev/null \
    || die "exylia-release-tools has no checkLibMinimum in $jar: publish it first"
  grep -Eq '^[^#]*--prerelease' "$WORKFLOW" || die "release.yml still publishes stable releases: create them with --prerelease"
  ! grep -Eq '^[^#]*(update-lib-manifest|publish-modrinth|publish-builtbybit)\.sh' "$WORKFLOW" \
    || die "release.yml still writes the manifest or the stores: those steps belong to promote.yml"
  echo "on lib-minimum-check=$(sha256sum "$jar" | cut -d' ' -f1)" > "$STATE"
  echo "on. Commit $STATE together with the workflow."
}

waiting() { # <hours> <now>
  jq -r --argjson hours "$1" --argjson now "$2" '
    def triple: ltrimstr("v") | split(".") | map(tonumber);
    [ .[] | select(.draft | not) | select(.tag_name | test("^v[0-9]+\\.[0-9]+\\.[0-9]+$")) ]
    | (map(select(.prerelease | not) | .tag_name | triple) | max) as $stable
    | [ .[] | select(.prerelease)
        | select(any(.assets[]?; .name == "withdrawn" or .name == "blocked") | not)
        | select((.tag_name | triple) > $stable)
        | select(($now - (.published_at | fromdate)) >= $hours * 3600) ]
    | sort_by(.tag_name | triple) | .[].tag_name | ltrimstr("v")'
}

is_candidate() { [ "$(gh release view "v$1" -R "$REPO" --json isPrerelease --jq .isPrerelease)" = true ]; }

mark_withdrawn() { # <version>
  local dir; dir="$(mktemp -d)"
  date -u +%FT%TZ > "$dir/withdrawn"
  gh release upload "v$1" "$dir/withdrawn" --clobber -R "$REPO"
}

drop() {
  jq --arg v "$1" '
    def triple: split(".") | map(tonumber);
    del(.versions[$v]) | ($v | split(".")[0]) as $major
    | .latest["major\($major)"] = ([.versions | keys[] | select(startswith($major + "."))] | max_by(triple))'
}

clean_main() { # what follows commits, pushes and resets
  git fetch -q origin main
  [ -z "$(git status --porcelain)" ] || die "this checkout has changes: use a clean one"
  [ "$(git rev-parse HEAD)" = "$(git rev-parse FETCH_HEAD)" ] || die "this checkout is not at origin/main"
}

manifest() { # <message> <command that rewrites lib-manifest.json>
  local message=$1 attempt; shift
  for attempt in 1 2 3; do
    "$@"
    git diff --quiet -- lib-manifest.json && { echo "the manifest already says so"; return 0; }
    git add lib-manifest.json
    git commit -m "$message"
    git push origin HEAD:main && return 0
    echo "main moved (attempt $attempt): writing the manifest again on top of it"
    git fetch origin main
    git reset --hard FETCH_HEAD
  done
  die "could not push the manifest: main kept moving"
}
drop_in_place() { drop "$1" < lib-manifest.json > lib-manifest.json.tmp; mv lib-manifest.json.tmp lib-manifest.json; }

case "${1:-}" in
  status) if is_on; then echo on; else echo off; fi ;;
  enable) enable "${2:-}" ;;
  pending) waiting 0 "$(date +%s)" ;;
  pick) waiting "${2:?hours}" "${3:-$(date +%s)}" | tail -n 1 ;;
  drop) semver "${2:-}"; drop "$2" ;;
  reject)
    need_on; semver "${2:-}"
    is_candidate "$2" || die "$2 is stable: use yank"
    mark_withdrawn "$2"
    ;;
  promote)
    need_on; semver "${2:-}"; v=$2
    is_candidate "$v" || die "$v is not a candidate"
    assets="$(gh release view "v$v" -R "$REPO" --json assets --jq '.assets[].name')"
    ! grep -Eqx 'withdrawn|blocked' <<< "$assets" || die "$v was rejected"
    grep -qx linked <<< "$assets" || echo "::warning::no private gate linked $v against the shipped plugins"
    cd "$ROOT"; clean_main
    dir="$(mktemp -d)"
    gh release download "v$v" -R "$REPO" --pattern "ExyliaLib-$v.jar" --pattern "ExyliaLib-$v.jar.sha256" --dir "$dir"
    (cd "$dir" && sha256sum --check --strict "ExyliaLib-$v.jar.sha256")   # the bytes that waited, never a rebuild
    commit="$(git rev-parse "v$v^{commit}")"
    manifest "chore: point the manifest at $v" ./update-lib-manifest.sh "$v" "$dir/ExyliaLib-$v.jar" stable "$commit" "v$v"
    gh release upload "v$v" lib-manifest.json --clobber -R "$REPO"
    gh release edit "v$v" --prerelease=false --latest -R "$REPO"          # last: this is what updaters see
    ;;
  yank)
    semver "${2:-}"; semver "${3:-}"; bad=$2 good=$3
    [ "$bad" != "$good" ] || die "the same version twice"
    [ "${CONFIRM:-}" = "$bad" ] || die "this moves every server: run it again with CONFIRM=$bad"
    ! is_candidate "$bad" || die "$bad is a candidate: use reject"
    ! is_candidate "$good" || die "$good never was stable"
    cd "$ROOT"; clean_main
    gh release edit "v$good" --latest -R "$REPO"                         # first: no server downloads the bad one from here on
    mark_withdrawn "$bad"                                                # ExyliaLibUpdater drops a downloaded copy
    gh release edit "v$bad" --prerelease -R "$REPO"
    manifest "chore: withdraw $bad" drop_in_place "$bad"
    gh release upload "v$good" lib-manifest.json --clobber -R "$REPO"    # servers on an older major read it there
    echo "Servers already running $bad only move forward: revert the change and release a higher number now."
    ;;
  *) sed -n '6,20p' "$0"; exit 2 ;;
esac
