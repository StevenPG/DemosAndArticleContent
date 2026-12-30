package app;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The rules of a retention.conf file. */
record Policy(List<Rule> rules) {
    private static final int MAX_DAYS = 36500;

    // STEM (at least one character), then the date. DOTALL: names may contain line breaks.
    private static final Pattern DATED =
            Pattern.compile(".+-([0-9]{4})-([0-9]{2})-([0-9]{2})", Pattern.DOTALL);

    enum Action {
        ARCHIVE, DELETE;

        String word() {
            return this == ARCHIVE ? "archive" : "delete";
        }
    }

    record Rule(String suffix, int days, Action action) {}

    /** A file name that a rule applies to. */
    record Match(Rule rule, LocalDate date) {}

    static final class InvalidRuleException extends Exception {
        InvalidRuleException(int line, String reason) {
            super("retention.conf:" + line + ": " + reason);
        }
    }

    /** Parses the file's content, given as a byte string (see {@link FileStore}). */
    static Policy parse(String content) throws InvalidRuleException {
        List<Rule> rules = new ArrayList<>();
        String[] lines = content.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            if (line.startsWith("#") || line.chars().allMatch(c -> c == ' ' || c == '\t')) {
                continue;
            }
            rules.add(parseRule(line, i + 1));
        }
        return new Policy(List.copyOf(rules));
    }

    private static Rule parseRule(String line, int number) throws InvalidRuleException {
        List<String> fields = new ArrayList<>();
        for (String field : line.split(" ")) {
            if (!field.isEmpty()) {
                fields.add(field);
            }
        }
        if (fields.size() != 3) {
            throw new InvalidRuleException(number, "expected SUFFIX DAYS ACTION");
        }
        String suffix = fields.get(0);
        if (!suffix.startsWith(".") || suffix.length() < 2) {
            throw new InvalidRuleException(number, "SUFFIX must be '.' followed by at least one character");
        }
        int days = parseDays(fields.get(1));
        if (days < 0) {
            throw new InvalidRuleException(number, "DAYS must be a whole number from 0 to " + MAX_DAYS);
        }
        Action action = switch (fields.get(2)) {
            case "archive" -> Action.ARCHIVE;
            case "delete" -> Action.DELETE;
            default -> throw new InvalidRuleException(number, "ACTION must be 'archive' or 'delete'");
        };
        return new Rule(suffix, days, action);
    }

    /** Returns -1 if the text is not a valid DAYS value. */
    private static int parseDays(String text) {
        int value = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
            if (value > MAX_DAYS) {
                return -1;
            }
        }
        return value;
    }

    /** The first rule, in file order, for which the name is STEM-YYYY-MM-DD plus its suffix. */
    Optional<Match> match(String name) {
        for (Rule rule : rules) {
            if (!name.endsWith(rule.suffix())) {
                continue;
            }
            Matcher m = DATED.matcher(name.substring(0, name.length() - rule.suffix().length()));
            if (!m.matches()) {
                continue;
            }
            try {
                LocalDate date = LocalDate.of(
                        Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)));
                return Optional.of(new Match(rule, date));
            } catch (DateTimeException notARealDate) {
                // Not dated as far as this rule is concerned.
            }
        }
        return Optional.empty();
    }
}
