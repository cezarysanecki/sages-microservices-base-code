#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .verification

git ls-files --cached --others --exclude-standard -- '*.java' | java scripts/VerifyJavaLayout.java --sources
stage=$(git branch --show-current)
if ! mvn -B clean verify "$@" > ".verification/${stage}.log" 2>&1; then
  tail -n 100 ".verification/${stage}.log"
  exit 1
fi
cat ".verification/${stage}.log"
docker compose config --quiet
for check in scripts/checks/*.sh; do
  if [[ -f "$check" ]]; then bash "$check"; fi
done
git diff --check
