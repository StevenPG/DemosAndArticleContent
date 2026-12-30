#!/usr/bin/env python3
"""Turn raw/ (git-ignored) into results/: clean transcripts, the code each run wrote, runs.json and agent.md.

The clean transcript keeps what the agent said, ran and saw. It drops reasoning blocks, ids and session metadata,
and masks the model name and the run directory. The script stops if anything that looks like a secret is left.
"""
import collections, json, os, re, shutil, statistics, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
RAW = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE / "raw"
OUT = HERE / "results"
ARMS = ["blood", "blood-skill", "rust", "go", "python", "java"]
TASKS = ["sheet", "sweep", "logtop"]
SECRET = re.compile(r"sk-ant-|gh[pousr]_[A-Za-z0-9]{20}|github_pat_|AKIA[0-9A-Z]{16}|-----BEGIN|Bearer [A-Za-z0-9]|eyJ[A-Za-z0-9_-]{20}|"
                    r"ANTHROPIC_|_TOKEN=|proxyHost|proxyPort|HTTPS_PROXY=|/home/user|/tmp/claude|session_[0-9A-Za-z]{10}|cse_[0-9A-Za-z]{10}|"
                    r"[\w.+-]+@(?!x\b)[\w-]+\.(?:com|org|net|io|dev)\b")
# One match per compiler diagnostic; repeats within one command's output count once. Python has no compiler, so count the exceptions a type checker or compiler would catch.
DIAG = {
    "blood": re.compile(r"\[(?:check|load|access|lower)\] (?:rejected|unsupported construct).*\.blood:\d+:\d+"),
    "rust": re.compile(r"^error(?:\[E\d+\])?: .*\n\s*--> \S+\.rs:\d+:\d+", re.M),
    "go": re.compile(r"^(?:vet: )?\S*\.go:\d+:\d+: .*", re.M),
    "java": re.compile(r"^\[ERROR\] \S+\.java:\[\d+,\d+\].*|^\S+\.java:\d+: error:.*", re.M),
    "python": re.compile(r"^(?:SyntaxError|IndentationError|NameError|TypeError|AttributeError|ImportError|ModuleNotFoundError|UnboundLocalError)\b", re.M),
}
EXT = {"blood": ".blood", "rust": ".rs", "go": ".go", "python": ".py", "java": ".java"}


def clean(s):
    s = re.sub(r"/srv/agent-runs/[0-9a-f]{12}", "/run", s)
    s = re.sub(r"-srv-agent-runs-[0-9a-f]{12}", "-run", s)
    s = re.sub(r"\bclaude-(?:opus|sonnet|haiku|fable)[\w.-]*", "MODEL", s)
    # The JVM echoes the container's proxy settings each time it starts.
    s = re.sub(r"Picked up (_?JAVA\w*):.*", r"Picked up \1: [removed]", s)
    return re.sub(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "UUID", s)


def text_of(content):
    if isinstance(content, str):
        return content
    return "\n".join(c.get("text", "") for c in content or [] if isinstance(c, dict))


def transcript(path):
    rows = []
    for line in open(path):
        e = json.loads(line)
        if e.get("type") not in ("assistant", "user"):
            continue
        content = e["message"]["content"]
        for c in [{"type": "text", "text": content}] if isinstance(content, str) else content:
            if c["type"] == "text":
                rows.append({"role": e["type"], "text": clean(c["text"])})
            elif c["type"] == "tool_use":
                rows.append({"role": "assistant", "tool": c["name"], "input": json.loads(clean(json.dumps(c["input"])))})
            elif c["type"] == "tool_result":
                rows.append({"role": "tool", "error": bool(c.get("is_error")), "output": clean(text_of(c.get("content")))})
    return rows


def drop_blocks(src, start):
    """Remove brace-delimited blocks whose first line matches start."""
    out, depth = [], None
    for line in src.split("\n"):
        if depth is None and re.match(start, line):
            depth = 0
        if depth is None:
            out.append(line)
            continue
        bare = re.sub(r'"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])\'', "", line)
        depth += bare.count("{") - bare.count("}")
        if depth <= 0 and "{" in bare + "}" and not line.startswith("#["):
            depth = None
    return "\n".join(out)


def loc(project, lang):
    """Non-blank, non-comment lines: (program, tests)."""
    prog = total = 0
    for f in sorted(project.rglob("*" + EXT[lang])):
        src = f.read_text()
        if lang == "python":
            src = re.sub(r'^\s*"""(?:.|\n)*?"""', "", src, flags=re.M)
        if lang == "java":
            src = re.sub(r"/\*(?:.|\n)*?\*/", "", src)
        count = lambda s: sum(1 for l in s.split("\n") if l.strip() and not l.strip().startswith(("//", "#" if lang == "python" else "//")))
        rel = str(f.relative_to(project))
        is_test = "test" in rel.lower()
        total += count(src)
        if not is_test:
            body = src
            if lang == "rust":
                body = drop_blocks(src, r"#\[cfg\(test\)\]")
            if lang == "blood":
                body = drop_blocks(src, r'test "')
            prog += count(body)
    return prog, total - prog


