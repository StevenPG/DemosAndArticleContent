#!/usr/bin/env bash
# Build and test both services in parallel, start them, smoke-test them, stop them.
# Exits non-zero if any step fails. Works in its own session and removes it at the end.
set -euo pipefail
cd "$(dirname "$0")/.."
rex server start >/dev/null

step() { printf '[%5.1fs] %s\n' "$(bc <<<"$(date +%s.%N) - $start")" "$*"; }
start=$(date +%s.%N)

# Session labels aren't unique, so keep the ID.
session=$(rex new pipeline --json | jq -r .session_id)
trap 'rex kill "$session"' EXIT

# job DIR COMMAND...: run a command in a new pane and print the pane's ID.
job() {
  local dir=$1; shift
  rex run -s "$session" -c "$PWD/$dir" --keep-open --focus=false --json -- "$@" | jq -r '.block_ids[0]'
}

# wait_exit BLOCK DURATION: print the command's exit status, or what went wrong instead.
# With --json, a finished command always prints a payload. A timeout prints nothing.
wait_exit() {
  local result
  result=$(rex wait --json --for "$2" "$1" 2>/dev/null) || true
  if [ -z "$result" ]; then echo "none (timed out, or the pane is gone)"; return; fi
  jq -r 'if .exit_code == -1 then .error else .exit_code end' <<<"$result"
}

# wait_healthy URL: poll until the service answers, for up to 30 seconds.
wait_healthy() {
  for _ in $(seq 150); do
    curl -fs --noproxy '*' "$1" >/dev/null && return 0
    sleep 0.2
  done
  return 1
}

inventory=$(job inventory ./mvnw -B verify)
orders=$(job orders ./mvnw -B verify)
step "builds started"

failed=0
for name in inventory orders; do
  code=$(wait_exit "${!name}" 300s)
  step "$name build exit code: $code"
  if [ "$code" != 0 ]; then
    failed=1
    rex capture -b "${!name}" --trim --unwrap | grep -E '^\[ERROR\]' | head -5 || true
  fi
done
[ "$failed" -eq 0 ] || { step "stopping: a build failed"; exit 1; }

inventory=$(job inventory java -jar target/inventory.jar)
orders=$(job orders java -jar target/orders.jar)
wait_healthy http://localhost:18081/actuator/health
wait_healthy http://localhost:18082/actuator/health
step "services healthy"

reply=$(curl -fs --noproxy '*' 'http://localhost:18082/orders/check?sku=bolt-m6&quantity=120')
step "smoke test: $reply"
[[ $reply == *'"accepted":true'* ]] || failed=1

for name in inventory orders; do
  rex send-key -b "${!name}" ctrl+c
  step "$name stopped with exit code: $(wait_exit "${!name}" 30s)"
done
exit "$failed"
