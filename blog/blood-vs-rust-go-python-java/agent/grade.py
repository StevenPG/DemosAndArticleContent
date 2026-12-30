#!/usr/bin/env python3
"""Run the hidden tests against a built project: grade.py TASK DIR. Prints JSON."""
import json, os, subprocess, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE / "hidden"))
sys.dont_write_bytecode = True


def clean_env():
    # A UTF-8 locale, because a JVM in the POSIX locale cannot open non-ASCII file names.
    return {k: os.environ[k] for k in ("PATH", "HOME") if k in os.environ} | {"LANG": "C.UTF-8", "LC_ALL": "C.UTF-8"}


def grade(task, cmd):
    from cases import TASKS
    results = {}
    for name, check in TASKS[task]:
        def run(args, stdin=b"", timeout=10):
            return subprocess.run([*cmd, *args], input=stdin, capture_output=True, timeout=timeout, env=clean_env())
        with tempfile.TemporaryDirectory() as tmp:
            try:
                check(run, tmp)
                results[name] = "pass"
            except subprocess.TimeoutExpired:
                results[name] = "timeout"
            except AssertionError as e:
                results[name] = str(e)[:600]
    return results


if __name__ == "__main__":
    task, target = sys.argv[1:3]
    cmd = [sys.executable, str(HERE / "hidden" / f"ref_{task}.py")] if target == "reference" else [str(Path(target).resolve() / "run.sh")]
    r = grade(task, cmd)
    print(json.dumps({"passed": sum(v == "pass" for v in r.values()), "total": len(r), "failures": {k: v for k, v in r.items() if v != "pass"}}, indent=1))
