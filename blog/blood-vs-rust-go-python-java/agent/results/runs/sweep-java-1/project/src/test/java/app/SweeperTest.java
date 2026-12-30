package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class SweeperTest {
    /** 2026-03-11T00:00:00Z */
    private static final Instant NOW = Instant.parse("2026-03-11T00:00:00Z");

    private static final class MemoryStore implements FileStore {
        final Set<String> files = new TreeSet<>();
        /** Archived name to original name. */
        final Map<String, String> archive = new HashMap<>();
        final List<String> log = new ArrayList<>();

        MemoryStore(String... names) {
            files.addAll(List.of(names));
        }

        @Override
        public List<String> regularFiles() {
            // Reversed, so that the tests notice if the sweeper does not sort.
            return new ArrayList<>(files).reversed();
        }

        @Override
        public void checkArchive() {}

        @Override
        public boolean existsInArchive(String name) {
            return archive.containsKey(name);
        }

        @Override
        public void moveToArchive(String name, String archivedName) throws IOException {
            if (archive.containsKey(archivedName) || !files.remove(name)) {
                throw new IOException("cannot move " + name);
            }
            archive.put(archivedName, name);
        }

        @Override
        public void delete(String name) throws IOException {
            if (!files.remove(name)) {
                throw new IOException("cannot delete " + name);
            }
        }

        @Override
        public void appendLog(String line) {
            log.add(line);
        }
    }

    private static String sweep(MemoryStore store, String conf, boolean dryRun) throws Exception {
        return sweep(store, conf, dryRun, NOW);
    }

    private static String sweep(MemoryStore store, String conf, boolean dryRun, Instant now)
            throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new Sweeper(store, Clock.fixed(now, ZoneOffset.UTC),
                new PrintStream(bytes, true, ISO_8859_1))
                .sweep(Policy.parse(conf), dryRun);
        return bytes.toString(ISO_8859_1);
    }

    @Test
    void actsOnlyWhenAgeIsGreaterThanDays() throws Exception {
        MemoryStore store = new MemoryStore(
                "a-2026-03-01.log", "b-2026-02-28.log", "c-2027-01-01.log");
        // Ages on 2026-03-11: 10, 11 and negative.
        assertEquals("delete b-2026-02-28.log\narchived=0 deleted=1 kept=2 ignored=0\n",
                sweep(store, ".log 10 delete", false));
        assertEquals(Set.of("a-2026-03-01.log", "c-2027-01-01.log"), store.files);
    }

    @Test
    void ageCountsUtcCalendarDays() throws Exception {
        MemoryStore store = new MemoryStore("a-2026-03-10.log");
        assertEquals("archived=0 deleted=0 kept=1 ignored=0\n", sweep(
                store, ".log 0 delete", false, Instant.parse("2026-03-10T23:59:59Z")));
        assertEquals("delete a-2026-03-10.log\narchived=0 deleted=1 kept=0 ignored=0\n", sweep(
                store, ".log 0 delete", false, NOW));
    }

    @Test
    void archiveCollisionTakesFirstFreeName() throws Exception {
        MemoryStore store = new MemoryStore("a-2026-01-01.log");
        store.archive.put("a-2026-01-01.log", "old");
        store.archive.put("a-2026-01-01.log.1", "older");
        sweep(store, ".log 1 archive", false);
        assertEquals("a-2026-01-01.log", store.archive.get("a-2026-01-01.log.2"));
        assertEquals("old", store.archive.get("a-2026-01-01.log"));
        assertEquals("older", store.archive.get("a-2026-01-01.log.1"));
    }

    @Test
    void dryRunPrintsTheSameAndChangesNothing() throws Exception {
        String conf = ".log 1 archive\n.tmp 1 delete\n";
        String[] names = {"a-2026-01-01.log", "b-2026-01-01.tmp"};
        MemoryStore dry = new MemoryStore(names);
        MemoryStore real = new MemoryStore(names);
        assertEquals(sweep(real, conf, false), sweep(dry, conf, true));
        assertEquals(Set.of(names), dry.files);
        assertTrue(dry.archive.isEmpty());
        assertTrue(dry.log.isEmpty());
    }

    @Test
    void processesInByteOrderAndLogsEachAction() throws Exception {
        // "\u00c3\u00a9" is the UTF-8 encoding of e-acute, which sorts after all ASCII.
        MemoryStore store = new MemoryStore(
                "\u00c3\u00a9-2026-01-01.log", "b-2026-01-01.log", "B-2026-01-01.tmp");
        assertEquals("""
                delete B-2026-01-01.tmp
                archive b-2026-01-01.log
                archive \u00c3\u00a9-2026-01-01.log
                archived=2 deleted=1 kept=0 ignored=0
                """, sweep(store, ".log 1 archive\n.tmp 1 delete", false));
        long seconds = NOW.getEpochSecond();
        assertEquals(List.of(
                seconds + " delete B-2026-01-01.tmp\n",
                seconds + " archive b-2026-01-01.log\n",
                seconds + " archive \u00c3\u00a9-2026-01-01.log\n"), store.log);
    }

    @Test
    void ignoresUndatedAndUnmatchedFilesAndSkipsItsOwn() throws Exception {
        MemoryStore store = new MemoryStore(
                "retention.conf", "sweep.log", "notes.log", "-2026-01-01.log",
                "a-2026-02-30.log", "a-2026-01-01.log.bak", "a-2026-01-01.gz",
                "a-2026-01-01x.log");
        assertEquals("archived=0 deleted=0 kept=0 ignored=6\n",
                sweep(store, ".log 0 delete\n.tar.gz 0 delete", false));
    }

    @Test
    void firstMatchingRuleApplies() throws Exception {
        MemoryStore store = new MemoryStore("a-2026-01-01.tar.gz");
        assertEquals("archived=0 deleted=0 kept=1 ignored=0\n",
                sweep(store, ".gz 0 delete\n.tar.gz 36500 delete\n.tar.gz 0 delete", false));
    }

    @Test
    void acceptsCommentsBlankLinesAndRepeatedSpaces() throws Exception {
        Policy policy = Policy.parse("# c\n\n   \n.log   007  delete\r\n.tar.gz 36500 archive\n");
        assertEquals(List.of(
                new Policy.Rule(".log", 7, Policy.Action.DELETE),
                new Policy.Rule(".tar.gz", 36500, Policy.Action.ARCHIVE)), policy.rules());
    }

    @Test
    void reportsTheFirstInvalidLine() {
        for (String bad : List.of(
                "log 1 delete", ". 1 delete", ".a -1 delete", ".a +1 delete", ".a 36501 delete",
                ".a 99999999999 delete", ".a 1.5 delete", ".a 1 remove", ".a 1", ".a 1 delete x",
                ".a\t1\tdelete", " # not a comment")) {
            Exception e = assertThrows(Policy.InvalidRuleException.class,
                    () -> Policy.parse("# ok\n.log 1 delete\n" + bad + "\nalso bad"), bad);
            assertTrue(e.getMessage().startsWith("retention.conf:3: "), e.getMessage());
        }
    }
}
