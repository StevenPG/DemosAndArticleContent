"""Retention logic. All file system and clock access goes through arguments."""

import os
import re
from dataclasses import dataclass
from datetime import date, datetime, timezone
from typing import Callable, Protocol

CONFIG_NAME = "retention.conf"
LOG_NAME = "sweep.log"
ARCHIVE_NAME = "archive"
MAX_DAYS = 36500

_DATED_STEM = re.compile(r".+-([0-9]{4})-([0-9]{2})-([0-9]{2})", re.DOTALL)


class FileSystem(Protocol):
    def is_dir(self, path: str) -> bool: ...

    def read_bytes(self, path: str) -> bytes:
        """Raise FileNotFoundError if there is no such file."""

    def list_files(self, path: str) -> list[str]:
        """Names of the regular files (not symlinks) directly inside path."""

    def exists(self, path: str) -> bool:
        """True if anything, even a dangling symlink, has this name."""

    def make_dir(self, path: str) -> None:
        """Create a directory; succeed if it is already there."""

    def move(self, source: str, target: str) -> None:
        """Move a file. Raise FileExistsError rather than overwrite."""

    def remove(self, path: str) -> None: ...

    def append(self, path: str, data: bytes) -> None: ...


class MissingInput(Exception):
    """DIR or its retention.conf does not exist."""


class ConfigError(Exception):
    def __init__(self, line: int, reason: str) -> None:
        super().__init__(f"{CONFIG_NAME}:{line}: {reason}")


@dataclass(frozen=True)
class Rule:
    suffix: str
    days: int
    action: str


def parse_rules(data: bytes) -> list[Rule]:
    rules = []
    for number, raw in enumerate(data.split(b"\n"), start=1):
        if not raw.strip() or raw.startswith(b"#"):
            continue
        fields = re.split(" +", os.fsdecode(raw).strip(" "))
        if len(fields) != 3:
            raise ConfigError(number, "expected SUFFIX DAYS ACTION")
        suffix, days, action = fields
        if len(suffix) < 2 or not suffix.startswith("."):
            raise ConfigError(number, "SUFFIX must be '.' followed by at least one character")
        if not re.fullmatch("[0-9]+", days):
            raise ConfigError(number, "DAYS must be a whole number")
        # Bound the length first: int() rejects extremely long digit strings.
        digits = days.lstrip("0") or "0"
        if len(digits) > len(str(MAX_DAYS)) or int(digits) > MAX_DAYS:
            raise ConfigError(number, f"DAYS must be at most {MAX_DAYS}")
        if action not in ("archive", "delete"):
            raise ConfigError(number, "ACTION must be 'archive' or 'delete'")
        rules.append(Rule(suffix, int(digits), action))
    return rules


def match(name: str, rules: list[Rule]) -> tuple[date, Rule] | None:
    """Return the file's date and the first rule for it, or None if it is ignored."""
    for rule in rules:
        if not name.endswith(rule.suffix):
            continue
        found = _DATED_STEM.fullmatch(name[: -len(rule.suffix)])
        if found is None:
            continue
        try:
            return date(*map(int, found.groups())), rule
        except ValueError:
            continue
    return None


def _archive(fs: FileSystem, directory: str, name: str) -> None:
    archive_dir = os.path.join(directory, ARCHIVE_NAME)
    fs.make_dir(archive_dir)
    source = os.path.join(directory, name)
    number = 0
    while True:
        target = os.path.join(archive_dir, f"{name}.{number}" if number else name)
        if not fs.exists(target):
            try:
                fs.move(source, target)
                return
            except FileExistsError:
                pass  # Taken since the check; try the next name.
        number += 1


def sweep(
    directory: str,
    fs: FileSystem,
    clock: Callable[[], float],
    emit: Callable[[str], None],
    dry_run: bool = False,
) -> None:
    """Apply DIR/retention.conf. clock returns Unix seconds; emit prints a line."""
    if not fs.is_dir(directory):
        raise MissingInput(f"no such directory: {directory}")
    try:
        config = fs.read_bytes(os.path.join(directory, CONFIG_NAME))
    except FileNotFoundError:
        raise MissingInput(f"no {CONFIG_NAME} in {directory}") from None
    rules = parse_rules(config)

    today = datetime.fromtimestamp(clock(), timezone.utc).date()
    counts = {"archive": 0, "delete": 0, "kept": 0, "ignored": 0}

    for name in sorted(fs.list_files(directory), key=os.fsencode):
        if name in (CONFIG_NAME, LOG_NAME):
            continue
        matched = match(name, rules)
        if matched is None:
            counts["ignored"] += 1
            continue
        file_date, rule = matched
        if (today - file_date).days <= rule.days:
            counts["kept"] += 1
            continue

        if not dry_run:
            if rule.action == "delete":
                fs.remove(os.path.join(directory, name))
            else:
                _archive(fs, directory, name)
        emit(f"{rule.action} {name}")
        counts[rule.action] += 1
        if not dry_run:
            entry = f"{int(clock())} {rule.action} {name}\n"
            fs.append(os.path.join(directory, LOG_NAME), os.fsencode(entry))

    emit(
        f"archived={counts['archive']} deleted={counts['delete']} "
        f"kept={counts['kept']} ignored={counts['ignored']}"
    )
