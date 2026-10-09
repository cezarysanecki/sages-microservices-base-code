#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
base=${DEBEZIUM_URL:-http://localhost:8085}
# PUT creates the connector or updates its persisted configuration.
jq '.config' config/debezium/order-connector.json | curl --fail-with-body -sS \
  -X PUT "$base/connectors/order-cdc/config" -H 'Content-Type: application/json' --data-binary @-
curl --fail-with-body -sS "$base/connectors/order-cdc/status"
