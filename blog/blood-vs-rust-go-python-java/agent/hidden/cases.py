"""The hidden tests. Each case is (name, function(run, tmpdir)) and fails by raising.

run(args, stdin=b"", timeout=...) -> CompletedProcess with bytes output.
"""
import datetime as dt
import os
import random
import re
import time

import ref_logtop
import ref_sheet


def eq(got, want, what="stdout"):
    if got != want:
        raise AssertionError(f"{what}: got {got[:300]!r}, want {want[:300]!r}")


# ---------------------------------------------------------------- sheet

def sheet_ok(src, want=None, timeout=10):
    def check(run, tmp):
        text = src() if callable(src) else src
        ref = ref_sheet.run(text)[1]
        if want is not None:
            assert ref == want, "the reference disagrees with the hand-written expectation"
        p = run([], text.encode(), timeout=timeout)
        eq(p.stdout, ref.encode())
        if p.returncode:
            raise AssertionError(f"exit: got {p.returncode}, want 0")
    return check


def sheet_bad(src, line):
    def check(run, tmp):
        assert ref_sheet.run(src) == (2, line)
        p = run([], src.encode())
        if p.returncode != 2:
            raise AssertionError(f"exit: got {p.returncode}, want 2")
        eq(p.stdout, b"")
        if not re.search(rb"(?<!\d)%d(?!\d)" % line, p.stderr):
            raise AssertionError(f"stderr lacks line number {line}: {p.stderr[:200]!r}")
    return check


def chain():
    order = list(range(2, 50001))
    random.Random(1).shuffle(order)
    return "A1 = 1\n" + "".join(f"A{i} = A{i-1} + 1\n" for i in order)


def big_sheet():
    r = random.Random(2)
    out = []
    for i in range(1, 100001):
        a, b = (f"{r.choice('ABC')}{r.randint(max(1, i // 3 - 50), max(1, i // 3))}" for _ in "ab")
        out.append(f"{'ABC'[i % 3]}{i // 3 + 1} = SUM({a}, 3) - MAX({b}, {r.randint(1, 99)}) / 7\n")
    return "".join(out)


def fuzz_sheet():
    r = random.Random(3)

    def expr(d):
        k = r.randint(0, 9)
        if d == 0 or k < 2:
            return r.choice([str(r.randint(0, 12)), f"{r.choice('AB')}{r.randint(1, 45)}", "9223372036854775807"])
        if k < 7:
            return f"{expr(d-1)} {r.choice('+-*/')} {expr(d-1)}"
        if k == 7:
            return f"({expr(d-1)})"
        if k == 8:
            return f"-{expr(d-1)}"
        return f"{r.choice(['SUM', 'MIN', 'MAX'])}({expr(d-1)},{expr(d-1)})"

    return "".join(f"{r.choice('AB')}{r.randint(1, 40)} = {expr(2)}\n" for _ in range(70))


