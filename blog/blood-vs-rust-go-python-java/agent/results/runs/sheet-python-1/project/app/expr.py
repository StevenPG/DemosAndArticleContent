"""Compile an expression into postfix code, without recursion."""

import re

INT_MAX = 2**63 - 1
INT_MIN = -(2**63)

NAME = re.compile(r"([A-Z]{1,3})([1-9][0-9]{0,5})")
_TOKEN = re.compile(r"[ \t]*(?:([0-9]+)|([A-Z]+[0-9]*)|([-+*/(),]))")
_PRECEDENCE = {"+": 1, "-": 1, "*": 2, "/": 2, "neg": 3}
_FUNCTIONS = {"SUM": "+", "MIN": "min", "MAX": "max"}


class ParseError(Exception):
    pass


def _tokens(text):
    text = text.rstrip(" \t")
    pos = 0
    while pos < len(text):
        match = _TOKEN.match(text, pos)
        if match is None:
            raise ParseError
        pos = match.end()
        yield match.lastindex, match[match.lastindex]


def compile_expr(text):
    """Return postfix code for text, or raise ParseError.

    Items are ints (literals), ("ref", name), or operator strings. A function
    becomes a left-to-right fold: SUM(a, b, c) is a b + c +.
    """
    code = []
    # Operators, "(" for a group, or (fold_operator, has_earlier_argument).
    stack = []
    want_operand = True
    function = None  # fold operator of a function name still awaiting "("

    def reduce(precedence):
        while stack and isinstance(stack[-1], str) and stack[-1] != "(":
            if _PRECEDENCE[stack[-1]] < precedence:
                break
            code.append(stack.pop())

    for kind, token in _tokens(text):
        if function is not None:
            if token != "(":
                raise ParseError
            stack.append((function, False))
            function = None
        elif want_operand:
            if kind == 1:
                digits = token.lstrip("0") or "0"
                # The length test also avoids int()'s limit on huge strings.
                if len(digits) > 19 or int(digits) > INT_MAX:
                    raise ParseError
                code.append(int(digits))
                want_operand = False
            elif kind == 2:
                if token in _FUNCTIONS:
                    function = _FUNCTIONS[token]
                elif NAME.fullmatch(token):
                    code.append(("ref", token))
                    want_operand = False
                else:
                    raise ParseError
            elif token == "-":
                stack.append("neg")
            elif token == "(":
                stack.append("(")
            else:
                raise ParseError
        elif token in ("+", "-", "*", "/"):
            reduce(_PRECEDENCE[token])
            stack.append(token)
            want_operand = True
        elif token in (",", ")"):
            reduce(0)
            if not stack:
                raise ParseError
            top = stack.pop()
            if top == "(":
                if token == ",":
                    raise ParseError
                continue
            fold, has_earlier = top
            if has_earlier:
                code.append(fold)
            if token == ",":
                stack.append((fold, True))
                want_operand = True
        else:
            raise ParseError

    if want_operand:  # also covers a function name with nothing after it
        raise ParseError
    reduce(0)
    if stack:
        raise ParseError
    return code
