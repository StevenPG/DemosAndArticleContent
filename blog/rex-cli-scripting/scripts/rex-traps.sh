#!/usr/bin/env bash
# Reproduce the exit-status and environment traps in the article. Takes about 10 seconds.
set -uo pipefail
rex version | head -1
rex server start >/dev/null
session=$(rex new traps --json | jq -r .session_id)
trap 'rex kill "$session"' EXIT
job() { rex run -s "$session" --focus=false --json "$@" | jq -r '.block_ids[0]'; }
wait_for() { rex wait "$@" 2>&1 | sed -E 's/block:[0-9a-f-]+/BLOCK/'; echo "exit ${PIPESTATUS[0]}"; }

echo; echo "== 1. No --keep-open, waited on 2 s after a command succeeded, then after one failed"
ok=$(job -- true); bad=$(job -- sh -c 'exit 4'); sleep 2
wait_for "$ok"; wait_for "$bad"

echo; echo "== 2. A timeout, a plain failure and a SIGKILL all exit 1"
wait_for --for 1s "$(job --keep-open -- sleep 5)"
wait_for "$(job --keep-open -- sh -c 'exit 1')"
killed=$(job --keep-open -- sh -c 'kill -9 $$')
wait_for "$killed"
echo "with --json:"; wait_for --json "$killed"

echo; echo "== 3. Variables exported by the calling script don't reach the pane without --env"
export DEMO_VAR=from-caller
for flags in "" "--env DEMO_VAR"; do
  # shellcheck disable=SC2086
  b=$(job --keep-open $flags -- sh -c 'echo "DEMO_VAR=[$DEMO_VAR]"'); rex wait "$b"
  echo "flags '$flags': $(rex capture -b "$b" --trim)"
done

echo; echo "== 4. A pane nobody is looking at is 80 columns wide, so long lines wrap"
b=$(job --keep-open -- sh -c 'stty size; printf "%0200d\n" 0'); rex wait "$b"
echo "size: $(rex capture -b "$b" --trim | head -1)"
echo "lines read back: $(rex capture -b "$b" --trim | wc -l), with --unwrap: $(rex capture -b "$b" --trim --unwrap | wc -l)"

echo; echo "== 5. Scrollback is limited: 200,000 lines written, this many kept"
b=$(job --keep-open -- seq 200000); rex wait "$b"
rex capture -b "$b" --trim | wc -l

echo; echo "== 6. Session labels aren't unique"
twin=$(rex new traps --json | jq -r .session_id)
message=$(rex run -s traps -- true 2>&1); code=$?
echo "${message%%$'\n'*}"; echo "exit $code"
rex kill "$twin"
