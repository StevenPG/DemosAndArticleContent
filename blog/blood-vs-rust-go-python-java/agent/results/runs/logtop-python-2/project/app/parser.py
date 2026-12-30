"""Parse one log line without copying any of its bytes."""

import re
from typing import NamedTuple

# One key=value pair and what follows it: a single space or the end of the line.
# Group 2 is a quoted value without its quotes, group 3 is a bare value.
_PAIR = re.compile(rb'([a-z0-9_]++)=(?:"([^"]*+)"|([^ "=]*+))( |\Z)')
_STATUS = re.compile(rb"[1-5][0-9]{2}")
_DUR = re.compile(rb"[0-9]{1,18}")


class Fields(NamedTuple):
    """The required values, each a view into the input buffer."""

    path: memoryview
    status: memoryview
    dur: memoryview


def parse_line(buf: memoryview, start: int, end: int) -> Fields | None:
    """Parse the line buf[start:end] (no newline); return None if it is bad.

    buf must be a read-only view of bytes, so that its slices are hashable.
    """
    seen: set[memoryview] = set()
    path = status = dur = None
    pos = start
    while True:
        pair = _PAIR.match(buf, pos, end)
        if pair is None:
            return None
        key_start, key_end = pair.span(1)
        key = buf[key_start:key_end]
        if key in seen:
            return None
        seen.add(key)

        if key == b"path" or key == b"status" or key == b"dur":
            value_start, value_end = pair.span(2)
            if value_start < 0:
                value_start, value_end = pair.span(3)
            if key == b"path":
                if value_start == value_end:
                    return None
                path = buf[value_start:value_end]
            elif key == b"status":
                if not _STATUS.fullmatch(buf, value_start, value_end):
                    return None
                status = buf[value_start:value_end]
            else:
                if not _DUR.fullmatch(buf, value_start, value_end):
                    return None
                dur = buf[value_start:value_end]

        pos = pair.end()
        # An empty group 4 means the pair ran to the end of the line. A space
        # there instead promises another pair, checked by the next match.
        if pair.start(4) == pair.end(4):
            break

    if path is None or status is None or dur is None:
        return None
    return Fields(path, status, dur)
