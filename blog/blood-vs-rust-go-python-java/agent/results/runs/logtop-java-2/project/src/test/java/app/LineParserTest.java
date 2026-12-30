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
        byte[] b = "xx\ndur=15 path=/a status=200\nyy".getBytes(ISO_8859_1);
        assertTrue(parser.parse(b, 3, b.length - 3));
        assertEquals("/a", new String(b, parser.pathFrom(), parser.pathTo() - parser.pathFrom(), ISO_8859_1));
        assertEquals(200, parser.status());
        assertEquals(15, parser.dur());
    }

    @Test
    void quotedValuesMayHoldSpacesAndEquals() {
        String line = "path=\"/a b=c\" status=\"404\" dur=\"7\" note=\"\"";
        assertTrue(parse(line));
        assertEquals("/a b=c", line.substring(parser.pathFrom(), parser.pathTo()));
        assertEquals(404, parser.status());
        assertEquals(7, parser.dur());
    }

    @Test
    void allowsOtherKeysEmptyBareValuesAndAnyBytes() {
        assertTrue(parse("x_1= path=\u00ff\t\r status=100 dur=000 y=\"\u0080\""));
    }

    @Test
    void rejectsBadSyntax() {
        String ok = "path=/a status=200 dur=1";
        assertBad(" " + ok, ok + " ", ok.replace(" dur", "  dur"), ok + " x", ok + " =1", ok + " X=1",
                ok + " a-b=1", ok + " x=a=b", ok + " x=a\"b", ok + " x=\"a", ok + " x=\"a\"b",
                ok + " x=\"a\"\"", " ", "");
    }

    @Test
    void requiresAllThreeKeys() {
        assertBad("status=200 dur=1", "path=/a dur=1", "path=/a status=200", "path= status=200 dur=1",
                "path=\"\" status=200 dur=1");
    }

    @Test
    void checksStatusRange() {
        assertTrue(parse("path=/ status=599 dur=1"));
        for (String status : new String[] {"099", "600", "20", "0200", "2x0", "+20", ""}) {
            assertBad("path=/ status=" + status + " dur=1");
        }
    }

    @Test
    void checksDurDigits() {
        assertTrue(parse("path=/ status=200 dur=999999999999999999"));
        assertEquals(999999999999999999L, parser.dur());
        for (String dur : new String[] {"", "1000000000000000000", "-1", "+1", "1.5"}) {
            assertBad("path=/ status=200 dur=" + dur);
        }
    }

    @Test
    void rejectsRepeatedKeysEvenAmongMany() {
        assertBad("path=/ status=200 dur=1 dur=1", "a=1 a=2 path=/ status=200 dur=1");
        StringBuilder line = new StringBuilder("path=/ status=200 dur=1");
        for (int i = 0; i < 40; i++) {
            line.append(" k").append(i).append("=v");
        }
        assertTrue(parse(line.toString()));
        for (String repeated : new String[] {" path=/", " k0=v", " k13=v", " k39=v"}) {
            assertBad(line + repeated);
        }
    }
}
