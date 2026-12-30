#!/usr/bin/env python3
"""Runtime, memory, build time and artifact size for three equivalent programs. No agent involved.

bench.py build     build everything and generate the word-count input
bench.py verify    every implementation must print the same output
bench.py run       time the programs, runs interleaved      -> ../results/runtime.json
bench.py builds    time cold builds, edits and checks       -> ../results/builds.json
bench.py allocator trees with Blood's allocator cache off -> ../results/allocator.json
bench.py report    print and save the tables                -> ../results/bench.md
"""
import argparse, json, os, platform, random, re, shutil, statistics, subprocess, sys, tempfile, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "build"
RESULTS = HERE.parent / "results"
CORPUS = OUT / "words.txt"
LANGS = ["blood", "rust", "rust-checked", "go", "java", "python"]
ARGS = {"startup": ["0"], "wordcount": [str(CORPUS)], "nbody": ["2000000"], "trees": ["17"]}
PROGRAM = {"startup": "nbody"}
ENV = {k: v for k, v in os.environ.items() if k not in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")}
ENV["PATH"] = f"{Path.home()}/.blood/bin:" + ENV["PATH"]
ENV["GOAMD64"] = "v3"  # Blood targets x86-64-v3 by default; .cargo/config.toml asks rustc for the same.


def sh(cmd, cwd=HERE, env=ENV):
    p = subprocess.run(cmd, cwd=cwd, env=env, capture_output=True, text=True)
    if p.returncode:
        sys.exit(f"{cmd} failed:\n{p.stdout}{p.stderr}")
    return p.stdout.strip() or p.stderr.strip()


def corpus():
    """60 MB, 200,000 distinct words, Zipf-like frequencies, always the same bytes."""
    if CORPUS.exists():
        return
    r = random.Random(42)
    vocab = ["".join(r.choices("etaoinshrdlucmfwypvbgkqjxz", k=r.randint(2, 14))) for _ in range(200_000)]
    weights = [1 / (i + 10) for i in range(len(vocab))]
    with open(CORPUS, "w") as f:
        while f.tell() < 60_000_000:
            words = r.choices(vocab, weights, k=100_000)
            f.write("\n".join(" ".join(words[i:i + 12]) for i in range(0, len(words), 12)) + "\n")


def build(_):
    OUT.mkdir(exist_ok=True)
    sh(["clang", "-O2", "-o", str(OUT / "measure"), "measure.c"])
    corpus()
    for p in ("wordcount", "nbody", "trees"):
        sh(["blood", "build", "-o", str(OUT / f"blood-{p}")], HERE / "blood" / p)
        sh(["go", "build", "-o", str(OUT / f"go-{p}"), f"./{p}"], HERE / "go")
        cls = OUT / f"classes-{p}"
        shutil.rmtree(cls, ignore_errors=True)
        sh(["javac", "-d", str(cls), f"{p.capitalize()}.java"], HERE / "java")
        sh(["jar", "--create", "--file", str(OUT / f"java-{p}.jar"), "--main-class", p.capitalize(), "-C", str(cls), "."])
    for name, prof in (("rust", "release"), ("rust-checked", "release-checked")):
        sh(["cargo", "build", "--profile", prof, "--target-dir", str(OUT / "cargo")], HERE / "rust")
        for p in ("wordcount", "nbody", "trees"):
            shutil.copy(OUT / "cargo" / prof / p, OUT / f"{name}-{p}")


def command(lang, prog):
    p = PROGRAM.get(prog, prog)
    if lang == "java":
        return ["java", "-jar", str(OUT / f"java-{p}.jar"), *ARGS[prog]]
    if lang == "python":
        return [sys.executable, str(HERE / "python" / f"{p}.py"), *ARGS[prog]]
    return [str(OUT / f"{lang}-{p}"), *ARGS[prog]]


def verify(_):
    for prog in ARGS:
        outs = {lang: subprocess.run(command(lang, prog), env=ENV, capture_output=True, check=True).stdout for lang in LANGS}
        same = len(set(outs.values())) == 1
        print(prog, "identical" if same else {k: v[:200] for k, v in outs.items()})
        if not same:
            sys.exit(1)


def timed(cmd, cwd=None, env=ENV):
    """Wall seconds, CPU seconds and peak RSS in MiB, measured by measure.c."""
    with tempfile.TemporaryFile() as log, tempfile.NamedTemporaryFile() as out:
        p = subprocess.run([str(OUT / "measure"), out.name, *cmd], cwd=cwd, env=env, stdout=log, stderr=log)
        if p.returncode:
            log.seek(0)
            sys.exit(f"{cmd} failed:\n{log.read().decode()[-2000:]}")
        wall, cpu, rss = map(float, out.read().split())
    return {"wall": wall, "cpu": cpu, "rss": rss / 1024}


def versions():
    cpu = next((l.split(":")[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")), "") if os.path.exists("/proc/cpuinfo") else platform.processor()
    return {"date": time.strftime("%Y-%m-%d", time.gmtime()), "cpu": cpu, "cpus": os.cpu_count(), "os": platform.platform(),
            "blood": sh(["blood", "--version"]), "clang": sh(["clang", "--version"]).split("\n")[0], "rust": sh(["rustc", "--version"]),
            "go": sh(["go", "version"]), "java": sh(["java", "-version"]).split("\n")[0], "python": platform.python_version()}


def run(a):
    data = {"versions": versions(), "runs": {}}
    r = random.Random(1)
    for prog in ARGS:
        if a.only and prog not in a.only:
            continue
        rows = {lang: [] for lang in LANGS}
        for i in range(a.runs + 1):  # the first round is a warm-up
            for lang in r.sample(LANGS, len(LANGS)):
                m = timed(command(lang, prog))
                if i:
                    rows[lang].append(m)
        data["runs"][prog] = rows
        print(prog, {k: round(statistics.median(x["wall"] for x in v), 3) for k, v in rows.items()}, flush=True)
    RESULTS.mkdir(exist_ok=True)
    (RESULTS / "runtime.json").write_text(json.dumps(data, indent=1) + "\n")


def allocator(a):
    """Is a lead in `trees` code generation or the allocator? Same Blood binary, with its per-thread cache on and off."""
    cmds = {"blood": (command("blood", "trees"), ENV), "blood, BLOOD_RT_NOCACHE=1": (command("blood", "trees"), ENV | {"BLOOD_RT_NOCACHE": "1"}),
            "rust": (command("rust", "trees"), ENV)}
    rows = {k: [] for k in cmds}
    for i in range(a.runs + 1):
        for k, (cmd, env) in cmds.items():
            m = timed(cmd, env=env)
            if i:
                rows[k].append(m)
    (RESULTS / "allocator.json").write_text(json.dumps(rows, indent=1) + "\n")


def builds(a):
    """Build wordcount from cold caches, then rebuild and re-check after editing how many words it prints."""
    spec = {
        "blood": (HERE / "blood/wordcount", "main.blood", r"top\.len\(\), \d+", "top.len(), {}", [["blood", "build", "-o", "app"]], [["blood", "check"]]),
        "rust": (HERE / "rust", "src/bin/wordcount.rs", r"take\(\d+\)", "take({})", [["cargo", "build", "--release", "--bin", "wordcount"]], [["cargo", "check", "--bin", "wordcount"]]),
        "go": (HERE / "go", "wordcount/main.go", r"min\(\d+", "min({}", [["go", "build", "-o", "app", "./wordcount"]], [["go", "vet", "./wordcount"]]),
        "java": (HERE / "java", "Wordcount.java", r"limit\(\d+\)", "limit({})",
                 [["javac", "-d", "classes", "Wordcount.java"], ["jar", "--create", "--file", "app.jar", "--main-class", "Wordcount", "-C", "classes", "."]],
                 [["javac", "-Xlint", "-proc:none", "-implicit:none", "-d", "check", "Wordcount.java"]]),
    }
    data = {"versions": versions(), "cold": {}, "edit_build": {}, "edit_check": {}}
    for k in ("cold", "edit_build", "edit_check"):
        data[k] = {lang: [] for lang in spec}
    n = 10
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        for i in range(a.runs + 1):
            for lang, (src, file, pat, new, build_cmds, check_cmds) in spec.items():
                work, cache = tmp / f"{lang}-{i}", tmp / f"cache-{lang}-{i}"
                shutil.copytree(src, work, ignore=shutil.ignore_patterns("target", "app"))
                env = ENV | {"GOCACHE": str(cache / "go"), "XDG_CACHE_HOME": str(cache), "BLOOD_CACHE_DIR": str(cache / "blood")}

                def go(cmds):
                    return sum(timed(c, work, env)["wall"] for c in cmds)

                def edit():
                    nonlocal n
                    n += 1
                    text, hits = re.subn(pat, new.format(n), (work / file).read_text())
                    assert hits == 1, (lang, hits)
                    (work / file).write_text(text)

                cold = go(build_cmds)
                edit()
                rebuilt = go(build_cmds)
                go(check_cmds)  # fill the check cache before measuring an edit against it
                edit()
                checked = go(check_cmds)
                if i:
                    data["cold"][lang].append(cold)
                    data["edit_build"][lang].append(rebuilt)
                    data["edit_check"][lang].append(checked)
                shutil.rmtree(work)
                shutil.rmtree(cache, ignore_errors=True)
    data["sizes"] = {p: {lang: (OUT / (f"java-{p}.jar" if lang == "java" else f"{lang}-{p}")).stat().st_size for lang in LANGS if lang != "python"}
                     for p in ("wordcount", "nbody", "trees")}
    stripped = OUT / "stripped"
    data["sizes_stripped"] = {p: {} for p in data["sizes"]}
    for p in data["sizes"]:
        for lang in ("blood", "rust", "go"):
            sh(["strip", "-o", str(stripped), str(OUT / f"{lang}-{p}")])
            data["sizes_stripped"][p][lang] = stripped.stat().st_size
    (RESULTS / "builds.json").write_text(json.dumps(data, indent=1) + "\n")


def spread(xs, digits=3):
    return f"{statistics.median(xs):.{digits}f} ({min(xs):.{digits}f}–{max(xs):.{digits}f})"


def report(_):
    rt, b = (json.loads((RESULTS / f).read_text()) for f in ("runtime.json", "builds.json"))
    out = ["# Benchmark results", "", "```", *(f"{k}: {v}" for k, v in rt["versions"].items()), "```", ""]
    n = len(next(iter(rt["runs"].values()))["blood"])
    for title, key, digits in (("Wall time in seconds", "wall", 3), ("CPU time in seconds", "cpu", 3), ("Peak RSS in MiB", "rss", 1)):
        out += [f"## {title}", "", f"Median (min–max) of {n} runs after a warm-up.", "", "| Language | " + " | ".join(rt["runs"]) + " |", "|---|" + "---:|" * len(rt["runs"])]
        out += [f"| {lang} | " + " | ".join(spread([x[key] for x in rows[lang]], digits) for rows in rt["runs"].values()) + " |" for lang in LANGS] + [""]
    al = json.loads((RESULTS / "allocator.json").read_text())
    out += ["## trees, with Blood's allocator cache on and off", "", "| Variant | wall s | peak RSS MiB |", "|---|---:|---:|"]
    out += [f"| {k} | {spread([x['wall'] for x in v])} | {spread([x['rss'] for x in v], 1)} |" for k, v in al.items()] + [""]
    n = len(b["cold"]["blood"])
    out += ["## Build time in seconds (wordcount)", "", f"Median (min–max) of {n} runs after a warm-up. Cold means empty compiler caches.", "",
            "| Language | cold build | build after an edit | check after an edit |", "|---|---:|---:|---:|"]
    out += [f"| {lang} | " + " | ".join(spread(b[k][lang]) for k in ("cold", "edit_build", "edit_check")) + " |" for lang in b["cold"]] + [""]
    out += ["## Artifact size in KiB", "", "Default release build, with the size after `strip` in parentheses.", "", "| Language | " + " | ".join(b["sizes"]) + " |", "|---|---:|---:|---:|"]
    for lang in LANGS[:-1]:
        out.append(f"| {lang} | " + " | ".join(f"{b['sizes'][p][lang] / 1024:,.0f}" + (f" ({b['sizes_stripped'][p][lang] / 1024:,.0f})" if lang in b["sizes_stripped"][p] else "") for p in b["sizes"]) + " |")
    (RESULTS / "bench.md").write_text("\n".join(out) + "\n")
    print("\n".join(out))


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("step", choices=["build", "verify", "run", "allocator", "builds", "report"])
    p.add_argument("--runs", type=int, default=10)
    p.add_argument("--only", nargs="*")
    a = p.parse_args()
    globals()[a.step](a)
