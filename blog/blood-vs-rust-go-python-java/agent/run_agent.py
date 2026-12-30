#!/usr/bin/env python3
"""Run one coding agent task in a fresh, isolated directory and grade it.

run_agent.py --arm blood-skill --task sheet --rep 1 --model MODEL

Needs Linux, root (for a private mount namespace) and a signed-in `claude` CLI. THIS SPENDS MONEY OR USAGE.
"""
import argparse, json, os, re, shutil, subprocess, sys, time, uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
RUNS = Path(os.environ.get("AGENT_RUNS", "/srv/agent-runs"))
HOME = Path.home()
BLOOD = "0.0.27"
SKILL = HOME / f".blood/toolchains/v{BLOOD}/share/skill"
ARMS = {"blood": "blood", "blood-skill": "blood", "rust": "rust", "go": "go", "python": "python", "java": "java"}
TOOLS = "Bash,Read,Write,Edit,Glob,Grep,Skill"
# Dropped from the agent's environment: credentials it has no use for, personal details, and anything that would
# let it talk to the session that started it. The CLI's own sign-in is left alone.
DROP = re.compile(r"TOKEN$|SECRET|ACCESS_KEY|USER_EMAIL|ACCOUNT_UUID|ORGANIZATION_UUID|MESSAGING|^GIT_|^GH_|^GITHUB|^AWS|^CLOUDSDK|"
                  r"^_?JAVA_(TOOL_)?OPTIONS|^CLAUDE_EFFORT$|ADDITIONAL_DIRECTORIES|INCLUDE_PARTIAL|^TE?MP(DIR)?$|SCRATCH|^CLAUDE_CODE_SYNC_|TRACEPARENT")
SIGN_IN = {"CLAUDE_CODE_OAUTH_TOKEN", "ANTHROPIC_AUTH_TOKEN"}


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--arm", required=True, choices=ARMS)
    p.add_argument("--task", required=True, choices=["sheet", "sweep", "logtop"])
    p.add_argument("--rep", type=int, required=True)
    p.add_argument("--model", required=True)
    p.add_argument("--effort", default="medium")
    p.add_argument("--max-turns", type=int, default=80)
    p.add_argument("--max-usd", default="6")
    p.add_argument("--timeout", type=int, default=2400)
    p.add_argument("--out", default=str(HERE / "raw"))
    a = p.parse_args()
    key = f"{a.task}-{a.arm}-{a.rep}"
    out = Path(a.out) / key
    if (out / "run.json").exists():
        sys.exit(f"{key}: already done")
    out.mkdir(parents=True, exist_ok=True)

    root = RUNS / uuid.uuid4().hex[:12]
    work = root / "project"
    shutil.copytree(HERE / "scaffolds" / ARMS[a.arm], work)
    shutil.copy(HERE / "tasks" / a.task / "TASK.md", work)
    if a.arm == "blood-skill":
        shutil.copytree(SKILL, work / ".claude/skills/blood")
    subprocess.run("git init -q && git add -A && git -c user.name=x -c user.email=x@x commit -qm scaffold", shell=True, cwd=work, check=True)

    empty = root / "empty"
    empty.mkdir()
    # A private mount namespace: the agent cannot see the hidden tests, other runs, or other projects.
    hide = [d for d in ("/home/user", "/tmp", str(HOME / ".claude/projects"), str(HERE)) if Path(d).is_dir()]
    script = f"""set -e
mkdir -p /mnt/keep && mount --bind {work} /mnt/keep
mount -t tmpfs tmpfs {RUNS} && mkdir -p {work} && mount --bind /mnt/keep {work} && umount /mnt/keep
for d in {' '.join(hide)}; do if [ -d "$d" ]; then mount -t tmpfs tmpfs "$d"; fi; done
cd {work}
exec "$@"
"""
    env = {k: v for k, v in os.environ.items() if k in SIGN_IN or not DROP.search(k)}
    env.update(LANG="C.UTF-8", LC_ALL="C.UTF-8", PATH=f"{HOME}/.blood/bin:" + env["PATH"], CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC="1")
    cmd = ["unshare", "-m", "sh", "-c", script, "sh",
           "claude", "-p", (HERE / "PROMPT.txt").read_text(), "--model", a.model, "--effort", a.effort,
           "--output-format", "stream-json", "--verbose", "--max-turns", str(a.max_turns), "--max-budget-usd", a.max_usd,
           "--tools", TOOLS, "--allowedTools", TOOLS, "--permission-prompts", "none",
           "--strict-mcp-config", "--setting-sources", "project", "--no-session-persistence"]
    t0 = time.time()
    timed_out = False
    with open(out / "stream.jsonl", "w") as f, open(out / "stderr.txt", "w") as err:
        try:
            code = subprocess.run(cmd, stdin=subprocess.DEVNULL, stdout=f, stderr=err, env=env, timeout=a.timeout).returncode
        except subprocess.TimeoutExpired:
            code, timed_out = None, True
    wall = time.time() - t0

    result = {}
    for line in open(out / "stream.jsonl"):
        e = json.loads(line)
        if e.get("type") == "result":
            result = e
    genv = {k: env[k] for k in ("PATH", "HOME", "LANG", "LC_ALL")}
    # Grade from a clean build, so nothing depends on what the agent left behind.
    for d in ("bin", "target"):
        shutil.rmtree(work / d, ignore_errors=True)
    shutil.copytree(work, out / "project", ignore=shutil.ignore_patterns(".git", ".claude", "target", "bin", "__pycache__", ".blood"))
    build = subprocess.run(["./build.sh"], cwd=work, env=genv, capture_output=True, text=True)
    own = subprocess.run(["./test.sh"], cwd=work, env=genv, capture_output=True, text=True, timeout=600)
    g = subprocess.run([sys.executable, HERE / "grade.py", a.task, work], env=genv, capture_output=True, text=True)
    grade = json.loads(g.stdout) if g.returncode == 0 else {"error": g.stderr[-500:]}
    scripts_ok = all((work / s).read_bytes() == (HERE / "scaffolds" / ARMS[a.arm] / s).read_bytes() for s in ("build.sh", "test.sh", "run.sh"))
    u = result.get("usage", {})
    rec = {"task": a.task, "arm": a.arm, "rep": a.rep, "effort": a.effort, "exit": code, "timed_out": timed_out,
           "subtype": result.get("subtype"), "wall_s": round(wall, 1), "api_s": round(result.get("duration_api_ms", 0) / 1000, 1),
           "turns": result.get("num_turns"), "cost_usd": result.get("total_cost_usd"),
           "input_tokens": u.get("input_tokens"), "cache_write_tokens": u.get("cache_creation_input_tokens"),
           "cache_read_tokens": u.get("cache_read_input_tokens"), "output_tokens": u.get("output_tokens"),
           "build_ok": build.returncode == 0, "own_tests_ok": own.returncode == 0, "scripts_unchanged": scripts_ok, "hidden": grade}
    (out / "run.json").write_text(json.dumps(rec, indent=1) + "\n")
    (out / "own_tests.txt").write_text((own.stdout + own.stderr)[-3000:])
    shutil.rmtree(root)
    print(key, "wall", rec["wall_s"], "turns", rec["turns"], "$", rec["cost_usd"], "hidden", grade.get("passed"), "/", grade.get("total"), "own", rec["own_tests_ok"], list(grade.get("failures", {}))[:5], flush=True)


if __name__ == "__main__":
    main()
