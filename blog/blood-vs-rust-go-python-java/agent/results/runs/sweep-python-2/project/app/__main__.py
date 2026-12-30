import os
import sys
import time

from app.realfs import RealFileSystem
from app.sweep import ConfigError, MissingInput, sweep

USAGE = "usage: run.sh [--dry-run] DIR"


def _emit(line: str) -> None:
    # Bytes, so that names which are not valid text come out unchanged.
    sys.stdout.buffer.write(os.fsencode(line) + b"\n")
    sys.stdout.buffer.flush()


def main(argv: list[str]) -> int:
    dry_run = argv[:1] == ["--dry-run"]
    rest = argv[1:] if dry_run else argv
    if len(rest) != 1 or rest[0].startswith("-"):
        print(USAGE, file=sys.stderr)
        return 64
    try:
        sweep(rest[0], RealFileSystem(), time.time, _emit, dry_run)
    except MissingInput as error:
        print(f"sweep: {error}", file=sys.stderr)
        return 3
    except ConfigError as error:
        print(error, file=sys.stderr)
        return 2
    except OSError as error:
        print(f"sweep: {error}", file=sys.stderr)
        # If stdout is what broke, stop the exit-time flush from failing again.
        try:
            sys.stdout.flush()
        except OSError:
            os.dup2(os.open(os.devnull, os.O_WRONLY), sys.stdout.fileno())
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
