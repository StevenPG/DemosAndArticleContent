package app;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * A parsed expression, held as postfix code. Parsing and evaluation both use explicit stacks, so
 * no expression can exhaust the call stack.
 */
final class Formula {
    private enum Op {
        LITERAL, REFERENCE, NEGATE, ADD, SUBTRACT, MULTIPLY, DIVIDE, MIN, MAX
    }

    private record Instruction(Op op, long literal, CellName reference) {
        Instruction(Op op) {
            this(op, 0, null);
        }
    }

    /** An entry of the parser's stack: a pending operator, or an open parenthesis or call. */
    private static final class Pending {
        final Op op; // the operator, or how a call combines its arguments; null for plain "("
        final boolean open;
        boolean hasArgument;

        Pending(Op op, boolean open) {
            this.op = op;
            this.open = open;
        }
    }

    private final List<Instruction> code;

    private Formula(List<Instruction> code) {
        this.code = code;
    }

    /** Returns the formula for {@code text}, or null if it is not a valid expression. */
    static Formula parse(String text) {
        List<Instruction> code = new ArrayList<>();
        List<Pending> stack = new ArrayList<>();
        boolean wantOperand = true;
        int i = 0;
        int length = text.length();
        while (i < length) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t') {
                i++;
            } else if (wantOperand) {
                if (c == '-') {
                    stack.add(new Pending(Op.NEGATE, false));
                    i++;
                } else if (c == '(') {
                    stack.add(new Pending(null, true));
                    i++;
                } else if (isDigit(c)) {
                    int start = i;
                    while (i < length && isDigit(text.charAt(i))) {
                        i++;
                    }
                    try {
                        long value = Long.parseLong(text, start, i, 10);
                        code.add(new Instruction(Op.LITERAL, value, null));
                    } catch (NumberFormatException tooLarge) {
                        return null;
                    }
                    wantOperand = false;
                } else if (isLetter(c)) {
                    int start = i;
                    while (i < length && isLetter(text.charAt(i))) {
                        i++;
                    }
                    int digits = i;
                    while (i < length && isDigit(text.charAt(i))) {
                        i++;
                    }
                    String word = text.substring(start, i);
                    if (i > digits) {
                        CellName name = CellName.parse(word);
                        if (name == null) {
                            return null;
                        }
                        code.add(new Instruction(Op.REFERENCE, 0, name));
                        wantOperand = false;
                    } else {
                        Op combine = switch (word) {
                            case "SUM" -> Op.ADD;
                            case "MIN" -> Op.MIN;
                            case "MAX" -> Op.MAX;
                            default -> null;
                        };
                        while (i < length && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
                            i++;
                        }
                        if (combine == null || i == length || text.charAt(i) != '(') {
                            return null;
                        }
                        stack.add(new Pending(combine, true));
                        i++;
                    }
                } else {
                    return null;
                }
            } else if (c == ')' || c == ',') {
                while (!stack.isEmpty() && !stack.getLast().open) {
                    code.add(new Instruction(stack.removeLast().op));
                }
                if (stack.isEmpty()) {
                    return null;
                }
                Pending open = stack.getLast();
                if (c == ',' && open.op == null) {
                    return null;
                }
                // Combine each argument as soon as it is complete, so SUM(a, b, c) behaves
                // exactly like a + b + c, including which error is met first.
                if (open.hasArgument) {
                    code.add(new Instruction(open.op));
                }
                if (c == ',') {
                    open.hasArgument = true;
                    wantOperand = true;
                } else {
                    stack.removeLast();
                }
                i++;
            } else {
                Op op = switch (c) {
                    case '+' -> Op.ADD;
                    case '-' -> Op.SUBTRACT;
                    case '*' -> Op.MULTIPLY;
                    case '/' -> Op.DIVIDE;
                    default -> null;
                };
                if (op == null) {
                    return null;
                }
                while (!stack.isEmpty() && !stack.getLast().open
                        && precedence(stack.getLast().op) >= precedence(op)) {
                    code.add(new Instruction(stack.removeLast().op));
                }
                stack.add(new Pending(op, false));
                wantOperand = true;
                i++;
            }
        }
        if (wantOperand) {
            return null;
        }
        while (!stack.isEmpty()) {
            Pending pending = stack.removeLast();
            if (pending.open) {
                return null;
            }
            code.add(new Instruction(pending.op));
        }
        return new Formula(code);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isLetter(char c) {
        return c >= 'A' && c <= 'Z';
    }

    private static int precedence(Op op) {
        return switch (op) {
            case ADD, SUBTRACT -> 1;
            case MULTIPLY, DIVIDE -> 2;
            default -> 3; // NEGATE
        };
    }

    /** Every cell the expression mentions, possibly with repeats. */
    List<CellName> references() {
        return code.stream()
                .filter(instruction -> instruction.op == Op.REFERENCE)
                .map(Instruction::reference)
                .toList();
    }

    /** Evaluates the formula; {@code lookup} supplies the result of a referenced cell. */
    Result evaluate(Function<CellName, Result> lookup) {
        long[] values = new long[code.size()];
        int top = 0;
        for (Instruction instruction : code) {
            switch (instruction.op) {
                case LITERAL -> values[top++] = instruction.literal;
                case REFERENCE -> {
                    Result result = lookup.apply(instruction.reference);
                    if (result.error() != null) {
                        return result;
                    }
                    values[top++] = result.value();
                }
                case NEGATE -> {
                    if (values[top - 1] == Long.MIN_VALUE) {
                        return Result.of(Result.Error.OVERFLOW);
                    }
                    values[top - 1] = -values[top - 1];
                }
                default -> {
                    long right = values[--top];
                    long left = values[top - 1];
                    if (instruction.op == Op.DIVIDE && right == 0) {
                        return Result.of(Result.Error.DIV0);
                    }
                    try {
                        values[top - 1] = apply(instruction.op, left, right);
                    } catch (ArithmeticException overflow) {
                        return Result.of(Result.Error.OVERFLOW);
                    }
                }
            }
        }
        return Result.of(values[0]);
    }

    private static long apply(Op op, long left, long right) {
        return switch (op) {
            case ADD -> Math.addExact(left, right);
            case SUBTRACT -> Math.subtractExact(left, right);
            case MULTIPLY -> Math.multiplyExact(left, right);
            case DIVIDE -> Math.divideExact(left, right);
            case MIN -> Math.min(left, right);
            case MAX -> Math.max(left, right);
            default -> throw new IllegalStateException("not a binary operator: " + op);
        };
    }
}
