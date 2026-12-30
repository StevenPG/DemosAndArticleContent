# Scripting a Spring Boot Build in a Terminal Multiplexer

**Work in progress.** This folder currently holds the tmux half of a planned Rex and tmux comparison. The Rex
scripts have not been written or run yet, so nothing here says anything about how Rex behaves.

Two small Spring Boot 4.2.1 services: `orders` asks `inventory` for stock over HTTP. The pipeline script builds and
tests both in parallel panes, starts both jars, calls one endpoint that needs both services, and stops them with Ctrl-C.

## Run it

You need JDK 21, tmux 3.4, curl, bc and ports 18081 and 18082 free. The Maven wrapper downloads Maven.

```bash
scripts/pipeline-tmux.sh; echo "exit=$?"    # everything passes

scripts/break.sh                            # plant an off-by-one bug in orders
scripts/pipeline-tmux.sh; echo "exit=$?"    # orders fails, and the errors are read back from its pane
scripts/break.sh --fix

scripts/tmux-lost-exit.sh                   # the lost exit status described below
```

The scripts use their own tmux servers (`-L rexdemo` and `-L rexdemo-lost`), so they don't touch your sessions.

## Layout

```
inventory/, orders/          the two services
scripts/pipeline-tmux.sh     the pipeline
scripts/tmux-job.sh          wrapper that records a command's exit status and signals the script
scripts/tmux.conf            remain-on-exit, and a longer history than the default 2000 lines
scripts/break.sh             adds or removes the bug
scripts/tmux-lost-exit.sh    counts panes with no recorded exit status
results/                     reference output
```

## What broke in tmux 3.4

Tested 2026-12-30 with the Ubuntu 24.04 tmux 3.4 package in a container, 4 CPUs. Other tmux versions were not tested.

- **`#{pane_dead_status}` is sometimes empty.** Of 10 panes running `./mvnw -v`, between 1 and 3 exited with no status
  recorded in each saved run. The `pane-died` hook didn't fire for such a pane either, so a script waiting on it hung.
  The process was a zombie that tmux had not collected. Running `tmux run-shell true` made it collect all of them. I found
  no upstream issue describing this. `tmux-job.sh` avoids it by saving the status itself.
- **Signalling a channel twice cancels the signal.** `wait-for -S x` is remembered if nobody is waiting yet, but a
  second `wait-for -S x` clears it, and the next `wait-for x` hangs. Signal exactly once per job.

A service stopped with Ctrl-C reports 130 here.
