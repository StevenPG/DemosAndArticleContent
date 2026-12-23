#!/usr/bin/env bash
# Prints what the last ./gradlew test run measured. Usage: scripts/show-evidence.sh
set -euo pipefail
cd "$(dirname "$0")/.."
for module in batch5-job batch6-job upgrade-test; do
  echo "== $module"
  if [ -f "$module/build/evidence.txt" ]; then
    cat "$module/build/evidence.txt"
  else
    echo "(no evidence yet, run ./gradlew test)"
  fi
  echo
done
