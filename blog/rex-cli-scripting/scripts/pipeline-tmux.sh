#!/usr/bin/env bash
# Build and test both services in parallel, start them, smoke-test them, stop them.
# Exits non-zero if any step fails. Uses its own tmux server, so your sessions are untouched.
set -euo pipefail
cd "$(dirname "$0")/.."
T=(tmux -L rexdemo -f scripts/tmux.conf)
job="$PWD/scripts/tmux-job.sh"
trap '"${T[@]}" kill-server 2>/dev/null || true' EXIT

step() { printf '[%5.1fs] %s\n' "$(bc <<<"$(date +%s.%N) - $start")" "$*"; }
start=$(date +%s.%N)

# wait_exit PANE TIMEOUT_SECONDS: return the exit status of the pane's command.
wait_exit() {
  timeout "$2" "${T[@]}" wait-for "done-$1" || return 124
  return "$("${T[@]}" display-message -p -t "$1" '#{@exit}')"
}

# wait_healthy URL: poll until the service answers, for up to 30 seconds.
wait_healthy() {
  for _ in $(seq 150); do
    curl -fs --noproxy '*' "$1" >/dev/null && return 0
    sleep 0.2
  done
  return 1
}

inventory=$("${T[@]}" new-session -d -s pipeline -x 200 -y 50 -P -F '#{pane_id}' \
  -c "$PWD/inventory" "$job" ./mvnw -B verify)
orders=$("${T[@]}" split-window -d -h -t "$inventory" -P -F '#{pane_id}' \
  -c "$PWD/orders" "$job" ./mvnw -B verify)
step "builds started"

failed=0
for name in inventory orders; do
  code=0; wait_exit "${!name}" 300 || code=$?
  step "$name build exit code: $code"
  if [ "$code" -ne 0 ]; then
    failed=1
    "${T[@]}" capture-pane -p -J -S - -t "${!name}" | grep -E '^\[ERROR\]' | head -5 || true
  fi
done
[ "$failed" -eq 0 ] || { step "stopping: a build failed"; exit 1; }

inventory=$("${T[@]}" new-window -d -t pipeline -P -F '#{pane_id}' "$job" java -jar inventory/target/inventory.jar)
orders=$("${T[@]}" split-window -d -h -t "$inventory" -P -F '#{pane_id}' "$job" java -jar orders/target/orders.jar)
wait_healthy http://localhost:18081/actuator/health
wait_healthy http://localhost:18082/actuator/health
step "services healthy"

reply=$(curl -fs --noproxy '*' 'http://localhost:18082/orders/check?sku=bolt-m6&quantity=120')
step "smoke test: $reply"
[[ $reply == *'"accepted":true'* ]] || failed=1

for name in inventory orders; do
  "${T[@]}" send-keys -t "${!name}" C-c
  code=0; wait_exit "${!name}" 30 || code=$?
  step "$name stopped with exit code: $code"
done
exit "$failed"
