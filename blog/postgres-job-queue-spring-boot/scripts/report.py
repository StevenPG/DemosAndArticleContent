#!/usr/bin/env python3
"""Turns the raw CSV files into Markdown tables: median (lowest-highest) over the repeats."""
import collections
import csv
import pathlib
import statistics
import sys

OUT = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "results")


def rows(name):
    with open(OUT / f"raw-{name}.csv") as f:
        for row in csv.reader(f):
            if row[0].startswith("#"):
                sys.exit(f"raw-{name}.csv reports a problem: {row}")
            yield row


def cell(values, digits=0):
    f = f"{{:,.{digits}f}}"
    return f"{f.format(statistics.median(values))} ({f.format(min(values))}-{f.format(max(values))})"


def table(title, first, columns, data):
    print(f"\n## {title}\n")
    print(f"| {first} | " + " | ".join(columns) + " |")
    print("| --- |" + " ---: |" * len(columns))
    for name, cells in data.items():
        print(f"| {name} | " + " | ".join(cells) + " |")


def rates(name, key):
    data = collections.defaultdict(lambda: collections.defaultdict(list))
    for row in rows(name):
        data[row[0]][key(row)].append(float(row[-1]))
    columns = list(dict.fromkeys(k for v in data.values() for k in v))
    return columns, {n: [cell(v[c]) for c in columns] for n, v in data.items()}


print("# Results\n\nMedian (lowest-highest) over the repeats.")
print("\n```\n" + (OUT / "environment.txt").read_text().strip() + "\n```")

columns, data = rates("enqueue", lambda r: f"{r[1]} thread{'s' * (r[1] != '1')}, {r[2]} per call")
table("Enqueue, jobs/s", "Queue", columns, data)
columns, data = rates("drain", lambda r: f"{r[1]} worker{'s' * (r[1] != '1')}")
table("Drain, no-op jobs, jobs/s", "Queue", columns, data)
columns, data = rates("slow-jobs", lambda r: f"{r[1]} worker{'s' * (r[1] != '1')}")
table("Drain, 10 ms jobs, jobs/s", "Queue", columns, data)

latency = collections.defaultdict(lambda: collections.defaultdict(list))
for name, rate, _, _, _, p50, _, p99 in rows("latency"):
    latency[name][f"{int(rate):,}/s p50"].append(float(p50))
    latency[name][f"{int(rate):,}/s p99"].append(float(p99))
columns = list(next(iter(latency.values())))
table("Latency from enqueue to handler, 8 workers, ms", "Queue", columns,
      {n: [cell(v[c], 1) for c in columns] for n, v in latency.items()})

# label, rep, rate, second, handled, p50, p99, backlog, dead, table bytes, index bytes, autovacuums
runs = collections.defaultdict(lambda: collections.defaultdict(dict))
for r in rows("sustained"):
    runs[r[0]][r[1]][int(r[3])] = r
summary = {}
for name, reps in runs.items():
    last = max(next(iter(reps.values())))
    summary[name] = [
        cell([max(int(x[7]) for t, x in r.items() if t >= 15) for r in reps.values()]),
        cell([float(r[105][5] or "nan") for r in reps.values()]),
        cell([max(int(x[9]) for x in r.values()) / 1e6 for r in reps.values()]),
        cell([max(int(x[10]) for x in r.values()) / 1e6 for r in reps.values()]),
    ]
table(f"Sustained 1,000 jobs/s for {last} s", "Queue",
      ["worst backlog after 15 s, jobs", "p50 latency at 105 s, ms", "largest table (or log), MB", "largest indexes, MB"], summary)

for name in runs:
    if name.endswith("-held"):
        first = runs[name][min(runs[name])]
        print(f"\n### {name}, run 1 over time (snapshot held from 30 s to 105 s)\n")
        print("| second | jobs handled/s | p50 ms | backlog | table MB | indexes MB |")
        print("| ---: | ---: | ---: | ---: | ---: | ---: |")
        for t in range(15, max(first) + 1, 15):
            r = first[t]
            print(f"| {t} | {int(r[4]) / 5:,.0f} | {float(r[5] or 'nan'):,.0f} | {int(r[7]):,} | "
                  f"{int(r[9]) / 1e6:,.1f} | {int(r[10]) / 1e6:,.1f} |")

print("\n## kill -9 in the middle of a job\n")
print((OUT / "crash.md").read_text())
