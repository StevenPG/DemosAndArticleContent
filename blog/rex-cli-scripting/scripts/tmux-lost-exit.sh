#!/usr/bin/env bash
# Count tmux panes whose command exited but whose exit status tmux never recorded.
# Usage: scripts/tmux-lost-exit.sh [PANES]   (default 10). Results vary from run to run.
set -euo pipefail
cd "$(dirname "$0")/.."
T=(tmux -L rexdemo-lost -f scripts/tmux.conf)
trap '"${T[@]}" kill-server 2>/dev/null || true' EXIT
count() {
  "${T[@]}" list-panes -a -F '#{pane_dead} #{pane_dead_status}#{pane_dead_signal}' |
    awk '$1 == 1 { dead++; if ($2 == "") lost++ } END { printf "%d exited, %d without a status\n", dead, lost }'
}
tmux -V
"${T[@]}" new-session -d -s lost 'sleep 60'
for _ in $(seq "${1:-10}"); do
  "${T[@]}" new-window -d -t lost -c "$PWD/inventory" './mvnw -B -v'
done
sleep 7
echo "after 7 s:               $(count)"
"${T[@]}" run-shell true   # any new child process makes tmux collect the ones it missed
sleep 0.5
echo "after 'run-shell true':  $(count)"
