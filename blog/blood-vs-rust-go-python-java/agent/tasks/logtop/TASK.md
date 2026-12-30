# logtop: summarise a large request log without copying it

`./run.sh FILE` reads a request log and prints the most expensive paths.

## Input

Lines end with `\n`; the last line may lack it. An empty line is skipped and not counted at all.
Treat the file as bytes: values may contain bytes that are not valid UTF-8, and they must be printed
unchanged.

A valid line is one or more `key=value` pairs separated by exactly one space, with no leading or trailing
space.

- A key is one or more of `a`-`z`, `0`-`9` and `_`.
- A bare value is zero or more bytes other than space, `"` and `=`.
- A quoted value is `"`, then any bytes other than `"`, then `"`. The quotes are not part of the value.
  There are no escapes. A quoted value may contain spaces and `=`.
- After a value comes either one space and another pair, or the end of the line.
- A key may appear only once per line.

These keys are required, in any order. Other keys are allowed and ignored.

- `path`: at least one byte.
- `status`: exactly three digits, 100 to 599.
- `dur`: 1 to 18 decimal digits, microseconds.

A line that breaks any of these rules is a bad line. It adds to `bad` and to nothing else.

## Output

For the 5 paths with the largest total `dur` (fewer if there are fewer paths), one line each:

    PATH count=N errors=N total=N max=N

`errors` counts requests with status 500 or higher, `total` is the sum of `dur` and `max` is the largest.
All totals fit in a signed 64-bit integer. Sort by `total` descending, then by path in ascending byte
order. Then print a last line, where `lines` counts every non-empty line, bad ones included:

    lines=N bad=N

Exit with status 0. If the file cannot be read, print a message to standard error and exit with status 3.
Wrong command-line usage exits with status 64.

## Design requirement

Split parsing into a function that takes one line and gives back its fields as borrowed slices, views or
index ranges into the input buffer, using whatever this language offers for that. Do not copy a value for
every line: copy a path only when it is seen for the first time. Write at least 6 unit tests for the
line parser.

A 60 MB file with 500,000 lines must finish within 20 seconds.
