#!/usr/bin/env bash
# Downloads the release servers run now (releases/latest, never a prerelease) and prints its path.
#   tools/compat/fetch-stable.sh <empty-dir>
set -euo pipefail
dir=${1:?usage: $0 <dir>}
repo="${GITHUB_REPOSITORY:-DiGround-s/ExyliaLib}"
tag="$(gh api "repos/$repo/releases/latest" --jq .tag_name)"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "releases/latest is not a stable version: '$tag'" >&2; exit 3; }
jar="ExyliaLib-${tag#v}.jar"
mkdir -p "$dir"
gh release download "$tag" -R "$repo" --pattern "$jar" --pattern "$jar.sha256" --dir "$dir" --clobber
(cd "$dir" && sha256sum --check --strict "$jar.sha256") >&2
echo "$dir/$jar"
