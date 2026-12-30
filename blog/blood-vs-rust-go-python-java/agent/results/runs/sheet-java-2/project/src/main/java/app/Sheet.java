package app;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/** The cells defined by an input text. */
final class Sheet {
    static final class BadLineException extends Exception {
        BadLineException(int line) {
            super("error: invalid input on line " + line);
        }
    }

    /** Cell definitions; a null formula marks an expression that did not parse. */
    private final Map<CellName, Formula> cells;

    private Sheet(Map<CellName, Formula> cells) {
        this.cells = cells;
    }

    static Sheet read(String input) throws BadLineException {
        Map<CellName, Formula> cells = new HashMap<>();
        int number = 0;
        for (int start = 0; start < input.length(); ) {
            int end = input.indexOf('\n', start);
            if (end < 0) {
                end = input.length();
            }
            String line = input.substring(start, end);
            start = end + 1;
            number++;

            String content = trimBlanks(line);
            if (content.isEmpty() || content.startsWith("#")) {
                continue;
            }
            int equals = content.indexOf('=');
            CellName name = equals < 0
                    ? null
                    : CellName.parse(trimBlanks(content.substring(0, equals)));
            if (name == null) {
                throw new BadLineException(number);
            }
            cells.put(name, Formula.parse(content.substring(equals + 1)));
        }
        return new Sheet(cells);
    }

    /** Strips spaces and tabs only, unlike {@link String#trim} and {@link String#strip}. */
    private static String trimBlanks(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isBlank(text.charAt(start))) {
            start++;
        }
        while (end > start && isBlank(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    /**
     * Evaluates every cell in dependency order. A cell is evaluated once all the defined cells it
     * references have been; cells never reached that way are exactly those that lead to a cycle.
     */
    SortedMap<CellName, Result> evaluate() {
        Map<CellName, Integer> waitingFor = new HashMap<>();
        Map<CellName, List<CellName>> dependents = new HashMap<>();
        ArrayDeque<CellName> ready = new ArrayDeque<>();
        cells.forEach((name, formula) -> {
            int count = 0;
            if (formula != null) {
                for (CellName reference : formula.references()) {
                    if (cells.containsKey(reference)) {
                        dependents.computeIfAbsent(reference, key -> new ArrayList<>()).add(name);
                        count++;
                    }
                }
            }
            if (count == 0) {
                ready.add(name);
            } else {
                waitingFor.put(name, count);
            }
        });

        Map<CellName, Result> results = new HashMap<>();
        while (!ready.isEmpty()) {
            CellName name = ready.remove();
            Formula formula = cells.get(name);
            results.put(name, formula == null
                    ? Result.of(Result.Error.PARSE)
                    : formula.evaluate(reference ->
                            results.getOrDefault(reference, Result.of(Result.Error.REF))));
            for (CellName dependent : dependents.getOrDefault(name, List.of())) {
                if (waitingFor.merge(dependent, -1, Integer::sum) == 0) {
                    ready.add(dependent);
                }
            }
        }

        SortedMap<CellName, Result> sorted = new TreeMap<>();
        for (CellName name : cells.keySet()) {
            sorted.put(name, results.getOrDefault(name, Result.of(Result.Error.CYCLE)));
        }
        return sorted;
    }
}
