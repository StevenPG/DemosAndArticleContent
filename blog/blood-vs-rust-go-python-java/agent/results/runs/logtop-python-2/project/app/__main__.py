import mmap
import os
import stat
import sys

from app.summary import report

EXIT_UNREADABLE = 3
EXIT_USAGE = 64


def load(filename: str) -> bytes | mmap.mmap:
    """Map a regular file into memory; read anything else (pipes, /proc)."""
    with open(filename, "rb") as file:
        info = os.fstat(file.fileno())
        if stat.S_ISREG(info.st_mode) and info.st_size > 0:
            try:
                return mmap.mmap(file.fileno(), 0, access=mmap.ACCESS_READ)
            except OSError:
                pass  # some file systems cannot map; fall back to reading
        return file.read()


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        print("usage: run.sh FILE", file=sys.stderr)
        return EXIT_USAGE
    try:
        data = load(argv[0])
    except OSError as error:
        print(f"logtop: cannot read {argv[0]!r}: {error.strerror}", file=sys.stderr)
        return EXIT_UNREADABLE
    sys.stdout.buffer.write(report(data))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
