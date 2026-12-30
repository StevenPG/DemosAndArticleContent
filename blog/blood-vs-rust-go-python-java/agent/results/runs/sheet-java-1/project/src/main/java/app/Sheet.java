package app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Reads a whole sheet, evaluates every cell and renders the result listing. */
final class Sheet {
    static final class BadLineException extends Exception {
        BadLineException(int line) {
            super("error: invalid input on line " + line);
        }
    }

    private enum CellError {
        PARSE, CYCLE, REF, DIV0, OVERFLOW;

        @Override
        public String toString() {
            return "#" + name();
        }
    }

    /** Aborts the evaluation of one cell. Carries no stack trace, so it is cheap to throw. */
    private static final class Failure extends RuntimeException {
        final CellError error;

        Failure(CellError error) {
            super(null, null, false, false);
            this.error = error;
        }
    }

    private static final class Cell {
        Formula formula; // null if the expression is not valid
        final List<Cell> dependents = new ArrayList<>(); // one entry per reference to this cell
        int waitingOn; // references to defined cells that are not yet evaluated
        long value;
        CellError error;
    }

    private Sheet() {}

    static String run(String input) throws BadLineException {
        Map<String, Cell> cells = load(input);
        evaluateAll(cells);
        Map<String, Cell> sorted = new TreeMap<>(CellName.ORDER);
        sorted.putAll(cells);
        StringBuilder out = new StringBuilder();
        sorted.forEach((name, cell) -> {
            out.append(name).append(" = ");
            if (cell.error == null) {
                out.append(cell.value);
            } else {
                out.append(cell.error);
            }
            out.append('\n');
        });
        return out.toString();
    }

    private static Map<String, Cell> load(String input) throws BadLineException {
        Map<String, String> definitions = new HashMap<>();
        int number = 0;
        for (int start = 0; start < input.length(); ) {
            int newline = input.indexOf('\n', start);
            int end = newline < 0 ? input.length() : newline;
            number++;
            // Accept CRLF line endings.
            int textEnd = newline > start && input.charAt(newline - 1) == '\r' ? end - 1 : end;
            String line = trimBlanks(input.substring(start, textEnd));
            start = end + 1;
            if (line.isEmpty() || line.charAt(0) == '#') {
                continue;
            }
            int equals = line.indexOf('=');
            String name = equals < 0 ? "" : trimBlanks(line.substring(0, equals));
            if (!CellName.isValid(name)) {
                throw new BadLineException(number);
            }
            definitions.put(name, line.substring(equals + 1)); // last definition wins
        }

        Map<String, Cell> cells = new HashMap<>();
        definitions.forEach((name, text) -> {
            Cell cell = new Cell();
            cell.formula = Formula.compile(text);
            cells.put(name, cell);
        });
        return cells;
    }

    /**
     * Evaluates cells in dependency order (Kahn's algorithm). A cell never becomes ready exactly
     * when its references can reach a cycle.
     */
    private static void evaluateAll(Map<String, Cell> cells) {
        for (Cell cell : cells.values()) {
            if (cell.formula == null) {
                continue;
            }
            for (Formula.Op op : cell.formula.ops) {
                Cell target = op.kind() == Formula.Kind.REF ? cells.get(op.name()) : null;
                if (target != null) {
                    target.dependents.add(cell);
                    cell.waitingOn++;
                }
            }
        }
        List<Cell> ready = new ArrayList<>();
        for (Cell cell : cells.values()) {
            if (cell.waitingOn == 0) {
                ready.add(cell);
            }
        }
        // The list grows while it is walked.
        for (int i = 0; i < ready.size(); i++) {
            Cell cell = ready.get(i);
            evaluate(cell, cells);
            for (Cell dependent : cell.dependents) {
                if (--dependent.waitingOn == 0) {
                    ready.add(dependent);
                }
            }
        }
        for (Cell cell : cells.values()) {
            if (cell.waitingOn > 0) {
                cell.error = CellError.CYCLE;
            }
        }
    }

    private static void evaluate(Cell cell, Map<String, Cell> cells) {
        if (cell.formula == null) {
            cell.error = CellError.PARSE;
            return;
        }
        long[] stack = new long[cell.formula.ops.size()];
        int top = 0;
        try {
            for (Formula.Op op : cell.formula.ops) {
                switch (op.kind()) {
                    case NUMBER -> stack[top++] = op.value();
                    case REF -> {
                        Cell target = cells.get(op.name());
                        if (target == null) {
                            throw new Failure(CellError.REF);
                        }
                        if (target.error != null) {
                            throw new Failure(target.error);
                        }
                        stack[top++] = target.value;
                    }
                    case NEG -> stack[top - 1] = Math.negateExact(stack[top - 1]);
                    case ADD, SUB, MUL, DIV -> {
                        long right = stack[--top];
                        stack[top - 1] = apply(op.kind(), stack[top - 1], right);
                    }
                    case SUM, MIN, MAX -> {
                        int first = top - (int) op.value();
                        long result = stack[first];
                        for (int i = first + 1; i < top; i++) {
                            result = switch (op.kind()) {
                                case SUM -> Math.addExact(result, stack[i]);
                                case MIN -> Math.min(result, stack[i]);
                                default -> Math.max(result, stack[i]);
                            };
                        }
                        stack[first] = result;
                        top = first + 1;
                    }
                    case PAREN -> throw new IllegalStateException("PAREN is never emitted");
                }
            }
            cell.value = stack[0];
        } catch (Failure e) {
            cell.error = e.error;
        } catch (ArithmeticException e) {
            cell.error = CellError.OVERFLOW;
        }
    }

    private static long apply(Formula.Kind kind, long left, long right) {
        return switch (kind) {
            case ADD -> Math.addExact(left, right);
            case SUB -> Math.subtractExact(left, right);
            case MUL -> Math.multiplyExact(left, right);
            default -> {
                if (right == 0) {
                    throw new Failure(CellError.DIV0);
                }
                yield Math.divideExact(left, right);
            }
        };
    }

    private static String trimBlanks(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == ' ' || s.charAt(start) == '\t')) {
            start++;
        }
        while (end > start && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '\t')) {
            end--;
        }
        return s.substring(start, end);
    }
}
