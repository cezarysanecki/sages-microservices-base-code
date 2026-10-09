#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
docker compose -f compose-logs.yml config --quiet
jq -e '.policy.states | length == 3' policy.json > /dev/null
jq -e '.template.mappings.dynamic == false' template.json > /dev/null
