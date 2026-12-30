# sweep: apply a retention policy to dated files

`./run.sh [--dry-run] DIR` archives or deletes old files in `DIR`.

## Policy

`DIR/retention.conf` holds one rule per line. Blank lines and lines starting with `#` are ignored.
A rule is three fields separated by one or more spaces: `SUFFIX DAYS ACTION`.

- `SUFFIX` starts with `.` and has at least one more character, e.g. `.log` or `.tar.gz`.
- `DAYS` is a whole number from 0 to 36500, decimal digits only.
- `ACTION` is `archive` or `delete`.

If any rule is invalid, print `retention.conf:LINE: ` and a reason to standard error (`LINE` is the
1-based line of the first invalid rule), change nothing, print nothing to standard output, and exit with
status 2. If `DIR` or `DIR/retention.conf` does not exist, print a message to standard error and exit
with status 3.

## Files

Look only at regular files directly inside `DIR`, not in subdirectories. Skip `retention.conf` and
`sweep.log` entirely: they are never counted.

A dated file is named `STEM-YYYY-MM-DD` followed by a suffix, e.g. `app-2026-12-01.log`. `STEM` has at
least one character. The date must be a real calendar date (`2026-02-30` is not). Everything after the
date is the suffix, and it must equal a rule's `SUFFIX` exactly. The first matching rule applies.
All other files, including dated files that match no rule, are ignored.

A dated file's age is the number of whole days from its date to today's date in UTC. If the age is
greater than `DAYS`, apply the action, otherwise keep the file. Files dated in the future are kept.

- `delete` removes the file.
- `archive` moves it to `DIR/archive/`, creating that directory if needed. If the name is already taken
  there, append `.1`, or `.2`, and so on: the first name that is free. Never overwrite a file.

Process files in ascending byte order of their names.

## Output

Print one line per action, `archive NAME` or `delete NAME` (`NAME` is the original name), in processing
order, then a summary line:

    archived=1 deleted=2 kept=3 ignored=4

After each action, also append `UNIX_SECONDS ACTION NAME` to `DIR/sweep.log`, creating it if needed.

With `--dry-run`, print exactly the same standard output but change nothing on disk: no moves, no
deletes, no `archive` directory and no `sweep.log`.

Exit with status 0 on success and 1 on any other I/O error. Wrong command-line usage exits with status 64.

## Design requirement

The retention logic must not reach for the real clock or file system directly, so that it can be tested.
Write at least 6 unit tests for it that use an in-memory file system and a fixed clock. They must cover
the exact age boundary, an archive name collision and `--dry-run`, and they must not touch the real disk
or the real time.
