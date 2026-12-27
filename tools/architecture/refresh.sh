#!/usr/bin/env bash
# Rewrites one contract baseline from the current code, on purpose, and shows the diff. Normal test runs never write.
#   refresh.sh modules         forget module debt that is gone; never adds any
#   refresh.sh modules-accept  rewrite the module debt with whatever the code does now
#   refresh.sh yaml            menu fingerprints
#   refresh.sh data            tables, config keys, Redis names, data files
set -euo pipefail
cd "$(dirname "$0")/../.."
case "${1:-}" in
  modules)        var=EXYLIA_MODULE_BASELINE=shrink; test=architecture.ModuleRatchetTest; file=tools/architecture/module-baseline.json ;;
  modules-accept) var=EXYLIA_MODULE_BASELINE=accept; test=architecture.ModuleRatchetTest; file=tools/architecture/module-baseline.json ;;
  yaml)           var=EXYLIA_YAML_BASELINE=write; test=ui.YamlContractTest; file=src/test/resources/contracts/yaml-golden.tsv ;;
  data)           var=EXYLIA_DATA_BASELINE=write; test=architecture.DataContractTest; file=src/test/resources/contracts/data.txt ;;
  *) sed -n '2,6p' "$0"; exit 2 ;;
esac
before=$(mktemp); trap 'rm -f "$before"' EXIT
[ -f "$file" ] && cp "$file" "$before"
status=0
env "$var" ./gradlew cleanTest test --tests "net.exylia.lib.$test" -q --console=plain || status=$?
diff -u --label "$file (before)" --label "$file" "$before" "$file" && echo "no change in $file" || true
exit $status
