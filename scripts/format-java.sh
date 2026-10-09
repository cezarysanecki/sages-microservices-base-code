#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

case "${1:-}" in
  "") action=apply ;;
  --check) action=check ;;
  *)
    echo "Usage: bash scripts/format-java.sh [--check]" >&2
    exit 2
    ;;
esac

if (( $# > 1 )); then
  echo "Usage: bash scripts/format-java.sh [--check]" >&2
  exit 2
fi

mvn -B -N "spotless:$action"

git ls-files --cached --others --exclude-standard -- '*.java' | java scripts/VerifyJavaLayout.java --sources
