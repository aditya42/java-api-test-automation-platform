#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
scope=core
if [[ ${1:-} == --full ]]; then scope=full; fi
python3 tools/failure_analytics.py "$@"
test -d target/allure-results
if command -v allure >/dev/null; then
  command_line=(allure)
else
  command_line=(npx --yes --package=allure-commandline@2.34.1 allure)
fi
"${command_line[@]}" generate target/allure-results -o target/allure-report --clean
"${command_line[@]}" generate target/allure-results -o target/standalone --clean --single-file
mkdir -p ".quality-cache/$scope/allure-history"
cp -R target/allure-report/history/. ".quality-cache/$scope/allure-history/"
