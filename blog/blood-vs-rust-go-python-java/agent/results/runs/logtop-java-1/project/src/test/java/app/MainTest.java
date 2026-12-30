package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
    private static String summarise(String log, int bufferSize) throws IOException {
        Summary summary = new Summary();
        summary.read(new ByteArrayInputStream(log.getBytes(ISO_8859_1)), bufferSize);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        summary.write(out);
        return out.toString(ISO_8859_1);
    }

    @Test
    void aggregatesAcrossBufferBoundaries() throws IOException {
        String log = "path=/a status=200 dur=5\n\nnonsense\npath=/a status=500 dur=7\n"
                + "path=/b status=499 dur=20";
        String expected = "/b count=1 errors=0 total=20 max=20\n"
                + "/a count=2 errors=1 total=12 max=7\n"
                + "lines=4 bad=1\n";
        for (int size = 1; size <= log.length() + 1; size++) {
            assertEquals(expected, summarise(log, size), "buffer " + size);
        }
    }

    @Test
    void keepsTopFiveAndBreaksTiesByUnsignedBytes() throws IOException {
        StringBuilder log = new StringBuilder();
        for (String p : new String[] {"\u00ff", "b", "ab", "a", "\u0080", "z"}) {
            log.append("path=").append(p).append(" status=200 dur=1\n");
        }
        StringBuilder expected = new StringBuilder();
        for (String p : new String[] {"a", "ab", "b", "z", "\u0080"}) {
            expected.append(p).append(" count=1 errors=0 total=1 max=1\n");
        }
        assertEquals(expected + "lines=6 bad=0\n", summarise(log.toString(), 16));
    }

    @Test
    void emptyInput() throws IOException {
        assertEquals("lines=0 bad=0\n", summarise("", 8));
    }

    @Test
    void exitStatuses(@TempDir Path dir) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(64, Main.run(new String[0], out));
        assertEquals(64, Main.run(new String[] {"a", "b"}, out));
        assertEquals(3, Main.run(new String[] {dir.resolve("missing").toString()}, out));
        assertEquals(3, Main.run(new String[] {dir.toString()}, out));
        assertEquals(0, out.size());
        Path empty = Files.createFile(dir.resolve("empty"));
        assertEquals(0, Main.run(new String[] {empty.toString()}, out));
        assertEquals("lines=0 bad=0\n", out.toString(ISO_8859_1));
    }
}
