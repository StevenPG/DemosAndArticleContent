package app;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

record Rule(String suffix, int days, Action action) {
    enum Action {
        ARCHIVE, DELETE;

        String word() {
            return this == ARCHIVE ? "archive" : "delete";
        }
    }

    static final class InvalidRule extends Exception {
        InvalidRule(int line, String reason) {
            super("retention.conf:" + line + ": " + reason);
        }
    }

    private static final Pattern SPACES = Pattern.compile(" +");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern BLANK = Pattern.compile("[ \\t\\r\\f\\x0B]*");
    private static final int MAX_DAYS = 36500;

    static List<Rule> parse(String config) throws InvalidRule {
        List<Rule> rules = new ArrayList<>();
        String[] lines = config.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("#") || BLANK.matcher(line).matches()) {
                continue;
            }
            rules.add(parseLine(line, i + 1));
        }
        return rules;
    }

    private static Rule parseLine(String line, int number) throws InvalidRule {
        // Leading and trailing spaces are tolerated.
        String[] fields = SPACES.split(line.replaceAll("^ +", ""));
        if (fields.length != 3) {
            throw new InvalidRule(number, "expected SUFFIX DAYS ACTION");
        }
        if (fields[0].length() < 2 || fields[0].charAt(0) != '.') {
            throw new InvalidRule(number, "SUFFIX must be '.' followed by at least one character");
        }
        if (!DIGITS.matcher(fields[1]).matches()) {
            throw new InvalidRule(number, "DAYS must be a whole number");
        }
        // Drop leading zeros so that the length check cannot reject a small number.
        String digits = fields[1].replaceFirst("^0+(?=.)", "");
        if (digits.length() > 5 || Integer.parseInt(digits) > MAX_DAYS) {
            throw new InvalidRule(number, "DAYS must be at most " + MAX_DAYS);
        }
        Action action = switch (fields[2]) {
            case "archive" -> Action.ARCHIVE;
            case "delete" -> Action.DELETE;
            default -> throw new InvalidRule(number, "ACTION must be archive or delete");
        };
        return new Rule(fields[0], Integer.parseInt(digits), action);
    }
}
