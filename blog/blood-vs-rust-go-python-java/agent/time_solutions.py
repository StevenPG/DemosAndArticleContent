#!/usr/bin/env python3
"""Time the logtop programs the agents wrote on the hidden 500,000-line log (about 72 MB). Needs bench.py build first.

time_solutions.py [RUNS]    -> results/solutions.json and solutions.md
"""
import json, random, shutil, statistics, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent / "bench"), str(HERE / "hidden")]
sys.dont_write_bytecode = True
import bench, cases, ref_logtop

runs = int(sys.argv[1]) if len(sys.argv) > 1 else 7
with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    data = cases.big_log()
    (tmp / "in.log").write_bytes(data)
    want = ref_logtop.run(data)
    cmds = {}
    for d in sorted((HERE / "results/runs").glob("logtop-*")):
        shutil.copytree(d / "project", tmp / d.name)
        bench.sh(["./build.sh"], tmp / d.name)
        cmds[d.name] = [str(tmp / d.name / "run.sh"), str(tmp / "in.log")]
        got = bench.subprocess.run(cmds[d.name], env=bench.ENV, capture_output=True).stdout
        assert got == want, d.name
    rows = {k: [] for k in cmds}
    for i in range(runs + 1):
        for k in random.Random(i).sample(list(cmds), len(cmds)):
            m = bench.timed(cmds[k])
            if i:
                rows[k].append(m)
out = HERE / "results"
(out / "solutions.json").write_text(json.dumps(rows, indent=1) + "\n")
md = ["# Agent-written logtop programs", "", f"{len(data) / 1e6:.0f} MB, 500,000 lines. Median (min–max) of {runs} runs.", "", "| Run | wall s | peak RSS MiB |", "|---|---:|---:|"]
md += [f"| {k} | {bench.spread([x['wall'] for x in v])} | {bench.spread([x['rss'] for x in v], 0)} |" for k, v in rows.items()]
(out / "solutions.md").write_text("\n".join(md) + "\n")
print("\n".join(md))