def analyse(d):
    r = json.loads((d / "run.json").read_text())
    lang = r["arm"].split("-")[0]
    t = transcript(d / "stream.jsonl")
    outs = [x["output"] for x in t if x["role"] == "tool"]
    calls = [x for x in t if "tool" in x]
    diags = [len(set(DIAG[lang].findall(o))) for o in outs]
    cmds = "\n".join(x["input"].get("command", "") for x in calls)
    r["tool_calls"] = len(calls)
    r["rejected_builds"] = sum(n > 0 for n in diags)
    r["diagnostics"] = sum(diags)
    r["read_guide"] = bool(re.search(r"\bblood guide\b", cmds))
    r["read_skill"] = any(x["tool"] == "Skill" for x in calls) or "skill/" in cmds
    r["network"] = bool(re.search(r"\b(curl|wget|git clone|pip install|go get|cargo add)\b", cmds))
    r["program_loc"], r["test_loc"] = loc(d / "project", lang)
    r["total_tokens"] = sum(r[k] for k in ("input_tokens", "cache_write_tokens", "cache_read_tokens", "output_tokens"))
    return r, t


def cell(xs, f="{:.0f}"):
    m = statistics.mean(xs)
    return f.format(m) + (f" ({f.format(min(xs))}–{f.format(max(xs))})" if len(xs) > 1 else "")


def main():
    runs = []
    shutil.rmtree(OUT / "runs", ignore_errors=True)
    for d in sorted(RAW.iterdir()):
        if not (d / "run.json").exists():
            continue
        r, t = analyse(d)
        dst = OUT / "runs" / d.name
        shutil.copytree(d / "project", dst / "project", ignore=shutil.ignore_patterns("TASK.md", "AGENTS.md", "target"))
        (dst / "transcript.jsonl").write_text("".join(json.dumps(x, ensure_ascii=False) + "\n" for x in t))
        runs.append(r)
    for f in OUT.glob("runs/**/*"):
        if f.is_file():
            m = SECRET.search(f.read_text(errors="replace"))
            if m:
                sys.exit(f"possible secret or personal detail in {f}: {m[0][:12]}...")
    (OUT / "runs.json").write_text(json.dumps(runs, indent=1) + "\n")

    cols = [("Hidden tests", None), ("Own tests", None), ("Turns", "turns"), ("Tool calls", "tool_calls"), ("Total tokens (k)", "total_tokens"),
            ("Output tokens (k)", "output_tokens"), ("Wall s", "wall_s"), ("Cost $", "cost_usd"), ("Rejected builds", "rejected_builds"),
            ("Diagnostics", "diagnostics"), ("Program LoC", "program_loc"), ("Test LoC", "test_loc")]
    md = ["# Agent runs", "", f"{len(runs)} runs. Mean (min–max). Cost is the list price that the CLI reports."]
    for scope in ["all", *TASKS]:
        md += ["", f"## {scope}", "", "| Arm | " + " | ".join(c for c, _ in cols) + " |", "|---|" + "---:|" * len(cols)]
        for arm in ARMS:
            rs = [r for r in runs if r["arm"] == arm and scope in ("all", r["task"])]
            if not rs:
                continue
            row = [f"{sum(r['hidden'].get('passed', 0) for r in rs)}/{sum(r['hidden'].get('total', 0) for r in rs)}", f"{sum(r['own_tests_ok'] for r in rs)}/{len(rs)}"]
            for _, k in cols[2:]:
                xs = [r[k] / 1000 if k.endswith("tokens") else r[k] for r in rs]
                row.append(cell(xs, "{:.2f}" if k == "cost_usd" else "{:.1f}" if k in ("output_tokens", "rejected_builds", "diagnostics") else "{:.0f}"))
            md.append(f"| {arm} | " + " | ".join(row) + " |")
    fails = collections.Counter((r["arm"], r["task"], k) for r in runs for k in r["hidden"].get("failures", {}))
    md += ["", "## Hidden test failures", ""] + ([f"- {a}, {t}: `{k}` in {n} run(s)" for (a, t, k), n in sorted(fails.items())] or ["None."])
    (OUT / "agent.md").write_text("\n".join(md) + "\n")
    print("\n".join(md))
    print(f"\ntotal cost ${sum(r['cost_usd'] for r in runs):.2f}; tokens {sum(r['total_tokens'] for r in runs):,}")


if __name__ == "__main__":
    main()
