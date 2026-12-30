"""logtop: print the most expensive paths of a request log."""

import heapq
import mmap
import os
import stat
import sys
from collections.abc import Iterator
from contextlib import contextmanager

from app.parser import Buffer, parse_line

EXIT_UNREADABLE = 3
EXIT_USAGE = 64
TOP = 5


@contextmanager
def open_log(name: str) -> Iterator[Buffer]:
    """Map a regular file into memory; read anything that cannot be mapped."""
    with open(name, "rb") as file:
        info = os.fstat(file.fileno())
        # Empty files cannot be mapped, and /proc files claim to be empty.
        if stat.S_ISREG(info.st_mode) and info.st_size > 0:
            with mmap.mmap(file.fileno(), 0, access=mmap.ACCESS_READ) as mapped:
                yield mapped
        else:
            yield file.read()


def summarise(buf: Buffer) -> bytes:
    """Return the whole report for the log held in buf."""
    # path -> [count, errors, total, max]
    paths: dict[bytes, list[int]] = {}
    lines = bad = 0
    size = len(buf)
    start = 0
    with memoryview(buf) as view:
        while start < size:
            end = buf.find(b"\n", start)
            if end < 0:
                end = size
            if end > start:
                lines += 1
                fields = parse_line(buf, start, end)
                if fields is None:
                    bad += 1
                else:
                    path_start, path_end, status, dur = fields
                    # A read-only view hashes and compares like bytes, so
                    # looking up a known path copies nothing.
                    with view[path_start:path_end] as path:
                        entry = paths.get(path)
                        if entry is None:
                            entry = paths[bytes(path)] = [0, 0, 0, 0]
                    entry[0] += 1
                    if status >= 500:
                        entry[1] += 1
                    entry[2] += dur
                    if dur > entry[3]:
                        entry[3] = dur
            start = end + 1

    top = heapq.nsmallest(TOP, paths.items(), key=lambda item: (-item[1][2], item[0]))
    report = [
        b"%s count=%d errors=%d total=%d max=%d\n" % (path, *entry)
        for path, entry in top
    ]
    report.append(b"lines=%d bad=%d\n" % (lines, bad))
    return b"".join(report)


def main(argv: list[str] | None = None) -> int:
    args = sys.argv[1:] if argv is None else argv
    if len(args) != 1:
        print("usage: run.sh FILE", file=sys.stderr)
        return EXIT_USAGE
    try:
        with open_log(args[0]) as buf:
            report = summarise(buf)
    except OSError as error:
        print(f"logtop: cannot read {args[0]}: {error.strerror}", file=sys.stderr)
        return EXIT_UNREADABLE
    sys.stdout.buffer.write(report)
    sys.stdout.buffer.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
