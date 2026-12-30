package app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SweeperTest {
    /** In-memory files: name to contents. */
    private static final class MemoryStore implements Store {
        String config = ".log 30 delete\n.txt 10 archive\n";
        final Map<String, String> files = new HashMap<>();
        final Map<String, String> archive = new HashMap<>();
        final StringBuilder log = new StringBuilder();

        @Override
        public Optional<String> readConfig() {
            return Optional.ofNullable(config);
        }

        @Override
        public List<String> listFiles() {
            return new ArrayList<>(files.keySet());
        }

        @Override
        public void delete(String name) {
            files.remove(name);
        }

        @Override
        public boolean isArchived(String name) {
            return archive.containsKey(name);
        }

        @Override
        public void archive(String name, String archivedName) throws IOException {
            if (archive.putIfAbsent(archivedName, files.remove(name)) != null) {
                throw new IOException("would overwrite " + archivedName);
            }
        }

        @Override
        public void appendLog(String line) {
            log.append(line);
        }
    }

    // Late in the UTC day, in a zone where it is already tomorrow.
    private static final Instant NOW = Instant.parse("2026-03-31T23:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneId.of("Pacific/Auckland"));

    private final MemoryStore store = new MemoryStore();
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int sweep(boolean dryRun) throws IOException {
        return new Sweeper(store, CLOCK, new PrintStream(out), new PrintStream(err)).sweep(dryRun);
    }

    private void add(String... names) {
        for (String name : names) {
            store.files.put(name, "contents of " + name);
        }
    }

    private String output() {
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void actsOnlyWhenAgeExceedsDays() throws IOException {
        add("a-2026-03-01.log", "b-2026-02-28.log", "c-2026-03-21.txt", "d-2026-03-20.txt");

        assertEquals(0, sweep(false));

        // a is exactly 30 days old and c exactly 10.
        assertEquals("delete b-2026-02-28.log\narchive d-2026-03-20.txt\n"
                + "archived=1 deleted=1 kept=2 ignored=0\n", output());
    }

    @Test
    void archiveNameCollisionUsesFirstFreeNumber() throws IOException {
        add("a-2026-01-01.txt");
        store.archive.put("a-2026-01-01.txt", "old");
        store.archive.put("a-2026-01-01.txt.1", "older");

        sweep(false);

        assertEquals("contents of a-2026-01-01.txt", store.archive.get("a-2026-01-01.txt.2"));
        assertEquals("old", store.archive.get("a-2026-01-01.txt"));
        assertEquals("older", store.archive.get("a-2026-01-01.txt.1"));
    }

    @Test
    void dryRunPrintsTheSameAndChangesNothing() throws IOException {
        add("a-2026-01-01.log", "b-2026-01-01.txt");
        Map<String, String> before = Map.copyOf(store.files);

        assertEquals(0, sweep(true));
        String dry = output();
        assertEquals(before, store.files);
        assertTrue(store.archive.isEmpty());
        assertEquals("", store.log.toString());

        out.reset();
        sweep(false);
        assertEquals(dry, output());
    }

    @Test
    void logsEachActionWithUnixSeconds() throws IOException {
        add("a-2026-01-01.log", "b-2026-01-01.txt");

        sweep(false);

        long seconds = NOW.getEpochSecond();
        assertEquals(seconds + " delete a-2026-01-01.log\n" + seconds + " archive b-2026-01-01.txt\n",
                store.log.toString());
    }

    @Test
    void ignoresUnmatchedNamesAndSkipsItsOwnFiles() throws IOException {
        add("retention.conf", "sweep.log", "notes.log", "-2026-01-01.log", "a-2026-02-30.log",
                "a-2026-01-01.log.1", "a-2026-01-01.LOG", "a-2026-01-01.tar.log", "a-2099-01-01.log");

        sweep(false);

        assertEquals("archived=0 deleted=0 kept=1 ignored=6\n", output());
    }

    @Test
    void firstMatchingRuleAppliesAndSuffixIsWhatFollowsTheDate() throws IOException {
        store.config = ".gz 0 delete\n.tar.gz 0 archive\n.tar.gz 0 delete\n";
        add("a-2026-01-01.tar.gz");

        sweep(false);

        assertTrue(output().startsWith("archive a-2026-01-01.tar.gz\n"));
    }

    @Test
    void processesInByteOrder() throws IOException {
        // UTF-8 bytes held one per char: U+FF21 sorts before U+1F600, unlike in UTF-16.
        String wide = utf8Bytes("\uFF21-2026-01-01.log");
        String emoji = utf8Bytes("\uD83D\uDE00-2026-01-01.log");
        add(emoji, wide, "b-2026-01-01.log", "B-2026-01-01.log");

        sweep(true);

        assertEquals(List.of("B", "b", "\u00EF", "\u00F0"),
                new String(out.toByteArray(), StandardCharsets.UTF_8).lines().limit(4)
                        .map(line -> line.substring(7, 8)).toList());
    }

    private static String utf8Bytes(String s) {
        return new String(s.getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
    }

    @Test
    void invalidRuleReportsItsLineAndChangesNothing() throws IOException {
        for (String bad : List.of("log 1 delete", ". 1 delete", ".log -1 delete", ".log +1 delete",
                ".log 36501 delete", ".log 99999999999 delete", ".log 1 remove", ".log 1",
                ".log 1 delete x", ".log\t1\tdelete", " # indented")) {
            store.config = "# header\n\n.log 0 delete\n" + bad + "\nalso bad\n";
            add("a-2026-01-01.log");
            err.reset();

            assertEquals(2, sweep(false), bad);
            assertTrue(err.toString().startsWith("retention.conf:4: "), bad);
            assertEquals("", output());
            assertEquals(1, store.files.size());
        }
    }

    @Test
    void missingConfigExitsWithStatus3() throws IOException {
        store.config = null;

        assertEquals(3, sweep(false));
        assertEquals("", output());
    }
}
