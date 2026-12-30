#!/usr/bin/env python3
"""Memory benchmark harness. Needs Docker and Python 3.11+, nothing else.

  bench.py build                 build every image
  bench.py rows [--rounds 3]     one change at a time from the default baseline
  bench.py limits CONFIG 256 ..  hard-limit search for one configuration
  bench.py soak CONFIG MIB       long run at one limit
  bench.py nmt                   Native Memory Tracking breakdown
  bench.py classes               loaded classes per variant
  bench.py report                results/*.json -> results/results.md
"""
import argparse, json, os, re, shlex, statistics, subprocess, sys, time
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESULTS = ROOT / "results"
NET, DB, APP, PROBE = "minmem", "minmem-db", "minmem-app", "minmem-probe"
POSTGRES = "postgres:18.7-alpine"
PYTHON = "python:3.13-alpine"

# CPU layout: app on two cores, Postgres on one, load generator on one.
APP_CPUS = os.environ.get("APP_CPUS", "0,1")
DB_CPUS = os.environ.get("DB_CPUS", "2")
LOAD_CPUS = os.environ.get("LOAD_CPUS", "3")

SERIAL = "-XX:+UseSerialGC"
COH = "-XX:+UseCompactObjectHeaders"
C1 = "-XX:TieredStopAtLevel=1"
AOT = "-XX:AOTCache=/app/app.aot"
# Map the CDS/AOT archive at its preferred address instead of a random one, so its pages
# stay clean and file-backed. Diagnostic flag; it gives up ASLR for the archive.
NORELOC = "-XX:+UnlockDiagnosticVMOptions -XX:ArchiveRelocationMode=0"
MANUAL_CP = "-cp /app/app.jar com.stevenpg.flightops.ManualApplication"

# name: (image target, JVM flags, extra environment, extra docker args)
ROWS = {
    "baseline":         ("jvm", "", {}),
    # collector
    "g1":               ("jvm", "-XX:+UseG1GC", {}),
    "jdk27":            ("jdk27", "", {}),
    "jdk27-serial":     ("jdk27", SERIAL, {}),
    # heap
    "xmx128":           ("jvm", "-Xmx128m", {}),
    "xmx64":            ("jvm", "-Xmx64m", {}),
    "xmx48":            ("jvm", "-Xmx48m", {}),
    "compact-headers":  ("jvm", COH, {}),
    "xmx48-compact":    ("jvm", f"-Xmx48m {COH}", {}),
    # compiled code
    "codecache-32m":    ("jvm", "-XX:ReservedCodeCacheSize=32m", {}),
    "c1-only":          ("jvm", C1, {}),
    # threads
    "xss256k":          ("jvm", "-Xss256k", {}),
    "tomcat-10":        ("jvm", "", {"SERVER_TOMCAT_THREADS_MAX": "10"}),
    "virtual-threads":  ("jvm", "", {"SPRING_THREADS_VIRTUAL_ENABLED": "true"}),
    "hikari-3":         ("jvm", "", {"SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE": "3"}),
    # native allocator
    "malloc-arena-1":   ("jvm", "", {"MALLOC_ARENA_MAX": "1"}),
    "trim-native-heap": ("jvm", "-XX:TrimNativeHeapInterval=5000", {}),
    "alpine-musl":      ("alpine", "", {}),
    # class metadata and wiring
    "aot-cache":        ("aot", AOT, {}),
    "aot-cache-fixed":  ("aot", f"{AOT} {NORELOC}", {}),
    "lazy-init":        ("jvm", "", {"SPRING_MAIN_LAZY_INITIALIZATION": "true"}),
    "spring-aot":       ("springaot", "-Dspring.aot.enabled=true", {}),
    "no-actuator":      ("slim", "", {}),
    "manual-wiring":    ("slim", "", {}, MANUAL_CP),
    "jdbc":             ("jdbc", "", {}),
    "no-spring":        ("plain", "", {}),
    # a different runtime
    "native":           ("native", None, {}),
}

