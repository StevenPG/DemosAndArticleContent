package app;

import java.util.ArrayList;
import java.util.List;

/**
 * An expression compiled to postfix order. Both compiling and evaluating use explicit stacks,
 * so nesting depth is not limited by the Java call stack.
 */
final class Formula {
    enum Kind { NUMBER, REF, NEG, ADD, SUB, MUL, DIV, SUM, MIN, MAX, PAREN }

    /**
     * One postfix instruction. {@code value} is the literal for NUMBER and the argument count for
     * SUM, MIN and MAX; {@code name} is the referenced cell for REF.
     */
    record Op(Kind kind, long value, String name) {
        static Op of(Kind kind) {
            return new Op(kind, 0, null);
        }
    }

    /** An operator, parenthesis or function call still waiting on the compiler's stack. */
    private static final class Pending {
        final Kind kind;
        int arguments = 1;

        Pending(Kind kind) {
            this.kind = kind;
        }

        int precedence() {
            return switch (kind) {
                case ADD, SUB -> 1;
                case MUL, DIV -> 2;
                case NEG -> 3;
                default -> 0; // PAREN and calls are only removed by ')'
            };
        }
    }

    final List<Op> ops;

    private Formula(List<Op> ops) {
        this.ops = ops;
    }

    /** Returns the compiled formula, or null if the text is not a valid expression. */
    static Formula compile(String text) {
        List<Op> out = new ArrayList<>();
        List<Pending> stack = new ArrayList<>();
        boolean wantOperand = true;
        int i = skipBlanks(text, 0);
        while (i < text.length()) {
            char c = text.charAt(i);
            if (isWordChar(c)) {
                if (!wantOperand) {
                    return null;
                }
                int end = i + 1;
                while (end < text.length() && isWordChar(text.charAt(end))) {
                    end++;
                }
                String word = text.substring(i, end);
                i = end;
                if (c >= '0' && c <= '9') {
                    // parseLong rejects both trailing letters and values above Long.MAX_VALUE.
                    try {
                        out.add(new Op(Kind.NUMBER, Long.parseLong(word), null));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                    wantOperand = false;
                } else if (CellName.isValid(word)) {
                    out.add(new Op(Kind.REF, 0, word));
                    wantOperand = false;
                } else {
                    Kind function = switch (word) {
                        case "SUM" -> Kind.SUM;
                        case "MIN" -> Kind.MIN;
                        case "MAX" -> Kind.MAX;
                        default -> null;
                    };
                    i = skipBlanks(text, i);
                    if (function == null || i == text.length() || text.charAt(i) != '(') {
                        return null;
                    }
                    stack.add(new Pending(function));
                    i++;
                }
            } else if (wantOperand) {
                if (c == '-') {
                    stack.add(new Pending(Kind.NEG));
                } else if (c == '(') {
                    stack.add(new Pending(Kind.PAREN));
                } else {
                    return null;
                }
                i++;
            } else {
                if (c == ')' || c == ',') {
                    reduce(stack, out, 1);
                    if (stack.isEmpty()) {
                        return null;
                    }
                    Pending open = stack.getLast();
                    if (c == ',') {
                        if (open.kind == Kind.PAREN) {
                            return null;
                        }
                        open.arguments++;
                        wantOperand = true;
                    } else {
                        stack.removeLast();
                        if (open.kind != Kind.PAREN) {
                            out.add(new Op(open.kind, open.arguments, null));
                        }
                    }
                } else {
                    Kind binary = switch (c) {
                        case '+' -> Kind.ADD;
                        case '-' -> Kind.SUB;
                        case '*' -> Kind.MUL;
                        case '/' -> Kind.DIV;
                        default -> null;
                    };
                    if (binary == null) {
                        return null;
                    }
                    Pending next = new Pending(binary);
                    reduce(stack, out, next.precedence()); // >= makes operators left-associative
                    stack.add(next);
                    wantOperand = true;
                }
                i++;
            }
            i = skipBlanks(text, i);
        }
        if (wantOperand) {
            return null;
        }
        reduce(stack, out, 1);
        return stack.isEmpty() ? new Formula(out) : null;
    }

    private static void reduce(List<Pending> stack, List<Op> out, int minPrecedence) {
        while (!stack.isEmpty() && stack.getLast().precedence() >= minPrecedence) {
            out.add(Op.of(stack.removeLast().kind));
        }
    }

    private static boolean isWordChar(char c) {
        return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static int skipBlanks(String s, int i) {
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }
}
