# sheet: a tiny spreadsheet evaluator

Read a sheet from standard input, evaluate every cell, and print the results to standard output.

## Input

Each line is one of:

- blank (only spaces or tabs), or a comment whose first non-blank character is `#`: ignored.
- `NAME = EXPR`. `NAME` is 1 to 3 letters `A`-`Z` followed by a row number: 1 to 6 digits with no
  leading zero (`A1`, `BC20`, `ZZZ999999`). Spaces and tabs around `NAME` and around `EXPR` are optional.

Any other line (no `=`, or a bad `NAME`) is a fatal error: print a message containing the 1-based line
number to standard error, print nothing to standard output, and exit with status 2.

If a cell is defined more than once, the last definition wins.

## Expressions

- Integer literals (decimal digits), cell references, parentheses.
- Binary `+ - * /` with the usual precedence, left-associative. Unary minus (`-A1`, `--3`, `2 * -3`)
  binds tighter than the binary operators. There is no unary plus.
- `SUM(a, b, ...)`, `MIN(a, b, ...)`, `MAX(a, b, ...)`, each with one or more expression arguments.
  Names are upper case only.
- Spaces and tabs may appear between tokens.

Values are signed 64-bit integers. Division truncates toward zero.

## Errors

A cell's result is either an integer or one of these errors:

- `#PARSE`: its expression is not valid. An integer literal greater than 9223372036854775807 is not
  valid. A `#PARSE` cell counts as having no references.
- `#CYCLE`: following references from this cell, directly or through other cells, can reach a cycle
  (including a cell that refers to itself). This is decided from the references alone, and it takes
  priority over every error below.
- `#REF`: a reference to a cell that is not defined.
- `#DIV0`: division by zero.
- `#OVERFLOW`: any intermediate or final result outside the signed 64-bit range. `SUM` adds its
  arguments left to right and overflows if any partial sum does.

Operands and arguments are evaluated left to right, and the first error met is the result of the whole
expression. A reference to a cell whose result is an error gives that same error.

## Output

One line per cell, `NAME = RESULT`, sorted by column (shorter column names first, then alphabetically:
`A`, `B`, `Z`, `AA`, `AB`) and then by row number. Exit with status 0, even if some cells are errors.

## Limits

Reference chains of 50,000 cells and parentheses nested 100 deep must work.
Input of 100,000 cells must finish within 10 seconds.
