package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LineParserTest {
    private final LineParser parser = new LineParser();

    private boolean parse(String line) {
        byte[] b = line.getBytes(ISO_8859_1);
        return parser.parse(b, 0, b.length);
    }

    private void assertBad(String... lines) {
        for (String line : lines) {
            assertFalse(parse(line), line);
        }
    }

    @Test
    void givesFieldsAsRangesIntoTheBuffer() {
        byte[] b = "xx\ndur=15 path=/a status=503\nyy".getBytes(ISO_8859_1);
        assertTrue(parser.parse(b, 3, b.length - 3));
        assertEquals("/a", new String(b, parser.pathStart(),
                parser.pathEnd() - parser.pathStart(), ISO_8859_1));
        assertEquals(503, parser.status());
        assertEquals(15, parser.dur());
    }

    @Test
    void acceptsQuotedValuesAndExtraKeys() {
        String line = "msg=\"a = b\" path=\"/x y\" status=\"200\" e= q=\"\" dur=\"0\" a_1=\u00ff";
        assertTrue(parse(line));
        assertEquals(line.indexOf("/x y"), parser.pathStart());
        assertEquals(line.indexOf("/x y") + 4, parser.pathEnd());
    }

    @Test
    void rejectsBadSpacing() {
        String ok = "path=/a status=200 dur=1";
        assertBad(" " + ok, ok + " ", "path=/a  status=200 dur=1",
                "path=/a\tstatus=200 dur=1", " ");
    }

    @Test
    void rejectsBadKeysAndValues() {
        String ok = "path=/a status=200 dur=1 ";
        assertBad(ok + "K=1", ok + "a-b=1", ok + "=1", ok + "k", ok + "k=a=b", ok + "k=a\"",
                ok + "k=\"a", ok + "k=\"a\"b", ok + "k=\"a\"b=1", ok + "k=\"a\\\"b\"");
    }

    @Test
    void rejectsDuplicateKeysEvenAmongMany() {
        assertBad("path=/a path=/a status=200 dur=1", "path=/a status=200 dur=1 x=1 x=2");
        StringBuilder many = new StringBuilder("path=/a status=200 dur=1");
        for (int i = 0; i < 1000; i++) {
            many.append(" k").append(i).append('=');
        }
        assertTrue(parse(many.toString()));
        assertBad(many + " k0=", many + " k999=", many + " path=/b");
        assertTrue(parse(many.toString()));
    }

    @Test
    void requiresAllThreeKeys() {
        assertBad("status=200 dur=1", "path=/a dur=1", "path=/a status=200",
                "path= status=200 dur=1", "path=\"\" status=200 dur=1");
    }

    @Test
    void checksStatusRange() {
        assertTrue(parse("path=/a status=100 dur=1"));
        assertTrue(parse("path=/a status=599 dur=1"));
        for (String s : new String[] {"099", "600", "20", "0200", "2x0", "-20", ""}) {
            assertBad("path=/a status=" + s + " dur=1");
        }
    }

    @Test
    void checksDuration() {
        assertTrue(parse("path=/a status=200 dur=999999999999999999"));
        assertEquals(999999999999999999L, parser.dur());
        for (String d : new String[] {"", "-1", "+1", "1.5", "1000000000000000000", "1\r"}) {
            assertBad("path=/a status=200 dur=" + d);
        }
    }
}