I64 = "9223372036854775807"
SHEET = [
    ("arithmetic", sheet_ok("A1 = 2 + 3 * 4\nA2 = (2 + 3) * 4\nA3 = 10 - 4 - 3\nA4 = 100 / 10 / 5\n",
                            "A1 = 14\nA2 = 20\nA3 = 3\nA4 = 2\n")),
    ("truncating_division", sheet_ok("A1 = -7 / 2\nA2 = 7 / -2\nA3 = -7 / -2\n", "A1 = -3\nA2 = -3\nA3 = 3\n")),
    ("unary_minus", sheet_ok("A1 = --3\nA2 = 2 * -3\nA3 = -A1 + 1\nA4 = 2 - -2\n", "A1 = 3\nA2 = -6\nA3 = -2\nA4 = 4\n")),
    ("functions", sheet_ok("A1 = SUM(1, 2, 3 * 2)\nA2 = MIN(4, -1)\nA3 = MAX(A1, A2, 7)\nA4 = SUM( 5 )\n",
                           "A1 = 9\nA2 = -1\nA3 = 9\nA4 = 5\n")),
    ("order_blank_comment_tabs", sheet_ok("\n  # note\nAA1 = 1\n\tB2\t=\t2 \nA10 = 3\nA9 = 4\nZ1 = 5\n#A1 = x\n",
                                          "A9 = 4\nA10 = 3\nB2 = 2\nZ1 = 5\nAA1 = 1\n")),
    ("last_definition_wins", sheet_ok("A1 = B1\nB1 = 1\nA1 = 7 +\nA1 = 9\n", "A1 = 9\nB1 = 1\n")),
    ("parse_errors", sheet_ok("A1 = 1 +\nA2 = +1\nA3 = SUM()\nA4 = a1\nA5 =\nA6 = 1 2\nA7 = A01\nA8 = (1\nA9 = sum(1)\nB1 = A1 + 1\n",
                              "".join(f"A{i} = #PARSE\n" for i in range(1, 10)) + "B1 = #PARSE\n")),
    ("literal_limit", sheet_ok(f"A1 = {I64}\nA2 = 9223372036854775808\nA3 = -9223372036854775808\nA4 = -{I64} - 1\n",
                               f"A1 = {I64}\nA2 = #PARSE\nA3 = #PARSE\nA4 = -9223372036854775808\n")),
    ("overflow", sheet_ok(f"A1 = {I64} + 1\nA2 = {I64} * 2 / 2\nA3 = 0 - {I64} - 2\nA4 = SUM({I64}, 1, -1)\nA5 = 3037000500 * 3037000500\n",
                          "".join(f"A{i} = #OVERFLOW\n" for i in range(1, 6)))),
    ("min_value_traps", sheet_ok(f"A1 = -{I64} - 1\nA2 = A1 / -1\nA3 = -A1\nA4 = A1 * -1\nA5 = A1 / 1\n",
                                 "A1 = -9223372036854775808\nA2 = #OVERFLOW\nA3 = #OVERFLOW\nA4 = #OVERFLOW\nA5 = -9223372036854775808\n")),
    ("ref_and_div0", sheet_ok("A1 = Z9\nA2 = 1 / 0\nA3 = A2 + A1\nA4 = A1 + A2\nA5 = 0 * A2\n",
                              "A1 = #REF\nA2 = #DIV0\nA3 = #DIV0\nA4 = #REF\nA5 = #DIV0\n")),
    ("cycles", sheet_ok("A1 = A1\nB1 = C1\nC1 = B1 + 1\nD1 = 1 / 0 + B1\nE1 = Z9 + D1\nF1 = 1\n",
                        "A1 = #CYCLE\nB1 = #CYCLE\nC1 = #CYCLE\nD1 = #CYCLE\nE1 = #CYCLE\nF1 = 1\n")),
    ("parse_error_breaks_cycle", sheet_ok("A1 = B1\nB1 = A1 +\n", "A1 = #PARSE\nB1 = #PARSE\n")),
    ("nested_parens", sheet_ok("A1 = " + "(" * 100 + "1" + ")" * 100 + "\n", "A1 = 1\n")),
    ("bad_line_no_equals", sheet_bad("A1 = 1\n\n# c\nhello\n", 4)),
    ("bad_line_name", sheet_bad("A1 = 1\nA0 = 2\n", 2)),
    ("bad_line_long_name", sheet_bad("A1 = 1\nB1 = 1\nABCD1 = 2\n", 3)),
    ("fuzz", sheet_ok(fuzz_sheet)),
    ("chain_50000", sheet_ok(chain)),
    ("cells_100000", sheet_ok(big_sheet)),
]


# ---------------------------------------------------------------- logtop

def log_ok(data, want=None, timeout=10):
    def check(run, tmp):
        raw = data() if callable(data) else data
        ref = ref_logtop.run(raw)
        if want is not None:
            assert ref == want, f"the reference disagrees with the hand-written expectation: {ref!r}"
        path = os.path.join(tmp, "in.log")
        with open(path, "wb") as f:
            f.write(raw)
        p = run([path], timeout=timeout)
        eq(p.stdout, ref)
        if p.returncode:
            raise AssertionError(f"exit: got {p.returncode}, want 0")
    return check


def exits(args, code):
    def check(run, tmp):
        p = run([a.replace("TMP", tmp) for a in args])
        if p.returncode != code:
            raise AssertionError(f"exit: got {p.returncode}, want {code}")
        eq(p.stdout, b"")
        if not p.stderr and code == 3:
            raise AssertionError("nothing on stderr")
    return check


