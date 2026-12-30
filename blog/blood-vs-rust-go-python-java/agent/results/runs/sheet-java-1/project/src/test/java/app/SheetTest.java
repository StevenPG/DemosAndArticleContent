package app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class SheetTest {
    private static String eval(String expression) throws Sheet.BadLineException {
        String out = Sheet.run("A1 = " + expression);
        return out.substring("A1 = ".length(), out.length() - 1);
    }

    @Test
    void arithmeticAndPrecedence() throws Exception {
        assertEquals("7", eval("1 + 2 * 3"));
        assertEquals("-4", eval("1 - 2 - 3"));
        assertEquals("-3", eval("-7 / 2"));
        assertEquals("-3", eval("--3 + 2 * -3"));
        assertEquals("9", eval("\t( 1+2 )*3 "));
        assertEquals("10", eval("SUM (1, MAX(2, 7), MIN(5, 2))"));
    }

    @Test
    void invalidExpressions() throws Exception {
        for (String bad : new String[] {"", "+1", "1 +", "(1", "1)", "(1, 2)", "SUM()", "SUM(1,)",
                "sum(1)", "SUM", "A01", "A1000000", "AAAA1", "a1", "1A", "1 2", "1 = 1",
                "9223372036854775808", "-9223372036854775808"}) {
            assertEquals("#PARSE", eval(bad), bad);
        }
    }

    @Test
    void overflowAndDivisionByZero() throws Exception {
        String min = "(-9223372036854775807 - 1)";
        assertEquals("-9223372036854775808", eval(min));
        assertEquals("#OVERFLOW", eval("-" + min));
        assertEquals("#OVERFLOW", eval(min + " / -1"));
        assertEquals("#OVERFLOW", eval("9223372036854775807 * 2"));
        assertEquals("#OVERFLOW", eval("SUM(9223372036854775807, 1, -1)"));
        assertEquals("#DIV0", eval("1 / 0 + B1"));
        assertEquals("#REF", eval("B1 + 1 / 0"));
    }

    @Test
    void cyclesTakePriority() throws Exception {
        assertEquals("A1 = #CYCLE\nB1 = #CYCLE\nC1 = #CYCLE\nD1 = #PARSE\nE1 = #PARSE\n",
                Sheet.run("A1 = B1\nB1 = B1\nC1 = 1/0 + Z9 + A1\nD1 = D1 +\nE1 = D1"));
    }

    @Test
    void sortsAndKeepsLastDefinition() throws Exception {
        assertEquals("A2 = 1\nA10 = 2\nB1 = 3\nZ1 = 4\nAA1 = 5\nAB1 = 6\n",
                Sheet.run("AB1=6\nAA1=5\n# note\n \t\nZ1=4\nB1=9\nA10=2\r\nA2=1\n B1 = 3"));
    }

    @Test
    void badLineReportsItsNumber() {
        for (String bad : new String[] {"oops", "A0 = 1", "a1 = 1", "A1 B = 2", "= 2"}) {
            Exception e = assertThrows(Sheet.BadLineException.class,
                    () -> Sheet.run("# c\n\n" + bad + "\n"), bad);
            assertEquals("error: invalid input on line 3", e.getMessage());
        }
    }

    @Test
    void longChainsAndDeepNesting() throws Exception {
        StringBuilder chain = new StringBuilder("A1 = 1\n");
        for (int i = 2; i <= 100_000; i++) {
            chain.append('A').append(i).append(" = A").append(i - 1).append(" + 1\n");
        }
        assertEquals(true, Sheet.run(chain.toString()).endsWith("A100000 = 100000\n"));
        assertEquals("1", eval("(".repeat(10_000) + "1" + ")".repeat(10_000)));
        assertEquals("1", eval("-".repeat(10_000) + "1"));
    }
}
