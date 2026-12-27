#!/usr/bin/env bash
# Offline check of channel.sh: what it chooses, what it refuses, and the order it writes in.
# `gh` is a stub that records its calls and git pushes to a throwaway repository.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
fail() { echo "FAIL: $*"; exit 1; }
eq() { [ "$1" = "$2" ] || fail "$3: got '$1', wanted '$2'"; }
channel() { "$HERE/channel.sh" "$@"; }

# ---- choosing
now=1800000000
at() { date -u -d "@$((now - $1 * 3600))" +%FT%TZ; }
releases=$(jq -n --arg h1 "$(at 1)" --arg h5 "$(at 5)" --arg h6 "$(at 6)" --arg h9 "$(at 9)" '[
  {tag_name:"v1.99.0",  prerelease:false, draft:false, published_at:$h9, assets:[]},
  {tag_name:"v1.100.0", prerelease:true,  draft:false, published_at:$h9, assets:[]},
  {tag_name:"v1.101.0", prerelease:true,  draft:false, published_at:$h6, assets:[]},
  {tag_name:"v1.102.0", prerelease:true,  draft:false, published_at:$h5, assets:[{name:"withdrawn"}]},
  {tag_name:"v1.103.0", prerelease:true,  draft:false, published_at:$h1, assets:[]},
  {tag_name:"dev-v1.49.0", prerelease:true, draft:false, published_at:$h9, assets:[]}]')
eq "$(channel pick 4 $now <<< "$releases")" 1.101.0 "newest that waited, skipping withdrawn and too young"
eq "$(channel pick 0 $now <<< "$releases")" 1.103.0 "no wait"
fixed=$(jq '(.[]|select(.tag_name=="v1.101.0" or .tag_name=="v1.100.0")|.assets) |= [{name:"withdrawn"}]' <<< "$releases")
eq "$(channel pick 4 $now <<< "$fixed")" "" "a rejected candidate is not promoted while its fix waits"
eq "$(channel pick 0 $now <<< "$fixed")" 1.103.0 "the fix can still be promoted by hand"
blocked=$(jq '(.[]|select(.tag_name=="v1.101.0")|.assets) |= [{name:"blocked"}]' <<< "$releases")
eq "$(channel pick 4 $now <<< "$blocked")" 1.100.0 "blocked by the private gate"
eq "$(channel pending <<< "$(jq 'map(.published_at="2026-01-01T00:00:00Z")' <<< "$releases")" | xargs)" "1.100.0 1.101.0 1.103.0" "everything the private gate links"
eq "$(channel pick 24 $now <<< "$releases")" "" "nothing old enough"
manifest='{"versions":{"1.9.0":{},"1.99.0":{},"1.100.0":{},"2.0.0":{}},"latest":{"major1":"1.100.0","major2":"2.0.0"}}'
out=$(channel drop 1.100.0 <<< "$manifest")
eq "$(jq -c '[.latest.major1, .latest.major2, (.versions|has("1.100.0"))]' <<< "$out")" '["1.99.0","2.0.0",false]' "numeric order, other major untouched, gone from versions"

# ---- the switch
eq "$(cat "$HERE/channel.state")" off "the channel ships disabled"
eq "$(channel status)" off "status"
export CHANNEL_STATE="$T/state" CHANNEL_WORKFLOW="$T/release.yml"
for text in on 'on lib-minimum-check=' 'on because I say so'; do
  echo "$text" > "$CHANNEL_STATE"; eq "$(channel status)" off "'$text' is not a proof"
done
echo off > "$CHANNEL_STATE"
refused() { # <words> <command...>
  local words=$1; shift
  if "$@" > "$T/said" 2>&1; then fail "accepted: $*"; fi
  grep -qF "$words" "$T/said" || fail "expected '$words' from $*: $(cat "$T/said")"
}
refused "is off" channel promote 1.101.0
refused "is off" channel reject 1.101.0
mkdir -p "$T/jar/net/exylia/release/tasks"; echo x > "$T/jar/other"
jar --create --file "$T/old.jar" -C "$T/jar" other
touch "$T/jar/net/exylia/release/tasks/CheckLibMinimumTask.class"
jar --create --file "$T/new.jar" -C "$T/jar" .
echo 'gh release create "$TAG" --target x' > "$CHANNEL_WORKFLOW"
refused "no checkLibMinimum" channel enable "$T/old.jar"
refused "still publishes stable" channel enable "$T/new.jar"
printf 'gh release create --prerelease\n./update-lib-manifest.sh "$VERSION"\n' > "$CHANNEL_WORKFLOW"
refused "still writes the manifest" channel enable "$T/new.jar"
eq "$(channel status)" off "a refused enable changes nothing"
CHANNEL_WORKFLOW="$HERE/../../.github/workflows/release.yml" refused "still publishes stable" channel enable "$T/new.jar"
echo 'gh release create --prerelease' > "$CHANNEL_WORKFLOW"
channel enable "$T/new.jar" > /dev/null
eq "$(channel status)" on "enabled with every precondition"