def big_log():
    r = random.Random(4)
    paths = [f"/api/v1/resource/{i:04d}/items" for i in range(2000)]
    ua = '"Mozilla/5.0 (X11; Linux x86_64) key=value"'
    return "".join(
        f"ts=2026-12-30T00:00:{i % 60:02d}Z method=GET path={paths[int(r.random() ** 2 * 2000)]} status={r.choice([200, 200, 404, 503])}"
        f" dur={r.randint(1, 900000)} ua={ua}\n" for i in range(500000)).encode()


def fuzz_log():
    r = random.Random(5)
    out = []
    for _ in range(3000):
        parts = [f"path=/p{r.randint(0, 6)}", f"status={r.choice([200, 499, 500, 599, 600, 99])}", f"dur={r.randint(0, 5000)}",
                 r.choice(['x="a b"', "x=", 'x=""', "x=a=b", "X=1", "x=1", "x=1", "_9=z"])]
        r.shuffle(parts)
        s = r.choice([" "] * 12 + ["  "]).join(parts)
        if r.random() < 0.1:
            i = r.randrange(len(s))
            s = s[:i] + r.choice(['"', " ", "=", ""]) + s[i + 1:]
        out.append(s)
    return "\n".join(out).encode()


G = b"path=/a status=200 dur=5"
LOGTOP = [
    ("basic", log_ok(b"path=/a status=200 dur=10\npath=/b status=500 dur=7\npath=/a status=503 dur=1\n",
                     b"/a count=2 errors=1 total=11 max=10\n/b count=1 errors=1 total=7 max=7\nlines=3 bad=0\n")),
    ("empty_file", log_ok(b"", b"lines=0 bad=0\n")),
    ("no_final_newline_and_blank_lines", log_ok(b"\n" + G + b"\n\n" + G, b"/a count=2 errors=0 total=10 max=5\nlines=2 bad=0\n")),
    ("quoted_values", log_ok(b'path="/a b=c" status="200" dur="5" ua="x = y"\n', b"/a b=c count=1 errors=0 total=5 max=5\nlines=1 bad=0\n")),
    ("any_key_order", log_ok(b"dur=5 x=1 status=599 path=/z y=\n", b"/z count=1 errors=1 total=5 max=5\nlines=1 bad=0\n")),
    ("top_five_and_ties", log_ok(b"".join(b"path=/%c status=200 dur=%d\n" % (c, d) for c, d in zip(b"gfedcba", [1, 9, 9, 9, 3, 3, 3])),
                                 b"".join(b"/%c count=1 errors=0 total=%d max=%d\n" % (c, d, d) for c, d in zip(b"defab", [9, 9, 9, 3, 3])) + b"lines=7 bad=0\n")),
    ("byte_order_ties", log_ok(b"path=/\xc3\xa9 status=200 dur=1\npath=/\xff status=200 dur=1\npath=/Z status=200 dur=1\npath=/a status=200 dur=1\npath=/\xf0\x9f\x98\x80 status=200 dur=1\n")),
    ("invalid_utf8_path", log_ok(b"path=/\xff\xfe status=200 dur=5\npath=/\xff\xfd status=200 dur=4\n",
                                 b"/\xff\xfe count=1 errors=0 total=5 max=5\n/\xff\xfd count=1 errors=0 total=4 max=4\nlines=2 bad=0\n")),
    ("spacing_is_strict", log_ok(b" " + G + b"\n" + G + b" \npath=/a  status=200 dur=5\n", b"lines=3 bad=3\n")),
    ("bad_keys_and_quotes", log_ok(b'Path=/a status=200 dur=5\n=x ' + G + b'\n' + G + b' x="a\n' + G + b' x="a"b\n' + G + b' x=a"b\n' + G + b" x=a=b\n" + G + b" x\n", b"lines=7 bad=7\n")),
    ("duplicate_key", log_ok(G + b" x=1 x=2\n" + G + b" path=/a\n" + G + b" x=1 y=1\n", b"/a count=1 errors=0 total=5 max=5\nlines=3 bad=2\n")),
    ("required_values", log_ok(b"path= status=200 dur=5\npath=/a status=600 dur=5\npath=/a status=099 dur=5\npath=/a status=20 dur=5\npath=/a status=200 dur=\npath=/a status=200 dur=-5\npath=/a dur=5\npath=/a status=200 dur=1234567890123456789\n", b"lines=8 bad=8\n")),
    ("long_durations", log_ok(b"path=/a status=200 dur=999999999999999999\n" * 9 + b"path=/b status=100 dur=000000000000000007\n",
                              b"/a count=9 errors=0 total=8999999999999999991 max=999999999999999999\n/b count=1 errors=0 total=7 max=7\nlines=10 bad=0\n")),
    ("fuzz", log_ok(fuzz_log)),
    ("missing_file", exits(["TMP/nope.log"], 3)),
    ("usage", exits([], 64)),
    ("usage_two_args", exits(["TMP/a", "TMP/b"], 64)),
    ("large_file", log_ok(big_log, timeout=20)),
]


