#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
fixture=order-service/src/main/java/pl/sages/order/domain/order/ControlledBoundaryViolation.java
[[ ! -e "$fixture" ]] || {
  echo 'Fixture already exists'
  exit 1
}
report=.verification/architecture-experiment
mkdir -p "$report"
trap 'rm -f "$fixture"' EXIT
measure() {
  mvn -B -f order-service/pom.xml clean test -Dtest=ArchitectureMetricsTest > "$report/$1.log" 2>&1
  mkdir -p "$report/$1"
  cp order-service/target/architecture-metrics/* "$report/$1/"
}
measure baseline
cat > "$fixture" << 'JAVA'
package pl.sages.order.domain.order;
import pl.sages.order.infrastructure.web.OrderResource;
public class ControlledBoundaryViolation {
    private OrderResource adapter;
}
JAVA
measure violation
rm "$fixture"
measure restored
cmp "$report/baseline/components.csv" "$report/restored/components.csv"
cmp "$report/baseline/summary.txt" "$report/restored/summary.txt"
if cmp -s "$report/baseline/components.csv" "$report/violation/components.csv"; then
  echo 'Violation did not change component dependencies'
  exit 1
fi
cat "$report/baseline/components.csv" "$report/violation/components.csv"
echo 'Baseline restored. Logs: .verification/architecture-experiment/'
