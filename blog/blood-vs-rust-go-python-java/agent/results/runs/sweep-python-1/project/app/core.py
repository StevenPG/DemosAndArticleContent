"""Retention logic.

Everything that touches the outside world is passed in: a file system object
(see ``app.fs.RealFileSystem``), a clock returning Unix seconds, and a function
that writes one line of output.
"""

import os
import re
from dataclasses import dataclass
from datetime import date, datetime, timezone
from typing import Callable, Protocol

CONF_NAME = "retention.conf"
LOG_NAME = "sweep.log"
ARCHIVE_NAME = "archive"
MAX_DAYS = 36500

_DATE_TAIL = re.compile(r"-([0-9]{4})-([0-9]{2})-([0-9]{2})")
_DATE_TAIL_LENGTH = len("-YYYY-MM-DD")


class FileSystem(Protocol):
    def read_bytes(self, path: str) -> bytes: ...
    def list_files(self, path: str) -> list[str]:
        """Names of the regular files directly inside ``path``."""
    def exists(self, path: str) -> bool:
        """Whether anything, including a broken link, has this name."""
    def is_dir(self, path: str) -> bool: ...
    def make_dir(self, path: str) -> None:
        """Create a directory; succeed if it is already there."""
    def move(self, source: str, target: str) -> None: ...
    def remove(self, path: str) -> None: ...
    def append(self, path: str, data: bytes) -> None: ...


class ConfigError(Exception):
    def __init__(self, line: int, reason: str) -> None:
        super().__init__(f"{CONF_NAME}:{line}: {reason}")


class NotFoundError(Exception):
    pass


@dataclass(frozen=True)
class Rule:
    suffix: str
    days: int
    action: str


def parse_rules(text: str) -> list[Rule]:
    rules = []
    for number, line in enumerate(text.split("\n"), start=1):
        if line.startswith("#") or not line.strip():
            continue
        fields = [field for field in line.split(" ") if field]
        if len(fields) != 3:
            raise ConfigError(number, "expected SUFFIX DAYS ACTION")
        suffix, days, action = fields
        if len(suffix) < 2 or not suffix.startswith("."):
            raise ConfigError(number, "SUFFIX must be '.' followed by at least one character")
        if not re.fullmatch(r"[0-9]+", days):
            raise ConfigError(number, "DAYS must be a whole number")
        # Check the length first: int() refuses extremely long strings.
        significant = days.lstrip("0") or "0"
        if len(significant) > len(str(MAX_DAYS)) or int(significant) > MAX_DAYS:
            raise ConfigError(number, f"DAYS must be at most {MAX_DAYS}")
        if action not in ("archive", "delete"):
            raise ConfigError(number, "ACTION must be 'archive' or 'delete'")
        rules.append(Rule(suffix, int(significant), action))
    return rules


def match(name: str, rules: list[Rule]) -> tuple[Rule, date] | None:
    """The first rule that applies to ``name``, with the date in the name."""
    for rule in rules:
        if not name.endswith(rule.suffix):
            continue
        head = name[: -len(rule.suffix)]
        if len(head) <= _DATE_TAIL_LENGTH:  # STEM must not be empty
            continue
        found = _DATE_TAIL.fullmatch(head[-_DATE_TAIL_LENGTH:])
        if not found:
            continue
        try:
            return rule, date(*map(int, found.groups()))
        except ValueError:
            continue
    return None


def _load_rules(fs: FileSystem, directory: str) -> list[Rule]:
    # An empty DIR would otherwise make the joined paths relative to the cwd.
    if not directory:
        raise NotFoundError("directory does not exist: ''")
    path = os.path.join(directory, CONF_NAME)
    try:
        data = fs.read_bytes(path)
    except (FileNotFoundError, NotADirectoryError):
        raise NotFoundError(f"does not exist: {path}") from None
    # fsdecode matches how file names are decoded, so suffixes compare equal.
    return parse_rules(os.fsdecode(data))


def _free_target(fs: FileSystem, archive: str, name: str) -> str:
    target = os.path.join(archive, name)
    number = 0
    while fs.exists(target):
        number += 1
        target = os.path.join(archive, f"{name}.{number}")
    return target


def sweep(
    directory: str,
    fs: FileSystem,
    clock: Callable[[], float],
    emit: Callable[[str], None],
    dry_run: bool = False,
) -> None:
    rules = _load_rules(fs, directory)
    today = datetime.fromtimestamp(clock(), timezone.utc).date()
    archive = os.path.join(directory, ARCHIVE_NAME)
    counts = {"archive": 0, "delete": 0, "kept": 0, "ignored": 0}

    for name in sorted(fs.list_files(directory), key=os.fsencode):
        if name in (CONF_NAME, LOG_NAME):
            continue
        matched = match(name, rules)
        if matched is None:
            counts["ignored"] += 1
            continue
        rule, dated = matched
        if (today - dated).days <= rule.days:
            counts["kept"] += 1
            continue

        source = os.path.join(directory, name)
        if dry_run:
            # Fail where a real run would: "archive" exists but is unusable.
            if rule.action == "archive" and fs.exists(archive) and not fs.is_dir(archive):
                raise NotADirectoryError(f"not a directory: {archive}")
        else:
            if rule.action == "archive":
                fs.make_dir(archive)
                fs.move(source, _free_target(fs, archive, name))
            else:
                fs.remove(source)
            entry = f"{int(clock())} {rule.action} {name}\n"
            fs.append(os.path.join(directory, LOG_NAME), os.fsencode(entry))
        emit(f"{rule.action} {name}")
        counts[rule.action] += 1

    emit(
        f"archived={counts['archive']} deleted={counts['delete']} "
        f"kept={counts['kept']} ignored={counts['ignored']}"
    )