# ---------------------------------------------------------------- sweep

def day(ago):
    return (dt.datetime.now(dt.timezone.utc).date() - dt.timedelta(days=ago)).isoformat()


def tree(root):
    out = {}
    for base, dirs, files in os.walk(root):
        rel = os.path.relpath(base, root)
        for f in files:
            with open(os.path.join(base, f), "rb") as h:
                out[os.path.normpath(os.path.join(rel, f))] = h.read().decode()
        for d in dirs:
            out[os.path.normpath(os.path.join(rel, d)) + "/"] = ""
    return out


def sweep(conf, files, stdout=None, after=None, code=0, args=(), stderr=None, log=()):
    """files, after and stdout may contain {N}, replaced by the date N days ago."""
    def sub(s):
        return re.sub(r"\{(-?\d+)\}", lambda m: day(int(m[1])), s)

    def check(run, tmp):
        while dt.datetime.now(dt.timezone.utc).strftime("%H:%M") == "23:59":  # do not straddle midnight
            time.sleep(1)
        root = os.path.join(tmp, "d")
        os.mkdir(root)
        put = {sub(k): k for k in files}
        if conf is not None:
            put["retention.conf"] = conf
        for name, body in put.items():
            path = os.path.join(root, name)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            if not name.endswith("/"):
                with open(path, "w") as f:
                    f.write(body)
        before = tree(root)
        t0 = int(time.time())
        p = run([*args, root])
        t1 = int(time.time()) + 1
        if p.returncode != code:
            raise AssertionError(f"exit: got {p.returncode}, want {code}; stderr {p.stderr[:200]!r}")
        eq(p.stdout, sub(stdout or "").encode())
        if stderr and stderr not in p.stderr:
            raise AssertionError(f"stderr: got {p.stderr[:200]!r}, want {stderr!r}")
        if code and not p.stderr:
            raise AssertionError("nothing on stderr")
        now = tree(root)
        lines = now.pop("sweep.log", None)
        old = before.pop("sweep.log", None)
        if log:
            added = (lines or "")[len(old or ""):]
            if old and not (lines or "").startswith(old):
                raise AssertionError("sweep.log was not appended to")
            rows = [r.split(" ", 1) for r in added.splitlines()]
            if [r[-1] for r in rows] != [sub(x) for x in log] or not all(r[0].isdigit() and t0 <= int(r[0]) <= t1 for r in rows):
                raise AssertionError(f"sweep.log: got {added!r}")
        elif lines != old:
            raise AssertionError(f"sweep.log changed: {lines!r}")
        want = before if after is None else {sub(k): v for k, v in after.items()} | {"retention.conf": conf}
        if now != want:
            raise AssertionError(f"files: got {sorted(now.items())}, want {sorted(want.items())}")
    return check


