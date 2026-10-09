#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
docker compose -f compose-telemetry.yml config --quiet
docker run --rm --entrypoint /bin/promtool -v "$PWD/otel:/etc/prometheus:ro" prom/prometheus:v3.15.0 check rules /etc/prometheus/rules.yml
docker run --rm --entrypoint /bin/promtool -v "$PWD/otel:/etc/prometheus:ro" prom/prometheus:v3.15.0 test rules /etc/prometheus/rules-test.yml
