import os
import sys
import time

from app.core import ConfigError, NotFoundError, sweep
from app.fs import RealFileSystem

USAGE = "usage: run.sh [--dry-run] DIR"


def parse_args(args: list[str]) -> tuple[str, bool] | None:
    """Return (DIR, dry_run), or None if the command line is wrong."""
    dry_run = args[:1] == ["--dry-run"]
    rest = args[1:] if dry_run else args
    if len(rest) != 1 or rest[0].startswith("-"):
        return None
    return rest[0], dry_run


def _emit(line: str) -> None:
    # Unbuffered bytes: file names need not be valid text, and write errors
    # surface here rather than at interpreter exit.
    data = os.fsencode(line + "\n")
    while data:
        data = data[os.write(1, data):]


def _complain(message: str) -> None:
    print(message, file=sys.stderr)


def main() -> int:
    parsed = parse_args(sys.argv[1:])
    if parsed is None:
        _complain(USAGE)
        return 64
    directory, dry_run = parsed
    try:
        sweep(directory, RealFileSystem(), time.time, _emit, dry_run)
    except ConfigError as error:
        _complain(str(error))
        return 2
    except NotFoundError as error:
        _complain(f"sweep: {error}")
        return 3
    except OSError as error:
        _complain(f"sweep: {error}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
