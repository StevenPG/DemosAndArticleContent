#!/usr/bin/env bash
# Show what a pane ID points at after the Rex server restarts.
# This stops your Rex server, so it refuses to run while you have any sessions open.
set -uo pipefail
rex server start >/dev/null
if [ "$(rex ls --json | jq '[.. | .session_id? // empty] | length')" -ne 0 ]; then
  echo "You have Rex sessions open, and this script restarts the server. Close them first." >&2
  exit 2
fi
session=$(rex new restart --json | jq -r .session_id)
trap 'rex kill "$session"' EXIT
job() { rex run -s "$session" --keep-open --focus=false --json "$@" | jq -r '.block_ids[0]'; }

finished=$(job -- sh -c 'echo build output; exit 5')
repl=$(job -- python3 -q)
rex wait "$finished" 2>/dev/null; echo "before: finished job exits $?"
printf 'x = 1\n' | rex send -b "$repl"

rex server stop; rex server start >/dev/null; sleep 2

rex wait --for 3s "$finished" 2>&1; echo "after: exit $?"
echo "its output, searched for 'build output': $(rex capture -b "$finished" --trim | grep -c 'build output') matches"
printf 'print(x)\n' | rex send -b "$repl"; sleep 1
echo "the Python pane now says: $(rex capture -b "$repl" --trim --unwrap | grep -i 'error')"
