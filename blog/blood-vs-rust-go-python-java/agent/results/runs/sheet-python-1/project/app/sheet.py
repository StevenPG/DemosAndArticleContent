"""Read a sheet, evaluate every cell and format the results."""

from app.expr import INT_MAX, INT_MIN, NAME, ParseError, compile_expr

# Error results are strings; values are ints.
PARSE = "#PARSE"
CYCLE = "#CYCLE"
REF = "#REF"
DIV0 = "#DIV0"
OVERFLOW = "#OVERFLOW"


class InputError(Exception):
    def __init__(self, line_number):
        super().__init__(f"invalid input on line {line_number}")
        self.line_number = line_number


def read_definitions(text):
    """Map each cell name to its expression text; the last definition wins."""
    definitions = {}
    for number, line in enumerate(text.split("\n"), start=1):
        line = line.strip(" \t")
        if not line or line.startswith("#"):
            continue
        name, equals, expr = line.partition("=")
        name = name.rstrip(" \t")
        if not equals or not NAME.fullmatch(name):
            raise InputError(number)
        definitions[name] = expr
    return definitions


def _divide(a, b):
    quotient = abs(a) // abs(b)
    return quotient if (a < 0) == (b < 0) else -quotient


def _run(code, results):
    """Evaluate postfix code; return an int or the first error met."""
    stack = []
    for item in code:
        if type(item) is int:
            stack.append(item)
            continue
        if type(item) is tuple:
            value = results.get(item[1], REF)
            if type(value) is str:
                return value
            stack.append(value)
            continue
        b = stack.pop()
        if item == "neg":
            value = -b
        else:
            a = stack.pop()
            if item == "+":
                value = a + b
            elif item == "-":
                value = a - b
            elif item == "*":
                value = a * b
            elif item == "/":
                if b == 0:
                    return DIV0
                value = _divide(a, b)
            elif item == "min":
                value = min(a, b)
            else:
                value = max(a, b)
        if not INT_MIN <= value <= INT_MAX:
            return OVERFLOW
        stack.append(value)
    return stack[0]


def evaluate(definitions):
    """Map each cell name to its result."""
    results = {}
    programs = {}
    for name, expr in definitions.items():
        try:
            programs[name] = compile_expr(expr)
        except ParseError:
            results[name] = PARSE

    # Topological order: a cell is ready once every cell it refers to is done.
    waiting = {}
    dependents = {}
    ready = []
    for name, code in programs.items():
        refs = {item[1] for item in code if type(item) is tuple}
        pending = [ref for ref in refs if ref in programs]
        for ref in pending:
            dependents.setdefault(ref, []).append(name)
        waiting[name] = len(pending)
        if not pending:
            ready.append(name)

    while ready:
        name = ready.pop()
        results[name] = _run(programs[name], results)
        for dependent in dependents.get(name, ()):
            waiting[dependent] -= 1
            if not waiting[dependent]:
                ready.append(dependent)

    # Whatever never became ready is on a cycle or can reach one.
    for name in programs:
        if name not in results:
            results[name] = CYCLE
    return results


def _order(name):
    column, row = NAME.fullmatch(name).groups()
    return len(column), column, int(row)


def render(text):
    """Return the output for a whole input sheet, or raise InputError."""
    results = evaluate(read_definitions(text))
    return "".join(f"{name} = {results[name]}\n" for name in sorted(results, key=_order))
