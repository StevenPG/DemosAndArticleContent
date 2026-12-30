"""Parser for one request-log line. It works on index ranges and copies no value."""

import mmap
import re
from typing import NamedTuple

Buffer = bytes | mmap.mmap

_PAIR = re.compile(rb'([a-z0-9_]+)=(?:"([^"]*)"|([^ "=]*))')
_STATUS = re.compile(rb"[1-5][0-9][0-9]")
_DUR = re.compile(rb"[0-9]{1,18}")
_SPACE = ord(" ")
_ZERO = ord("0")


class Fields(NamedTuple):
    path_start: int
    path_end: int
    status: int
    dur: int


def _number(buf: Buffer, start: int, end: int) -> int:
    """Value of the ASCII digits in buf[start:end], without slicing."""
    value = 0
    for i in range(start, end):
        value = value * 10 + buf[i] - _ZERO
    return value


def parse_line(buf: Buffer, start: int, end: int) -> Fields | None:
    """Parse the line buf[start:end] (no newline). Return None if it is bad."""
    keys: set[bytes] = set()
    path = status = dur = None
    pos = start
    while True:
        pair = _PAIR.match(buf, pos, end)
        if pair is None:
            return None
        key = pair[1]
        if key in keys:
            return None
        keys.add(key)
        # Group 2 is a quoted value, group 3 a bare one.
        value = pair.span(pair.lastindex)
        if key == b"path":
            path = value
        elif key == b"status":
            status = value
        elif key == b"dur":
            dur = value
        pos = pair.end()
        if pos == end:
            break
        if buf[pos] != _SPACE:
            return None
        pos += 1

    if path is None or status is None or dur is None:
        return None
    if path[0] == path[1]:
        return None
    if not _STATUS.fullmatch(buf, *status) or not _DUR.fullmatch(buf, *dur):
        return None
    return Fields(*path, _number(buf, *status), _number(buf, *dur))
