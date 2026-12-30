package app;

import java.io.IOException;
import java.io.PrintStream;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The retention logic. It sees files only through a {@link Store} and time only through a clock. */
final class Sweeper {
    static final int OK = 0;
    static final int IO_ERROR = 1;
    static final int BAD_CONFIG = 2;
    static final int MISSING = 3;
    static final int USAGE = 64;

    /** A non-empty stem, a hyphen and a date, ending where the suffix begins. */
    private static final Pattern DATED =
            Pattern.compile(".+-([0-9]{4})-([0-9]{2})-([0-9]{2})", Pattern.DOTALL);

    private record Match(Rule rule, LocalDate date) {}

    private final Store store;
    private final Clock clock;
    private final PrintStream out;
    private final PrintStream err;

    Sweeper(Store store, Clock clock, PrintStream out, PrintStream err) {
        this.store = store;
        this.clock = clock;
        this.out = out;
        this.err = err;
    }

    /** Applies the policy and returns the exit status. */
    int sweep(boolean dryRun) throws IOException {
        Optional<String> config = store.readConfig();
        if (config.isEmpty()) {
            err.println("retention.conf not found");
            return MISSING;
        }
        List<Rule> rules;
        try {
            rules = Rule.parse(config.get());
        } catch (Rule.InvalidRule e) {
            err.println(e.getMessage());
            return BAD_CONFIG;
        }

        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        int archived = 0;
        int deleted = 0;
        int kept = 0;
        int ignored = 0;
        // One char per byte, so natural String order is byte order.
        for (String name : store.listFiles().stream().sorted().toList()) {
            if (name.equals("retention.conf") || name.equals("sweep.log")) {
                continue;
            }
            Match match = match(name, rules);
            if (match == null) {
                ignored++;
            } else if (ChronoUnit.DAYS.between(match.date(), today) <= match.rule().days()) {
                kept++;
            } else {
                Rule.Action action = match.rule().action();
                if (!dryRun) {
                    apply(action, name);
                }
                out.print(action.word() + " " + name + "\n");
                out.flush();
                if (!dryRun) {
                    store.appendLog(clock.instant().getEpochSecond() + " " + action.word() + " " + name + "\n");
                }
                if (action == Rule.Action.ARCHIVE) {
                    archived++;
                } else {
                    deleted++;
                }
            }
        }
        out.print("archived=" + archived + " deleted=" + deleted + " kept=" + kept + " ignored=" + ignored + "\n");
        return OK;
    }

    private void apply(Rule.Action action, String name) throws IOException {
        if (action == Rule.Action.DELETE) {
            store.delete(name);
            return;
        }
        String target = name;
        for (int n = 1; store.isArchived(target); n++) {
            target = name + "." + n;
        }
        store.archive(name, target);
    }

    /** The first rule whose suffix is exactly what follows a real date in the name, or null. */
    private static Match match(String name, List<Rule> rules) {
        for (Rule rule : rules) {
            if (!name.endsWith(rule.suffix())) {
                continue;
            }
            Matcher m = DATED.matcher(name.substring(0, name.length() - rule.suffix().length()));
            if (!m.matches()) {
                continue;
            }
            try {
                LocalDate date = LocalDate.of(Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
                return new Match(rule, date);
            } catch (DateTimeException e) {
                // Not a calendar date under this split; another suffix may give a different one.
            }
        }
        return null;
    }
}
