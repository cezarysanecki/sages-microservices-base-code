#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
root=$PWD
image=bufbuild/buf:1.73.0
report=.verification/protobuf
mkdir -p "$report"
cmp payments-service/src/main/proto/payment/v1/payment.proto order-service/src/main/proto/payment/v1/payment.proto
buf() {
  docker run --rm --volume "$root:/workspace:ro" --workdir "/workspace/$1" "$image" "${@:2}"
}
buf payments-service lint
buf payments-service breaking --against /workspace/contracts/payment-baseline
fixture=$report/fixture
rm -rf "$fixture"
mkdir -p "$fixture/src/main/proto/payment/v1"
cp payments-service/buf.yaml "$fixture/buf.yaml"
proto=$fixture/src/main/proto/payment/v1/payment.proto
expect_breaking() {
  if buf "$fixture" breaking --against /workspace/contracts/payment-baseline > "$report/$1.txt" 2>&1; then
    echo "Breaking case incorrectly passed: $1"
    exit 1
  fi
  [[ -s "$report/$1.txt" ]] || {
    echo 'Missing breaking diagnostics'
    exit 1
  }
  cat "$report/$1.txt"
}
cp payments-service/src/main/proto/payment/v1/payment.proto "$proto"
sed -i 's/int64 amount = 2;/string amount = 2;/' "$proto"
expect_breaking amount-type
cp payments-service/src/main/proto/payment/v1/payment.proto "$proto"
sed -i 's/string legacy_status = 2 \[deprecated = true\];/int32 another_meaning = 2;/' "$proto"
expect_breaking reused-number
cp payments-service/src/main/proto/payment/v1/payment.proto "$proto"
sed -i 's/string legacy_status = 2 \[deprecated = true\];/reserved 2;\n  reserved "legacy_status";/' "$proto"
expect_breaking removed-generated-api
sed -i 's/use: \[FILE\]/use: [WIRE]/' "$fixture/buf.yaml"
buf "$fixture" breaking --against /workspace/contracts/payment-baseline
sed -i 's/use: \[WIRE\]/use: [WIRE_JSON]/' "$fixture/buf.yaml"
buf "$fixture" breaking --against /workspace/contracts/payment-baseline
printf '%s\n' 'Proto lint, safe evolution, negative cases and wire compatibility verified.'
