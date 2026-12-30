"""Reference for the logtop task: only used to compute expected output for generated inputs."""
import re, sys

VAL = rb'(?:"[^"\n]*"|[^ "=\n]*)'
LINE = re.compile(rb"[a-z0-9_]+=" + VAL + rb"(?: [a-z0-9_]+=" + VAL + rb")*")
PAIR = re.compile(rb"([a-z0-9_]+)=(" + VAL + rb")(?: |$)")


def fields(line):
    if not LINE.fullmatch(line):
        return None
    d = {}
    for k, v in PAIR.findall(line):
        if k in d:
            return None
        d[k] = v[1:-1] if v[:1] == b'"' else v
    if not d.get(b"path") or not re.fullmatch(rb"[1-5]\d\d", d.get(b"status", b"")) \
            or not re.fullmatch(rb"\d{1,18}", d.get(b"dur", b"")):
        return None
    return d


def run(data):
    lines = bad = 0
    agg = {}
    for line in data.split(b"\n"):
        if not line:
            continue
        lines += 1
        d = fields(line)
        if d is None:
            bad += 1
            continue
        a = agg.setdefault(d[b"path"], [0, 0, 0, 0])
        dur = int(d[b"dur"])
        a[0] += 1
        a[1] += d[b"status"] >= b"500"
        a[2] += dur
        a[3] = max(a[3], dur)
    top = sorted(agg.items(), key=lambda kv: (-kv[1][2], kv[0]))[:5]
    out = b"".join(p + b" count=%d errors=%d total=%d max=%d\n" % tuple(a) for p, a in top)
    return out + b"lines=%d bad=%d\n" % (lines, bad)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(64)
    try:
        data = open(sys.argv[1], "rb").read()
    except OSError as e:
        print(e, file=sys.stderr)
        sys.exit(3)
    sys.stdout.buffer.write(run(data))
