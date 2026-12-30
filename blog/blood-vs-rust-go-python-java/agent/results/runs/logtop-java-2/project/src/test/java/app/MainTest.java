package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MainTest {
    private static String summarise(String log, int buffer) throws IOException {
        Summary summary = new Summary();
        summary.read(new ByteArrayInputStream(log.getBytes(ISO_8859_1)), buffer);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        summary.write(out);
        return out.toString(ISO_8859_1);
    }

    @Test
    void sumsPerPathAcrossBufferBoundaries() throws IOException {
        String log = "path=/a status=500 dur=3\n\nbad\npath=/a status=499 dur=9";
        for (int buffer = 1; buffer <= 64; buffer++) {
            assertEquals("/a count=2 errors=1 total=12 max=9\nlines=3 bad=1\n", summarise(log, buffer));
        }
    }

    @Test
    void printsTopFiveByTotalThenUnsignedBytes() throws IOException {
        StringBuilder log = new StringBuilder();
        for (String path : new String[] {"\u00ff", "b", "ab", "a", "z", "y"}) {
            int dur = path.equals("z") ? 2 : 1;
            log.append("path=").append(path).append(" status=200 dur=").append(dur).append('\n');
        }
        StringBuilder expected = new StringBuilder("z count=1 errors=0 total=2 max=2\n");
        for (String path : new String[] {"a", "ab", "b", "y"}) {
            expected.append(path).append(" count=1 errors=0 total=1 max=1\n");
        }
        expected.append("lines=6 bad=0\n");
        assertEquals(expected.toString(), summarise(log.toString(), 16));
    }

    @Test
    void exitStatuses(@TempDir Path dir) throws IOException {
        Path empty = Files.createFile(dir.resolve("empty"));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(new ByteArrayOutputStream());
        assertEquals(64, Main.run(new String[] {}, out, err));
        assertEquals(64, Main.run(new String[] {"a", "b"}, out, err));
        assertEquals(3, Main.run(new String[] {dir.toString()}, out, err));
        assertEquals(3, Main.run(new String[] {dir.resolve("missing").toString()}, out, err));
        assertEquals("", out.toString(ISO_8859_1));
        assertEquals(0, Main.run(new String[] {empty.toString()}, out, err));
        assertEquals("lines=0 bad=0\n", out.toString(ISO_8859_1));
    }
}
