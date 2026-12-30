package app;

import java.io.IOException;
import java.io.PrintStream;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Applies a policy to a directory. Reaches the disk and the time only through its arguments. */
final class Sweeper {
    private final FileStore store;
    private final Clock clock;
    private final PrintStream out;

    /** {@code out} must encode as ISO-8859-1 so that byte-string names come out unchanged. */
    Sweeper(FileStore store, Clock clock, PrintStream out) {
        this.store = store;
        this.clock = clock;
        this.out = out;
    }

    void sweep(Policy policy, boolean dryRun) throws IOException {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<String> names = new ArrayList<>(store.regularFiles());
        names.sort(null);

        int archived = 0;
        int deleted = 0;
        int kept = 0;
        int ignored = 0;
        for (String name : names) {
            if (name.equals("retention.conf") || name.equals("sweep.log")) {
                continue;
            }
            Optional<Policy.Match> match = policy.match(name);
            if (match.isEmpty()) {
                ignored++;
                continue;
            }
            Policy.Rule rule = match.get().rule();
            if (ChronoUnit.DAYS.between(match.get().date(), today) <= rule.days()) {
                kept++;
                continue;
            }
            if (rule.action() == Policy.Action.ARCHIVE) {
                archive(name, dryRun);
                archived++;
            } else {
                if (!dryRun) {
                    store.delete(name);
                }
                deleted++;
            }
            String done = rule.action().word() + " " + name;
            out.print(done + "\n");
            if (!dryRun) {
                store.appendLog(clock.instant().getEpochSecond() + " " + done + "\n");
            }
        }
        out.print("archived=" + archived + " deleted=" + deleted
                + " kept=" + kept + " ignored=" + ignored + "\n");
    }

    private void archive(String name, boolean dryRun) throws IOException {
        store.checkArchive();
        if (dryRun) {
            return;
        }
        String target = name;
        for (int n = 1; store.existsInArchive(target); n++) {
            target = name + "." + n;
        }
        store.moveToArchive(name, target);
    }
}
