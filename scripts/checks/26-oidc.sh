#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
# Alternate packaging keeps the verified JWT jars intact.
log=.verification/oidc.log
if ! mvn -B -pl order-service,payments-service,product-service,api-gateway \
  -Dquarkus.profile=prod,oidc -Dauth.extension=quarkus-oidc -Dquarkus.package.output-directory=oidc \
  -DskipTests -DskipITs package > "$log" 2>&1; then
  tail -n 80 "$log"
  exit 1
fi
if ! mvn -B -f system-tests/pom.xml -Dit.test=AuthIT -Dtraining.auth.mode=oidc \
  -Dtraining.auth.jar-folder=oidc verify >> "$log" 2>&1; then
  tail -n 100 "$log"
  exit 1
fi
echo 'OIDC: real Keycloak discovery, JWT verification, roles, ownership and gateway propagation passed.'
