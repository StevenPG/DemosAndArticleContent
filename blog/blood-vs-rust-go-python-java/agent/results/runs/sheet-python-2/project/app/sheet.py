"""Parse and evaluate a sheet (see TASK.md).

Nothing here recurses, so long reference chains and deep nesting are safe.
"""

import re

INT_MIN = -(2**63)
INT_MAX = 2**63 - 1

_CELL = r"[A-Z]{1,3}[1-9][0-9]{0,5}"
_NAME = re.compile(_CELL)
_TOKEN = re.compile(r"[ \t]*(?:([0-9]+)|([A-Z]+[0-9]*)|([-+*/(),]))")

# Function name -> the operator that folds each further argument into the result.
_FUNCTIONS = {"SUM": "+", "MIN": "min", "MAX": "max"}
_PRECEDENCE = {"+": 1, "-": 1, "*": 2, "/": 2, "neg": 3}
_OPERATORS = {"+", "-", "*", "/", "neg", "min", "max"}


class SheetError(Exception):
    """An input line that is fatal to the whole sheet."""


class _BadExpression(Exception):
    pass


def read_definitions(text):
    """Return {name: expression text}; the last definition of a name wins."""
    cells = {}
    for number, line in enumerate(text.split("\n"), start=1):
        line = line.removesuffix("\r").strip(" \t")
        if not line or line.startswith("#"):
            continue
        name, equals, expression = line.partition("=")
        name = name.rstrip(" \t")
        if not equals or not _NAME.fullmatch(name):
            raise SheetError(f"line {number}: expected NAME = EXPR")
        cells[name] = expression.strip(" \t")
    return cells


def _tokenize(expression):
    position = 0
    while position < len(expression):
        match = _TOKEN.match(expression, position)
        if not match:
            raise _BadExpression
        position = match.end()
        yield match.lastindex, match[match.lastindex]


def _literal(digits):
    digits = digits.lstrip("0") or "0"
    # Check the length first: int() refuses extremely long strings.
    if len(digits) > 19 or int(digits) > INT_MAX:
        raise _BadExpression
    return int(digits)


def _compile(expression):
    """Shunting-yard conversion to postfix.

    The result holds ints (literals), operator strings and cell names. On the
    stack, "(" is a plain parenthesis and a list [fold, completed_args] is an
    open function call.
    """
    code = []
    stack = []
    want_operand = True
    tokens = _tokenize(expression)

    for kind, token in tokens:
        if want_operand:
            if kind == 1:
                code.append(_literal(token))
                want_operand = False
            elif token in _FUNCTIONS:
                if next(tokens, (None, None))[1] != "(":
                    raise _BadExpression
                stack.append([_FUNCTIONS[token], 0])
            elif kind == 2 and _NAME.fullmatch(token):
                code.append(token)
                want_operand = False
            elif token == "-":
                stack.append("neg")
            elif token == "(":
                stack.append("(")
            else:
                raise _BadExpression
        elif token in ("+", "-", "*", "/"):
            precedence = _PRECEDENCE[token]
            while stack and _PRECEDENCE.get(_top_operator(stack), 0) >= precedence:
                code.append(stack.pop())
            stack.append(token)
            want_operand = True
        elif token in (",", ")"):
            while stack and _top_operator(stack):
                code.append(stack.pop())
            if not stack:
                raise _BadExpression
            frame = stack[-1]
            if isinstance(frame, list):
                # Fold as each argument ends, so SUM checks every partial sum
                # before the next argument is evaluated.
                if frame[1]:
                    code.append(frame[0])
                frame[1] += 1
            elif token == ",":
                raise _BadExpression
            if token == ")":
                stack.pop()
            else:
                want_operand = True
        else:
            raise _BadExpression

    if want_operand:
        raise _BadExpression
    while stack:
        if not _top_operator(stack):
            raise _BadExpression
        code.append(stack.pop())
    return code


def _top_operator(stack):
    """The operator on top of the stack, or None if it is an open bracket."""
    top = stack[-1]
    return top if isinstance(top, str) and top != "(" else None


def _execute(code, results):
    values = []
    for item in code:
        if type(item) is int:
            values.append(item)
            continue
        if item not in _OPERATORS:
            value = results.get(item, "#REF")
            if type(value) is str:
                return value
        elif item == "neg":
            value = -values.pop()
        else:
            right = values.pop()
            left = values.pop()
            if item == "+":
                value = left + right
            elif item == "-":
                value = left - right
            elif item == "*":
                value = left * right
            elif item == "min":
                value = min(left, right)
            elif item == "max":
                value = max(left, right)
            elif right == 0:
                return "#DIV0"
            else:
                value = abs(left) // abs(right)
                if (left < 0) != (right < 0):
                    value = -value
        if not INT_MIN <= value <= INT_MAX:
            return "#OVERFLOW"
        values.append(value)
    return values[0]


def evaluate(cells):
    """Return {name: int or error string} for {name: expression text}."""
    results = {}
    programs = {}
    for name, expression in cells.items():
        try:
            programs[name] = _compile(expression)
        except _BadExpression:
            results[name] = "#PARSE"

    # Topological sort. A cell becomes ready once every formula it refers to
    # has a result; cells that never do are exactly those that reach a cycle.
    waiting = {}
    dependents = {}
    for name, code in programs.items():
        references = {
            item
            for item in code
            if type(item) is str and item not in _OPERATORS and item in programs
        }
        waiting[name] = len(references)
        for reference in references:
            dependents.setdefault(reference, []).append(name)

    ready = [name for name, count in waiting.items() if not count]
    while ready:
        name = ready.pop()
        results[name] = _execute(programs[name], results)
        for dependent in dependents.get(name, ()):
            waiting[dependent] -= 1
            if not waiting[dependent]:
                ready.append(dependent)

    for name in programs:
        results.setdefault(name, "#CYCLE")
    return results


def _sort_key(name):
    column = name.rstrip("0123456789")
    return len(column), column, int(name[len(column) :])


def run(text):
    """Turn the whole input into the whole output."""
    results = evaluate(read_definitions(text))
    return "".join(f"{name} = {results[name]}\n" for name in sorted(results, key=_sort_key))
