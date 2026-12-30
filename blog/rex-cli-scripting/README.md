# Scripting the Rex Terminal: Spring Boot Builds, tmux and What Breaks

The same pipeline written for [Rex](https://www.superlogical.com/rex) and for tmux, plus scripts that reproduce the traps
found while writing it.

Accompanies the post **[Scripting the Rex Terminal: Spring Boot Builds, tmux and What Breaks](https://stevenpg.com/posts/rex-cli-scripting/)**.

There are two small Spring Boot 4.2.1 services: `orders` asks `inventory` for stock over HTTP. The pipeline builds and
tests both in parallel panes, starts both jars, calls one endpoint that needs both services, and stops them with Ctrl-C.

Tested on 2026-12-30 with Rex 1.0.1 (stable), tmux 3.4 and OpenJDK 21 in an Ubuntu 24.04 container with 4 CPUs.

## Requirements

- JDK 21, curl, jq, bc, and ports 18081 and 18082 free. The Maven wrapper downloads Maven.
- tmux, for the tmux scripts.
- Python 3, for `rex-restart.sh`.
- Rex, with `~/.local/bin` on your `PATH`. The script below installs the current stable release for your account
  only, which may be newer than 1.0.1. Read it before you run it; `--dry-run` prints the steps without changing anything.

```bash
curl -fsSL https://pkgs.superlogical.com/rex/install.sh -o install.sh
sh install.sh --user --dry-run
sh install.sh --user
export PATH="$HOME/.local/bin:$PATH"
rex version
```

## Run it

```bash
scripts/pipeline-rex.sh; echo "exit=$?"
scripts/pipeline-tmux.sh; echo "exit=$?"

scripts/break.sh                          # plant an off-by-one bug in orders
scripts/pipeline-rex.sh; echo "exit=$?"   # orders fails, and its errors are read back
scripts/pipeline-tmux.sh; echo "exit=$?"
scripts/break.sh --fix

# The build step alone, as a Lua script
session=$(rex new lua --json | jq -r .session_id)
rex do -s "$session" scripts/builds.lua dir="$PWD"; echo "exit=$?"
rex kill "$session"

# The traps
scripts/rex-traps.sh
scripts/tmux-lost-exit.sh
scripts/rex-restart.sh                    # restarts the Rex server; refuses if you have sessions open
```

Run the pipelines one at a time: they share ports and `target/` directories. The Rex scripts use your account's Rex
server, start it if needed, and remove only the sessions they create. Stop it with `rex server stop`. The tmux
scripts use their own servers (`-L rexdemo` and `-L rexdemo-lost`).

## Layout

```
inventory/, orders/          the two services
scripts/pipeline-rex.sh      the pipeline, for Rex
scripts/builds.lua           the build step as a Rex Lua script
scripts/pipeline-tmux.sh     the pipeline, for tmux
scripts/tmux-job.sh          records a command's exit status and signals the tmux script
scripts/tmux.conf            remain-on-exit, and a longer history than the default 2000 lines
scripts/break.sh             adds or removes the bug
scripts/rex-traps.sh         exit status, environment, width, scrollback and label traps in Rex
scripts/rex-restart.sh       what a pane ID points at after a server restart
scripts/tmux-lost-exit.sh    counts tmux panes with no recorded exit status
results/                     reference output from every script
```

## Findings

Rex 1.0.1:

- Without `--keep-open`, a command that succeeds closes its pane, and a later `rex wait` exits 3 ("not found").
- A timeout, a command that failed with 1 and a command killed by a signal all make `rex wait` exit 1. `--json` tells them apart.
- Variables exported by the calling script don't reach the pane unless you pass `--env`.
- After a server restart, IDs still work but every pane is a new shell. Waiting on a finished job times out, and input meant
  for a REPL goes to bash.

tmux 3.4:

- `#{pane_dead_status}` was empty for 1 to 3 of 10 finished Maven panes in each saved run. The `pane-died` hook doesn't fire for
  those panes either. The process was a zombie that tmux had not collected, and `tmux run-shell true` made it collect them.
  I found no upstream issue describing this, and tested no other tmux version. `tmux-job.sh` avoids it.
- `wait-for -S x` is remembered if nobody is waiting yet, but a second one clears it. Signal once per job.

Not tested: the Mac, iOS and Windows apps, remote hosts, the 1.1.0 previews, and coding agents running inside Rex.