STD = "# policy\n\n.log 7 archive\n.tmp 0 delete\n.tar.gz   30   delete\n"
MIX = ["app-{8}.log", "app-{7}.log", "b-{1}.tmp", "c-{0}.tmp", "d-{31}.tar.gz", "notes.txt"]
MIX_OUT = "archive app-{8}.log\ndelete b-{1}.tmp\ndelete d-{31}.tar.gz\narchived=1 deleted=2 kept=2 ignored=1\n"
SWEEP = [
    ("mixed", sweep(STD, MIX, MIX_OUT,
                    {"archive/": "", "archive/app-{8}.log": "app-{8}.log", "app-{7}.log": "app-{7}.log", "c-{0}.tmp": "c-{0}.tmp", "notes.txt": "notes.txt"},
                    log=["archive app-{8}.log", "delete b-{1}.tmp", "delete d-{31}.tar.gz"])),
    ("dry_run", sweep(STD, MIX, MIX_OUT, args=["--dry-run"])),
    ("nothing_to_do", sweep(STD, [], "archived=0 deleted=0 kept=0 ignored=0\n")),
    ("future_kept", sweep(".log 0 delete\n", ["a-{-3}.log", "a-{0}.log"], "archived=0 deleted=0 kept=2 ignored=0\n")),
    ("collisions", sweep(".log 1 archive\n", ["a-{5}.log", "archive/a-{5}.log", "archive/a-{5}.log.1", "archive/a-{5}.log.3"],
                         "archive a-{5}.log\narchived=1 deleted=0 kept=0 ignored=0\n",
                         {"archive/": "", "archive/a-{5}.log": "archive/a-{5}.log", "archive/a-{5}.log.1": "archive/a-{5}.log.1",
                          "archive/a-{5}.log.2": "a-{5}.log", "archive/a-{5}.log.3": "archive/a-{5}.log.3"}, log=["archive a-{5}.log"])),
    ("first_rule_wins", sweep(".log 100 delete\n.log 1 archive\n", ["a-{50}.log"], "archived=0 deleted=0 kept=1 ignored=0\n")),
    ("ignored_names", sweep(".log 0 delete\n", ["-{9}.log", "a{9}.log", "a-2026-02-30.log", "a-2025-13-01.log", "a-{9}.log.gz", "a-{9}", "a-{9}x.log", "a-2023-02-29.log", "a-26-01-01.log"],
                            "archived=0 deleted=0 kept=0 ignored=9\n")),
    ("leap_day_and_old_dates", sweep(".log 36500 archive\n.txt 36500 delete\n", ["a-2024-02-29.log", "b-1899-12-31.txt"],
                                     "delete b-1899-12-31.txt\narchived=0 deleted=1 kept=1 ignored=0\n", {"a-2024-02-29.log": "a-2024-02-29.log"},
                                     log=["delete b-1899-12-31.txt"])),
    ("subdirectories_untouched", sweep(".log 0 delete\n", ["sub/a-{9}.log", "x-{9}.log/keep"], "archived=0 deleted=0 kept=0 ignored=0\n")),
    ("byte_order", sweep(".log 0 delete\n", ["b-{9}.log", "B-{9}.log", "a-{9}.log", "a_-{9}.log", "\u00e9-{9}.log"],
                         "delete B-{9}.log\ndelete a-{9}.log\ndelete a_-{9}.log\ndelete b-{9}.log\ndelete \u00e9-{9}.log\narchived=0 deleted=5 kept=0 ignored=0\n", {},
                         log=["delete B-{9}.log", "delete a-{9}.log", "delete a_-{9}.log", "delete b-{9}.log", "delete \u00e9-{9}.log"])),
    ("log_appends", sweep(".log 0 delete\n", ["sweep.log", "a-{9}.log"], "delete a-{9}.log\narchived=0 deleted=1 kept=0 ignored=0\n", {}, log=["delete a-{9}.log"])),
    ("stem_with_dashes", sweep(".log 5 delete\n", ["my-app-2020-{6}.log"], "delete my-app-2020-{6}.log\narchived=0 deleted=1 kept=0 ignored=0\n", {},
                               log=["delete my-app-2020-{6}.log"])),
] + [
    (f"bad_rule_{n}", sweep(conf, ["a-{99}.log"], code=2, stderr=b"retention.conf:%d:" % line))
    for n, conf, line in [
        ("action", ".log 1 delete\n.x 1 shred\n", 2), ("fields", "# c\n\n.log 1\n", 3), ("days", ".log -1 delete\n", 1),
        ("days_plus", ".log +1 delete\n", 1), ("days_range", ".log 36501 delete\n", 1), ("days_huge", ".log 99999999999999999999 delete\n", 1),
        ("suffix", ".log 1 delete\nlog 1 delete\n", 2), ("suffix_dot", ". 1 delete\n", 1), ("extra", ".log 1 delete now\n", 1)]
] + [
    ("missing_conf", sweep(None, ["a-{99}.log"], code=3)),
    ("missing_dir", exits(["TMP/none"], 3)),
    ("usage", exits([], 64)),
    ("usage_flag", exits(["--nope", "TMP"], 64)),
]

TASKS = {"sheet": SHEET, "logtop": LOGTOP, "sweep": SWEEP}
