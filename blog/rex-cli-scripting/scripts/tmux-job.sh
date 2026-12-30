#!/bin/sh
# Run a command in a tmux pane, store its exit status on the pane, then signal the waiter.
# Reading #{pane_dead_status} instead is unreliable in tmux 3.4: see the README.
trap : INT   # let Ctrl-C stop the command, not this wrapper
"$@"
code=$?
tmux set-option -p -t "$TMUX_PANE" @exit "$code"
tmux wait-for -S "done-$TMUX_PANE"   # signal once: a second signal cancels an unread first one
exit "$code"
