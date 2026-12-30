# Blood vs Rust, Go, Python and Java: Same Agent, Same Tasks

[Blood](https://blood-lang.org) is a new, pre-alpha language from Anomaly, the team behind OpenCode. This project measures two
things on 2026-12-30:

1. **Agent runs.** The same coding agent (Claude Code) gets the same three tasks in five languages, and is graded by hidden
   tests. 36 runs.
2. **Benchmarks.** Runtime, memory, build time and artifact size of three equivalent programs. No agent involved.

Accompanies the post **[Blood vs Rust, Go, Python and Java: I Gave the Same Agent the Same Tasks](https://stevenpg.com/posts/blood-vs-rust-go-python-java/)**.

This is [anomalyco/blood](https://github.com/anomalyco/blood), not jkindrix/blood, an unrelated language with the same name.

## Versions

| Tool | Version |
|---|---|
| Blood | 0.0.27 (`#b574eb11`), released 2026-12-30 |
| Clang (Blood's backend needs 16+) | 18.1.3 |
| Rust | 1.100.1 |
| Go | 1.27.5 |
| Java | OpenJDK 21.0.13.1, Maven 3.9.11, JUnit 5.11.4 |
| Python | CPython 3.13.18 |
| Claude Code | 2.1.358, `--effort medium` |
| Model | **[MODEL: to be filled in by StevenPG]** (masked as `MODEL` in the transcripts) |

Machine: a shared cloud container with 4 vCPUs (Intel Xeon at 2.10 GHz) and 15 GB of RAM, Linux 6.18, Ubuntu 24.04.

## Layout

```
bench/                       the benchmark programs, one folder per language
  bench.py                   build, verify, run, allocator, builds, report
  measure.c                  launcher that reports wall time, CPU time and peak RSS
results/                     runtime.json, allocator.json, builds.json, bench.md
agent/
  PROMPT.txt                 the prompt, identical for every run
  tasks/{sheet,sweep,logtop} TASK.md, all that the agent is told about each task
  scaffolds/<language>       the "hello" project each run starts from
  hidden/                    the hidden tests, and a Python reference used to compute expected output
  grade.py                   runs the hidden tests against a built project
  run_agent.py, run_all.sh   run the agent in isolation (SPENDS MONEY OR USAGE)
  collect.py                 raw output -> results/
  time_solutions.py          times the logtop programs the agents wrote
  results/                   runs.json, agent.md, and each run's code and transcript
```

## Install

Linux x86-64 with Clang 16+, Rust, Go, a JDK, Maven and Python 3.11+. Then Blood, pinned:

```bash
curl -fsSL https://blood-lang.org/install.sh -o install.sh
sh install.sh --version 0.0.27
export PATH="$HOME/.blood/bin:$PATH"
blood --version    # blood 0.0.27 (#b574eb11, store vintage #b6a0044a)
```

Without `--version`, the installer asks the GitHub API for the latest release. That was refused (403) in my container.

## Run the benchmarks

```bash
cd bench
python3 bench.py build       # builds everything, generates the 60 MB word-count input
python3 bench.py verify      # all implementations must print identical output
python3 bench.py run         # 10 timed rounds after a warm-up, languages interleaved in random order
python3 bench.py allocator   # Blood's trees with its allocator cache on and off
python3 bench.py builds      # cold build, build after an edit, check after an edit
python3 bench.py report      # ../results/bench.md
```

It takes about five minutes. `--runs 3` is quicker. It overwrites `results/`.

| Program | Work | Argument |
|---|---|---|
| `startup` | `nbody` with zero steps | 0 |
| `wordcount` | 60 MB file, 200,000-word vocabulary, print the ten most common | the file |
| `nbody` | floating-point loop over five structs | 2,000,000 steps |
| `trees` | allocate, walk and free binary trees | depth 17 |

Settings:

- **CPU target:** x86-64-v3 for Blood (its default), Rust (`target-cpu`) and Go (`GOAMD64=v3`).
- **Optimisation:** `blood build` defaults to a release build, `cargo --release`, plain `go build`, default JVM flags.
- **Integer overflow:** Blood traps by default, even in release builds. Rust release, Go and Java wrap. `rust-checked` is the
  same Rust with `overflow-checks = true`. Python integers don't overflow.
- **Copies in `wordcount`:** Blood and Rust use map keys that borrow from the input. Go copies a word when it is first seen.
  Java and Python create an object for every word.

## Look at the agent runs (free)

```bash
less agent/results/agent.md                                    # the tables
less agent/results/runs/sweep-blood-1/transcript.jsonl         # what the agent said, ran and saw
cat agent/results/runs/sweep-blood-1/project/sweep.blood       # what it wrote
```

Check the hidden tests against the reference, or re-grade any saved solution:

```bash
cd agent
for t in sheet sweep logtop; do python3 grade.py $t reference; done
cp -r results/runs/sheet-blood-1/project /tmp/p && /tmp/p/build.sh && python3 grade.py sheet /tmp/p
python3 time_solutions.py      # after bench.py build
```

Maven runs offline (`-o`), so fill its cache once: `cp -r scaffolds/java /tmp/j && cd /tmp/j && mvn package`.

## Repeat the agent runs (costs money)

Needs Linux, root (each run gets a private mount namespace) and a signed-in `claude` CLI.

```bash
cd agent
./run_all.sh MODEL 1 3 sheet   # pilot: one task, six arms, three at a time
./run_all.sh MODEL 2 3         # everything, twice; finished runs are skipped
python3 collect.py
```

My 36 runs used 7.8 million tokens, mostly cache reads, which the CLI priced at $9.01.

### How the runs were set up

- **Arms:** `blood`, `blood-skill`, `rust`, `go`, `python`, `java`. `blood-skill` adds Blood's own agent skill
  (`share/skill` from the toolchain) as a project skill.
- **Same for every arm:** prompt, model, effort, tools (Bash, Read, Write, Edit, Glob, Grep, Skill), limits (80 turns, $6,
  40 minutes), no MCP servers, no user settings. No run came near a limit.
- **Isolation:** a fresh directory per run. The hidden tests, other runs, `/tmp` and `/home/user` are hidden by empty mounts.
  Credentials and personal variables are removed from the environment.
- **Documentation:** no web tools, and the prompt says there is no internet. Every arm can use what its toolchain ships.
  For Blood that includes `blood guide`, which `blood --help` advertises and which the `AGENTS.md` written by `blood new` tells
  agents to run. So the `blood` arm is "no skill", not "no documentation".
- **Grading:** the build output is deleted and rebuilt before the hidden tests run.
- **Order:** shuffled, three runs at a time, so wall times include some contention.
- **Counting:** a *rejected build* is one command whose output has a compiler diagnostic in the project's own code.
  *Diagnostics* are distinct within one command. Lines of code leave out blanks and comments.

### Limits of this experiment

- One agent, one model, two repeats per cell, three small tasks from empty projects.
- Every run passed every hidden test, so the tasks can't rank the languages on correctness.
- The model has seen a lot of Rust, Go, Python and Java. Blood was announced eight days before the test. This can't separate
  "easier language" from "more training data".
- In my container the JVM printed its proxy settings on every start (removed from the transcripts). That added 3–9 KB of tool
  output to each Java run, so Java's token counts are slightly high.
- The tasks, hidden tests, harness and benchmark programs were also written with Claude Code.

## Gotchas found while building this

- **`ru_maxrss` survives `exec`.** Timing a child from Python with `wait4` put a 17 MiB floor under every program, because
  the peak starts at the size of the process that forked. `measure.c` is a 1 MiB launcher that avoids it.
- **Nested `split_views` doesn't pass the ownership checker.** Splitting lines into words with two nested
  `std.text.split_views` loops fails with `view_escapes`. Slicing by index, or `std.text.words_views`, works, and
  `Map<view str, u64>` accepts borrowed keys. See `bench/blood/wordcount/main.blood`.
- **Blood's `trees` result is its allocator.** With `BLOOD_RT_NOCACHE=1` it goes from 0.175 s to 0.700 s.
- **There is no `blood fmt`.** In 0.0.27 it prints `formatting is not implemented yet`.
- **A JVM in the POSIX locale can't open non-ASCII file names**, so the grader sets `C.UTF-8`.

## Results

`results/bench.md` and `agent/results/agent.md` hold the full tables.

| Agent runs, mean of 6 | Hidden tests | Total tokens | Output tokens | Cost | Wall | Rejected builds |
|---|---:|---:|---:|---:|---:|---:|
| Blood | 126/126 | 503k | 13.0k | $0.40 | 93 s | 1.3 |
| Blood + skill | 126/126 | 476k | 12.6k | $0.40 | 89 s | 1.2 |
| Rust | 126/126 | 72k | 10.3k | $0.17 | 62 s | 0 |
| Go | 126/126 | 69k | 9.2k | $0.16 | 54 s | 0 |
| Python | 126/126 | 75k | 8.8k | $0.16 | 61 s | 0 |
| Java | 126/126 | 101k | 12.0k | $0.21 | 83 s | 0 |

| Median wall time, 10 runs | wordcount | nbody | trees |
|---|---:|---:|---:|
| Blood | 0.539 s | 0.089 s | 0.175 s |
| Rust | 0.581 s | 0.120 s | 0.420 s |
| Go | 0.584 s | 0.197 s | 0.451 s |
| Java | 1.591 s | 0.210 s | 0.310 s |
| Python | 1.933 s | 6.484 s | 1.744 s |

The Blood transcripts quote Blood's documentation, which is MIT licensed, Copyright (c) 2026 Anomaly.
