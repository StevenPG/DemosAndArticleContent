"""Reference for the sweep task: only used to check the hidden tests themselves."""
import datetime as dt, os, re, sys, time


def main(argv):
    dry = argv[:1] == ["--dry-run"]
    argv = argv[dry:]
    if len(argv) != 1 or argv[0].startswith("--"):
        print("usage: sweep [--dry-run] DIR", file=sys.stderr)
        return 64
    d = argv[0]
    conf = os.path.join(d, "retention.conf")
    if not os.path.isfile(conf):
        print(f"{conf}: not found", file=sys.stderr)
        return 3
    rules = []
    for n, line in enumerate(open(conf).read().split("\n"), 1):
        if not line.strip(" ") or line.startswith("#"):
            continue
        m = re.fullmatch(r" *(\.[^ ]+) +([0-9]+) +(archive|delete) *", line)
        if not m or int(m[2]) > 36500:
            print(f"retention.conf:{n}: invalid rule", file=sys.stderr)
            return 2
        rules.append((m[1], int(m[2]), m[3]))
    today = dt.datetime.now(dt.timezone.utc).date()
    n = dict(archived=0, deleted=0, kept=0, ignored=0)
    taken = set()
    for name in sorted((e.name for e in os.scandir(d) if e.is_file(follow_symlinks=False)), key=os.fsencode):
        if name in ("retention.conf", "sweep.log"):
            continue
        hit = None
        # A name may contain several dates; the suffix decides which one counts.
        for m in re.finditer(r"(?=-(\d{4})-(\d\d)-(\d\d)(.*))", name):
            if m.start() == 0:
                continue
            try:
                day = dt.date(int(m[1]), int(m[2]), int(m[3]))
            except ValueError:
                continue
            hit = next(((r, day) for r in rules if r[0] == m[4]), None)
            if hit:
                break
        if not hit:
            n["ignored"] += 1
            continue
        (_, days, action), day = hit
        if (today - day).days <= days:
            n["kept"] += 1
            continue
        if not dry:
            src = os.path.join(d, name)
            if action == "delete":
                os.remove(src)
            else:
                os.makedirs(os.path.join(d, "archive"), exist_ok=True)
                dst, i = os.path.join(d, "archive", name), 0
                while os.path.lexists(dst):
                    i += 1
                    dst = os.path.join(d, "archive", f"{name}.{i}")
                os.rename(src, dst)
            with open(os.path.join(d, "sweep.log"), "a") as f:
                f.write(f"{int(time.time())} {action} {name}\n")
        n["archived" if action == "archive" else "deleted"] += 1
        print(action, name)
    print(" ".join(f"{k}={v}" for k, v in n.items()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
