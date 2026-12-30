"""Aggregate a whole log buffer and format the report."""

import heapq
import mmap
from dataclasses import dataclass

from app.parser import parse_line

TOP = 5


@dataclass(slots=True)
class Stats:
    count: int = 0
    errors: int = 0
    total: int = 0
    max: int = 0


def summarise(data: bytes | mmap.mmap) -> tuple[dict[bytes, Stats], int, int]:
    """Return per-path statistics, the non-empty line count and the bad count."""
    paths: dict[bytes, Stats] = {}
    lines = bad = 0
    view = memoryview(data)
    size = len(view)
    start = 0
    while start < size:
        end = data.find(b"\n", start)
        if end < 0:
            end = size
        if end > start:
            lines += 1
            fields = parse_line(view, start, end)
            if fields is None:
                bad += 1
            else:
                # A view hashes and compares like bytes, so no copy is needed
                # unless this is the first time the path is seen.
                stats = paths.get(fields.path)
                if stats is None:
                    stats = paths[bytes(fields.path)] = Stats()
                dur = int(fields.dur)
                stats.count += 1
                # Three digits, so comparing the first one is enough for >= 500.
                stats.errors += fields.status[0] >= ord("5")
                stats.total += dur
                if dur > stats.max:
                    stats.max = dur
        start = end + 1
    return paths, lines, bad


def report(data: bytes | mmap.mmap) -> bytes:
    paths, lines, bad = summarise(data)
    top = heapq.nsmallest(TOP, paths.items(), key=lambda item: (-item[1].total, item[0]))
    out = [
        b"%s count=%d errors=%d total=%d max=%d\n" % (path, s.count, s.errors, s.total, s.max)
        for path, s in top
    ]
    out.append(b"lines=%d bad=%d\n" % (lines, bad))
    return b"".join(out)