# Combined configurations: everything above that paid for itself, together. These run
# as rows too (at 1 GiB), and are what the limit search and the soak use.
SMALL_JVM = f"{SERIAL} {COH} {C1} {AOT} {NORELOC} -XX:TrimNativeHeapInterval=5000"
# The thread cap changes nothing at 16 clients and everything at 200: see results/conns.json.
SMALL_ENV = {"MALLOC_ARENA_MAX": "1", "SERVER_TOMCAT_THREADS_MAX": "10"}
CONFIGS = {
    "defaults":    ("jvm", "", {}),
    "tuned":       ("aot-coh", f"{SMALL_JVM} -Xmx56m", SMALL_ENV),
    "tuned-200-threads": ("aot-coh", f"{SMALL_JVM} -Xmx56m", {"MALLOC_ARENA_MAX": "1"}),
    "tuned-no-diagnostic": ("aot-coh", f"{SMALL_JVM} -Xmx56m".replace(f" {NORELOC}", ""), SMALL_ENV),
    "tuned-jdbc":  ("small", f"{SMALL_JVM} -Xmx28m", SMALL_ENV),
    "tuned-jdbc-no-diagnostic": ("small", f"{SMALL_JVM} -Xmx28m".replace(f" {NORELOC}", ""), SMALL_ENV),
    "tuned-plain": ("plain", f"{SERIAL} {COH} {C1} -XX:TrimNativeHeapInterval=5000 -Xmx20m", {"MALLOC_ARENA_MAX": "1"}),
    "native":      ("native", None, {}),
}
ROWS |= {k: v for k, v in CONFIGS.items() if k in ("tuned", "tuned-jdbc", "tuned-plain")}

IMAGES = ["jvm", "aot", "aot-coh", "springaot", "slim", "jdbc", "plain", "small", "nmt", "alpine", "jdk27", "native"]


