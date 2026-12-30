"""Reference for the sheet task: only used to compute expected output for generated inputs."""
import re, sys

LO, HI = -2**63, 2**63 - 1
TOK = re.compile(r"[ \t]*(?:(\d+)|(SUM|MIN|MAX)(?![A-Z0-9])|([A-Z]{1,3}[1-9]\d{0,5})(?![A-Z0-9])|([-+*/(),]))")


class Bad(Exception):
    pass


def parse(src):
    toks, i = [], 0
    src = src.rstrip(" \t")
    while i < len(src):
        m = TOK.match(src, i)
        if not m:
            raise Bad
        if m[1]:
            if int(m[1]) > HI:
                raise Bad
            toks.append(("n", int(m[1])))
        elif m[2]:
            toks.append(("f", m[2]))
        elif m[3]:
            toks.append(("r", m[3]))
        else:
            toks.append((m[4], None))
        i = m.end()
    toks.append(("end", None))
    pos, refs = 0, []

    def peek():
        return toks[pos][0]

    def take(kind=None):
        nonlocal pos
        t = toks[pos]
        if kind and t[0] != kind:
            raise Bad
        pos += 1
        return t

    def binary(sub, ops):
        left = sub()
        while peek() in ops:
            op = take()[0]
            left = (op, left, sub())
        return left

    def add():
        return binary(mul, "+-")

    def mul():
        return binary(unary, "*/")

    def unary():
        if peek() == "-":
            take()
            return ("neg", unary())
        kind, val = take()
        if kind == "n":
            return ("n", val)
        if kind == "r":
            refs.append(val)
            return ("r", val)
        if kind == "(":
            e = add()
            take(")")
            return e
        if kind == "f":
            take("(")
            args = [add()]
            while peek() == ",":
                take()
                args.append(add())
            take(")")
            return (val, args)
        raise Bad

    tree = add()
    take("end")
    return tree, refs


def rng(v):
    return v if LO <= v <= HI else "#OVERFLOW"


def ev(t, vals):
    k = t[0]
    if k == "n":
        return t[1]
    if k == "r":
        return vals.get(t[1], "#REF")
    if k == "neg":
        v = ev(t[1], vals)
        return v if isinstance(v, str) else rng(-v)
    if k in ("SUM", "MIN", "MAX"):
        acc = None
        for a in t[1]:
            v = ev(a, vals)
            if isinstance(v, str):
                return v
            acc = v if acc is None else rng(acc + v) if k == "SUM" else min(acc, v) if k == "MIN" else max(acc, v)
            if isinstance(acc, str):
                return acc
        return acc
    a = ev(t[1], vals)
    if isinstance(a, str):
        return a
    b = ev(t[2], vals)
    if isinstance(b, str):
        return b
    if k == "+":
        return rng(a + b)
    if k == "-":
        return rng(a - b)
    if k == "*":
        return rng(a * b)
    if b == 0:
        return "#DIV0"
    q = abs(a) // abs(b)
    return rng(-q if (a < 0) != (b < 0) else q)


def run(text):
    cells = {}
    for n, line in enumerate(text.split("\n"), 1):
        s = line.strip(" \t")
        if not s or s[0] == "#":
            continue
        name, eq, expr = s.partition("=")
        name = name.strip(" \t")
        if not eq or not re.fullmatch(r"[A-Z]{1,3}[1-9]\d{0,5}", name):
            return 2, n
        cells[name] = expr
    trees, refs, vals = {}, {}, {}
    for c, e in cells.items():
        try:
            trees[c], refs[c] = parse(e)
        except Bad:
            vals[c] = "#PARSE"
            refs[c] = []
    # Kahn's algorithm: whatever cannot be ordered reaches a cycle.
    users, need = {}, {}
    for c, rs in refs.items():
        rs = {r for r in rs if r in cells}
        need[c] = len(rs)
        for r in rs:
            users.setdefault(r, []).append(c)
    ready = [c for c, n in need.items() if n == 0]
    while ready:
        c = ready.pop()
        if c not in vals:
            vals[c] = ev(trees[c], vals)
        for u in users.get(c, ()):
            need[u] -= 1
            if need[u] == 0:
                ready.append(u)
    for c in cells:
        vals.setdefault(c, "#CYCLE")

    def key(c):
        col = c.rstrip("0123456789")
        return len(col), col, int(c[len(col):])

    return 0, "".join(f"{c} = {vals[c]}\n" for c in sorted(cells, key=key))


if __name__ == "__main__":
    code, out = run(sys.stdin.read())
    if code:
        print(f"line {out}: bad line", file=sys.stderr)
        sys.exit(2)
    sys.stdout.write(out)