# ---- the writes, on a copy of the scripts inside a throwaway repository
mkdir -p "$T/bin" "$T/repo/tools/release" "$T/assets"
cat > "$T/bin/gh" <<'G'
#!/usr/bin/env bash
echo "gh $*" >> "$GH_LOG"
case "$*" in
  *isPrerelease*) grep -qx "$3" <<< "$GH_CANDIDATES" && echo true || echo false ;;
  *"--json assets"*) echo "${GH_ASSET_NAMES:-ExyliaLib.jar}" ;;
  "release download"*) while [ $# -gt 0 ]; do [ "$1" != --dir ] || cp "$GH_ASSETS"/* "$2/"; shift; done ;;
esac
G
chmod +x "$T/bin/gh"
export PATH="$T/bin:$PATH" GH_LOG="$T/log" GH_ASSETS="$T/assets" GH_CANDIDATES=v1.101.0
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
echo bytes > "$T/assets/ExyliaLib-1.101.0.jar"; (cd "$T/assets" && sha256sum ExyliaLib-1.101.0.jar > ExyliaLib-1.101.0.jar.sha256)
cp "$HERE/channel.sh" "$T/repo/tools/release/"; cp "$HERE/../../update-lib-manifest.sh" "$T/repo/"
echo '{"versions":{"1.99.0":{},"1.98.0":{}},"latest":{"major1":"1.99.0"}}' > "$T/repo/lib-manifest.json"
git init -q --bare -b main "$T/origin"
(cd "$T/repo" && git init -q -b main && git add -A && git commit -qm base && git tag v1.101.0 && git remote add origin "$T/origin" && git push -q origin main)
channel() { "$T/repo/tools/release/channel.sh" "$@"; }
latest() { git -C "$T/origin" show main:lib-manifest.json | jq -r .latest.major1; }
line() { grep -nF -- "$1" "$GH_LOG" | head -1 | cut -d: -f1; }

refused "stable: use yank" channel reject 1.99.0
channel reject 1.101.0 > /dev/null; grep -q 'release upload v1.101.0 .*/withdrawn' "$GH_LOG" || fail "reject did not mark it"
GH_ASSET_NAMES=withdrawn refused "was rejected" channel promote 1.101.0
refused "not a candidate" channel promote 1.99.0
eq "$(latest)" 1.99.0 "nothing promoted so far"
: > "$GH_LOG"; channel promote 1.101.0 > "$T/said" 2>&1 || fail "promote: $(cat "$T/said")"
grep -q 'no private gate' "$T/said" || fail "a missing verdict must be said"
eq "$(latest)" 1.101.0 "promoted in the manifest"
eq "$(tail -1 "$GH_LOG")" "gh release edit v1.101.0 --prerelease=false --latest -R DiGround-s/ExyliaLib" "latest moves last"

export GH_CANDIDATES=
refused "CONFIRM=1.101.0" channel yank 1.101.0 1.99.0
echo dirty > "$T/repo/dirty"; CONFIRM=1.101.0 refused "has changes" channel yank 1.101.0 1.99.0; rm "$T/repo/dirty"
GH_CANDIDATES=v1.101.0 CONFIRM=1.101.0 refused "use reject" channel yank 1.101.0 1.99.0
echo off > "$CHANNEL_STATE"; : > "$GH_LOG"
CONFIRM=1.101.0 channel yank 1.101.0 1.99.0 > "$T/said" 2>&1 || fail "yank: $(cat "$T/said")"
eq "$(latest)" 1.99.0 "withdrawn from the manifest"
[ "$(line 'edit v1.99.0 --latest')" -lt "$(line 'edit v1.101.0 --prerelease')" ] || fail "yank must give the good one back first"
CONFIRM=1.101.0 channel yank 1.101.0 1.99.0 > "$T/said" 2>&1 || fail "yank twice: $(cat "$T/said")"
echo "ok"