def sh(*cmd, check=True, timeout=None):
    r = subprocess.run([str(c) for c in cmd], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode:
        sys.exit(f"{shlex.join(map(str, cmd))}\n{r.stdout[-3000:]}\n{r.stderr[-6000:]}")
    return r.stdout.strip()


def build(only=None):
    extra = shlex.split(os.environ.get("DOCKER_BUILD_ARGS", ""))
    for target in only or IMAGES:
        t0 = time.time()
        sh("docker", "build", *extra, "--target", target, "-t", f"minmem:{target}", ROOT)
        print(f"built minmem:{target} in {time.time() - t0:.0f}s", flush=True)
    if not only:
        sh("docker", "build", "-t", "minmem:loadgen", ROOT / "loadgen")


# ---------------------------------------------------------------- environment

def infra_up():
    infra_down()
    sh("docker", "network", "create", NET)
    # fsync is off and data lives in tmpfs so disk speed stays out of the numbers.
    sh("docker", "run", "-d", "--name", DB, "--network", NET, "--network-alias", "db", "--cpuset-cpus", DB_CPUS,
       "--tmpfs", "/var/lib/postgresql", "-e", "POSTGRES_USER=flightops", "-e", "POSTGRES_PASSWORD=flightops",
       "-v", f"{ROOT / 'db' / 'init.sql'}:/docker-entrypoint-initdb.d/init.sql:ro", POSTGRES,
       "-c", "fsync=off", "-c", "synchronous_commit=off", "-c", "full_page_writes=off")
    # The probe reads /proc and cgroup files from outside the app's cgroup, so
    # measuring never costs the app memory.
    sh("docker", "run", "-d", "--name", PROBE, "--privileged", "--pid", "host", "--cgroupns", "host",
       "-v", "/sys/fs/cgroup:/sys/fs/cgroup:ro", PYTHON, "sleep", "infinity")
    for _ in range(60):
        if "50000" in sh("docker", "exec", DB, "psql", "-h", "127.0.0.1", "-U", "flightops", "-tAc",
                         "select count(*) from flight", check=False):
            return
        time.sleep(1)
    sys.exit("Postgres did not come up")


def infra_down():
    sh("docker", "rm", "-f", "-v", APP, DB, PROBE, "minmem-load", check=False)
    sh("docker", "network", "rm", NET, check=False)


def reset_db():
    sh("docker", "exec", DB, "psql", "-U", "flightops", "-qc", "delete from flight where id > 50000",
       "-c", "vacuum analyze flight", "-c", "checkpoint")


def drop_caches():
    """Evict the page cache so file-backed pages (libjvm.so, jars, the AOT cache) are
    charged to the container under test instead of being left over from an earlier one."""
    sh("docker", "exec", PROBE, "sh", "-c", "sync; echo 3 > /proc/sys/vm/drop_caches")


PROBE_SCRIPT = r"""
import glob, re, sys, json
pid = sys.argv[1]; out = {}
for line in open(f'/proc/{pid}/status'):
    k, v = line.split(':', 1)
    if k in ('VmRSS', 'VmHWM', 'RssAnon', 'RssFile'): out[k] = int(v.split()[0]) / 1024
    if k == 'Threads': out[k] = int(v)
out['majflt'] = int(open(f'/proc/{pid}/stat').read().rsplit(')', 1)[1].split()[9])
cg = dict((l.split(':')[1], l.strip().split(':', 2)[2]) for l in open(f'/proc/{pid}/cgroup'))
def rd(p):
    try: return open(p).read()
    except OSError: return ''
v1 = next((v for k, v in cg.items() if 'memory' in k.split(',')), None)
if v1 is not None:
    d = '/sys/fs/cgroup/memory' + v1
    out['cg'] = 1; out['usage'] = int(rd(d + '/memory.usage_in_bytes')) / 2**20
    out['peak'] = int(rd(d + '/memory.max_usage_in_bytes')) / 2**20
    out['limit'] = int(rd(d + '/memory.limit_in_bytes')) / 2**20
    st = dict(l.split() for l in rd(d + '/memory.stat').splitlines())
    out['anon'] = int(st['total_rss']) / 2**20; out['inactive_file'] = int(st['total_inactive_file']) / 2**20
    out['file_charged'] = int(st['total_cache']) / 2**20
else:
    d = '/sys/fs/cgroup' + cg['']
    out['cg'] = 2; out['usage'] = int(rd(d + '/memory.current')) / 2**20
    out['peak'] = int(rd(d + '/memory.peak') or 0) / 2**20
    lim = rd(d + '/memory.max').strip(); out['limit'] = None if lim == 'max' else int(lim) / 2**20
    st = dict(l.split() for l in rd(d + '/memory.stat').splitlines())
    out['anon'] = int(st['anon']) / 2**20; out['inactive_file'] = int(st['inactive_file']) / 2**20
    out['file_charged'] = int(st['file']) / 2**20
print(json.dumps(out))
"""


def probe(pid):
    r = subprocess.run(["docker", "exec", PROBE, "python", "-c", PROBE_SCRIPT, str(pid)], capture_output=True, text=True)
    return json.loads(r.stdout) if r.returncode == 0 else None


def inspect(fmt):
    return sh("docker", "inspect", "-f", fmt, APP, check=False)


WAIT_SCRIPT = r"""
import http.client, sys, time
end = time.time() + float(sys.argv[1])
while time.time() < end:
    try:
        c = http.client.HTTPConnection('app', 8080, timeout=30); c.request('GET', '/api/flights/1')
        if c.getresponse().status == 200: print('%.6f' % time.time()); sys.exit(0)
    except OSError: pass
    time.sleep(0.02)
sys.exit(1)
"""


# ---------------------------------------------------------------- one run

def run_app(image, flags, env, main="-jar /app/app.jar", limit=1024, entry="java"):
    sh("docker", "rm", "-f", APP, check=False)
    args = ["docker", "run", "-d", "--name", APP, "--network", NET, "--network-alias", "app",
            "--memory", f"{limit}m", "--memory-swap", f"{limit}m", "--cpuset-cpus", APP_CPUS]
    for k, v in env.items():
        args += ["-e", f"{k}={v}"]
    if flags is None:
        args += [f"minmem:{image}"]
    else:
        args += ["--entrypoint", entry, f"minmem:{image}", "-Xlog:gc", *shlex.split(flags), *shlex.split(main)]
    sh(*args)
    return datetime.fromisoformat(re.sub(r"(\.\d{6})\d*Z", r"\1+00:00", inspect("{{.State.StartedAt}}"))).timestamp()


def gc_summary(log, seconds):
    """Pauses in the last `seconds` of the log, from -Xlog:gc lines: [12.3s][info][gc] GC(7) Pause Young ... 4.5ms"""
    lines = [(float(m[1]), float(m[2]), "Full" in m[0])
             for m in re.finditer(r"\[(\d+\.\d+)s\].*?Pause.*? (\d+\.\d+)ms", log)]
    lines = [x for x in lines if x[0] >= seconds[0]]
    return {"gc_count": len(lines), "gc_full": sum(x[2] for x in lines), "gc_ms": round(sum(x[1] for x in lines), 1),
            "gc_pct": round(sum(x[1] for x in lines) / 10 / (seconds[1] - seconds[0]), 2)}


def measure(name, spec, limit=1024, warmup=30, duration=20, conns=16, start_timeout=180, idle=5, cold=False):
    image, flags, env, *rest = spec
    reset_db()
    if cold:
        # Remove the previous app first: the kernel does not evict pages a live process has
        # mapped, and a warm cache would be charged to the old container, flattering this one.
        sh("docker", "rm", "-f", APP, check=False)
        drop_caches()
    started = run_app(image, flags, env, *(rest[:1] or ["-jar /app/app.jar"]), limit=limit)
    out = {"name": name, "limit": limit, "image": image, "flags": flags, "env": env}

    def failed(why):
        log = sh("docker", "logs", APP, check=False)
        out.update(ok=False, why=why, oom_killed=inspect("{{.State.OOMKilled}}") == "true",
                   exit=inspect("{{.State.ExitCode}}"), java_oom="OutOfMemoryError" in log)
        logs = RESULTS / "logs"; logs.mkdir(parents=True, exist_ok=True)
        r = subprocess.run(["docker", "logs", APP], capture_output=True, text=True)
        (logs / f"{name}-{limit}.log").write_text(r.stdout + r.stderr)
        return out

    wait = subprocess.Popen(["docker", "run", "--rm", "--network", NET, "--cpuset-cpus", LOAD_CPUS, PYTHON,
                             "python", "-c", WAIT_SCRIPT, str(start_timeout)], stdout=subprocess.PIPE, text=True)
    while wait.poll() is None:
        if inspect("{{.State.Running}}") != "true":
            wait.kill(); wait.wait()
            return failed("died during startup")
        time.sleep(0.25)
    if wait.returncode:
        return failed("not ready in time")
    out["startup_s"] = round(float(wait.stdout.read()) - started, 2)

    pid = inspect("{{.State.Pid}}")
    time.sleep(idle)
    p = probe(pid)
    if p is None:
        return failed("died while idle")
    out["idle"] = p

    t_load = time.time() - started
    load = subprocess.Popen(["docker", "run", "--rm", "--name", "minmem-load", "--network", NET, "--cpuset-cpus", LOAD_CPUS,
                             "minmem:loadgen", "-c", str(conns), "-warmup", f"{warmup}s", "-d", f"{duration}s"],
                            stdout=subprocess.PIPE, text=True)
    samples, t0 = [], time.time()
    while load.poll() is None:
        p = probe(pid)
        if p:
            p["t"] = round(time.time() - t0, 1)
            samples.append(p)
        elif inspect("{{.State.Running}}") != "true":
            sh("docker", "kill", "minmem-load", check=False)
            load.wait()
            out["died_after_s"] = round(time.time() - t0)
            return failed("died under load")
        time.sleep(1 if duration <= 60 else 5)
    result = load.stdout.read()
    if inspect("{{.State.Running}}") != "true" or not result:
        return failed("died under load")
    t_end = time.time() - started
    out["load"] = json.loads(result)
    window = [s for s in samples if s["t"] >= warmup] or samples
    out["loaded"] = max(window, key=lambda s: s["VmRSS"])
    out["majflt_load"] = samples[-1]["majflt"] - samples[0]["majflt"]
    log = subprocess.run(["docker", "logs", APP], capture_output=True, text=True)
    log = log.stdout + log.stderr
    if flags is not None:
        out["gc"] = gc_summary(log, (t_load + warmup, t_end))
    out["java_oom"] = "OutOfMemoryError" in log
    m = re.search(r"Started .*? in ([\d.]+) seconds", log)
    out["spring_started_s"] = float(m[1]) if m else None
    errors = out["load"]["errors"] + out["load"]["warmup_errors"]
    out["ok"] = errors == 0 and not out["java_oom"]
    if not out["ok"]:
        out["why"] = f"{errors} failed requests" + (", OutOfMemoryError" if out["java_oom"] else "")
    return out


def line(r):
    if "load" not in r:
        return f"{r['name']:18} {r['limit']:5}m  FAILED: {r['why']} (exit {r['exit']}, OOMKilled={r['oom_killed']})"
    gc = r.get("gc", {})
    return (f"{r['name']:18} {r['limit']:5}m  start {r['startup_s']:6.2f}s  idle {r['idle']['VmRSS']:5.0f}  "
            f"load {r['loaded']['VmRSS']:5.0f} (anon {r['loaded']['RssAnon']:4.0f})  peak-cg {r['loaded']['peak']:5.0f}  "
            f"{r['load']['rps']:6.0f} rps  p99 {r['load']['p99_ms']:6.1f}ms  gc {gc.get('gc_pct', 0):4.1f}%  "
            f"majflt {r['majflt_load']:6}  file {r['loaded']['RssFile']:3.0f}/{r['loaded']['file_charged']:3.0f} charged  {'ok' if r['ok'] else 'NOT OK: ' + r['why']}")


def append(file, r):
    RESULTS.mkdir(exist_ok=True)
    path = RESULTS / file
    data = json.loads(path.read_text()) if path.exists() else []
    data.append(r)
    path.write_text(json.dumps(data, indent=1))


# ---------------------------------------------------------------- commands

def cmd_rows(a):
    names = a.only.split(",") if a.only else list(ROWS)
    # Whole rounds, not repeats back to back, so a slow minute on the host
    # does not land on a single row.
    for rnd in range(a.rounds):
        for name in names:
            r = measure(name, ROWS[name], **({"warmup": 3, "duration": 3, "idle": 1} if a.smoke else {}))
            r["round"] = rnd
            append(a.out, r)
            print(line(r), flush=True)


def cmd_limits(a):
    for rnd in range(a.repeats):
        for mib in a.limits:
            r = measure(a.config, CONFIGS[a.config], limit=mib, warmup=10, duration=a.duration, conns=a.conns, cold=True)
            r["conns"] = a.conns
            r["round"] = rnd
            append(a.out, r)
            print(line(r), flush=True)


def cmd_soak(a):
    r = measure(a.config, CONFIGS[a.config], limit=a.mib, warmup=30, duration=a.minutes * 60, cold=True)
    append("soak.json", r)
    print(line(r), flush=True)


def cmd_nmt(a):
    out = {}
    for name in ("baseline", "tuned"):
        image, flags, env, *_ = {"baseline": ROWS["baseline"], "tuned": CONFIGS["tuned"]}[name]
        flags = flags.replace(AOT, "")          # jcmd needs the JDK image, which has no AOT cache
        reset_db()
        run_app("nmt", "-XX:NativeMemoryTracking=summary " + flags, env)
        sh("docker", "run", "--rm", "--network", NET, PYTHON, "python", "-c", WAIT_SCRIPT, "120")
        time.sleep(10)
        for phase in ("idle", "load"):
            if phase == "load":
                sh("docker", "run", "--rm", "--network", NET, "--cpuset-cpus", LOAD_CPUS, "minmem:loadgen", "-warmup", "30s", "-d", "30s")
            text = sh("docker", "exec", APP, "jcmd", "1", "VM.native_memory", "summary")
            (RESULTS / f"nmt-{name}-{phase}.txt").write_text(text + "\n")
            cats = {m[1].strip(): round(int(m[2]) / 1024, 1)
                    for m in re.finditer(r"-\s+([A-Za-z ]+) \(reserved=\d+KB, committed=(\d+)KB", text)}
            cats["Total"] = round(int(re.search(r"Total: .*committed=(\d+)KB", text)[1]) / 1024, 1)
            cats["RSS"] = round(probe(inspect("{{.State.Pid}}"))["VmRSS"], 1)
            out[f"{name}-{phase}"] = cats
        # Live set: what survives a full collection.
        sh("docker", "exec", APP, "jcmd", "1", "GC.run")
        (RESULTS / f"heap-{name}.txt").write_text(sh("docker", "exec", APP, "jcmd", "1", "GC.heap_info") + "\n\n"
            + "\n".join(sh("docker", "exec", APP, "jcmd", "1", "GC.class_histogram").splitlines()[:23]) + "\n\n"
            + sh("docker", "exec", APP, "jcmd", "1", "VM.metaspace", "basic") + "\n")
    (RESULTS / "nmt.json").write_text(json.dumps(out, indent=1))
    print(json.dumps(out, indent=1))


def cmd_classes(a):
    """Classes loaded by each variant after startup and a few seconds of traffic."""
    out = {}
    for name in ("baseline", "spring-aot", "no-actuator", "manual-wiring", "jdbc", "no-spring"):
        image, flags, env, *rest = ROWS[name]
        reset_db()
        run_app(image, "-Xlog:class+load:file=/tmp/classes.log " + flags, env, *rest)
        sh("docker", "run", "--rm", "--network", NET, PYTHON, "python", "-c", WAIT_SCRIPT, "120")
        sh("docker", "run", "--rm", "--network", NET, "--cpuset-cpus", LOAD_CPUS, "minmem:loadgen", "-warmup", "0s", "-d", "5s")
        out[name] = int(sh("docker", "exec", APP, "sh", "-c", "cat /tmp/classes.log* | grep -c 'source:'"))
        print(name, out[name], flush=True)
    (RESULTS / "classes.json").write_text(json.dumps(out, indent=1))


def cmd_report(a):
    from report import render
    (RESULTS / "results.md").write_text(render(RESULTS))
    print((RESULTS / "results.md").read_text())


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build"); b.add_argument("only", nargs="*")
    r = sub.add_parser("rows"); r.add_argument("--rounds", type=int, default=3); r.add_argument("--only"); r.add_argument("--out", default="rows.json")
    r.add_argument("--smoke", action="store_true", help="a few seconds per row, to check that everything runs")
    l = sub.add_parser("limits"); l.add_argument("config"); l.add_argument("limits", nargs="+", type=int)
    l.add_argument("--repeats", type=int, default=3); l.add_argument("--duration", type=int, default=60); l.add_argument("--conns", type=int, default=16); l.add_argument("--out", default="limits.json")
    s = sub.add_parser("soak"); s.add_argument("config"); s.add_argument("mib", type=int); s.add_argument("--minutes", type=int, default=15)
    sub.add_parser("nmt"); sub.add_parser("classes"); sub.add_parser("report")
    a = ap.parse_args()
    if a.cmd == "build":
        build(a.only)
    elif a.cmd == "report":
        cmd_report(a)
    else:
        infra_up()
        try:
            globals()["cmd_" + a.cmd](a)
        finally:
            infra_down()
