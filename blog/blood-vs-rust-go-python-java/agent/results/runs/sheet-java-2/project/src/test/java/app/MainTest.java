package app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MainTest {
    private record Run(int status, String out, String err) {}

    private static Run run(String input) throws IOException {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int status = Main.run(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out),
                new PrintStream(err));
        return new Run(status, out.toString(), err.toString());
    }

    private static void assertValue(String expected, String expression) throws IOException {
        assertEquals("A1 = " + expected + "\n", run("A1 = " + expression).out(), expression);
    }

    @Test
    void arithmetic() throws IOException {
        assertValue("7", "1+2*3");
        assertValue("-4", "1 - 2 - 3");
        assertValue("2", "20 / 5 / 2");
        assertValue("-3", "-7 / 2");
        assertValue("-6", "2 * -3");
        assertValue("3", "--3");
        assertValue("9", "\t( 1 + 2 ) * 3 ");
        assertValue("10", "SUM (1, 2, 3, 4)");
        assertValue("-2", "MIN(3, -2, MAX(1))");
        assertValue("8", "MAX(SUM(1, 2) * 2, 8)");
    }

    @Test
    void invalidExpressions() throws IOException {
        for (String bad : new String[] {
            "", "+1", "1 +", "1 2", "(1", "1)", "(1, 2)", "SUM()", "SUM(1,)", "sum(1)", "SUM 1",
            "AVG(1)", "A0", "A01", "ABCD1", "A1000000", "A 1", "1 = 1", "1\r",
            "9223372036854775808", "-9223372036854775808"
        }) {
            assertValue("#PARSE", bad);
        }
    }

    @Test
    void overflowAndDivisionByZero() throws IOException {
        String min = "(-9223372036854775807 - 1)";
        assertValue("-9223372036854775808", min);
        assertValue("#OVERFLOW", "-" + min);
        assertValue("#OVERFLOW", min + " / -1");
        assertValue("#OVERFLOW", min + " * -1");
        assertValue("#OVERFLOW", "SUM(9223372036854775807, 1, -1)");
        assertValue("#OVERFLOW", "SUM(9223372036854775807, 1, 1/0)");
        assertValue("#DIV0", "1/0 + (9223372036854775807 + 1)");
    }

    @Test
    void referencesAndErrorPriority() throws IOException {
        Run run = run("""
                A1 = B1 + 1
                B1 = 2
                C1 = Z9 + 1/0
                D1 = 1/0 + Z9
                E1 = E1
                F1 = 1/0 + E1
                G1 = )
                H1 = G1 + Z9
                I1 = Z9 + I1
                J1 = K1 +
                K1 = J1
                """);
        assertEquals("""
                A1 = 3
                B1 = 2
                C1 = #REF
                D1 = #DIV0
                E1 = #CYCLE
                F1 = #CYCLE
                G1 = #PARSE
                H1 = #PARSE
                I1 = #CYCLE
                J1 = #PARSE
                K1 = #PARSE
                """, run.out());
        assertEquals(0, run.status());
    }

    @Test
    void sortsAndKeepsLastDefinition() throws IOException {
        assertEquals("A2 = 1\nA10 = 5\nB1 = 1\nZ1 = 1\nAA1 = 1\nAB1 = 1\n",
                run("AB1=1\nAA1=1\n\n  # note = x\nZ1=1\nB1=1\nA10=4\nA2=1\n  A10\t=\t5").out());
    }

    @Test
    void badLineIsFatal() throws IOException {
        for (String bad : new String[] {"hello", "a1 = 1", "A0 = 1", "= 1", "A1B = 1"}) {
            Run run = run("A1 = 1\n\n" + bad + "\nB1 = 2\n");
            assertEquals(2, run.status(), bad);
            assertEquals("", run.out(), bad);
            assertTrue(run.err().contains("line 3"), run.err());
        }
    }

    @Test
    void longChainsAndDeepNesting() throws IOException {
        var chain = new StringBuilder();
        for (int i = 1; i < 100_000; i++) {
            chain.append("A").append(i).append(" = A").append(i + 1).append(" + 1\n");
        }
        assertTrue(run(chain + "A100000 = 1").out().startsWith("A1 = 100000\n"));
        assertTrue(run(chain + "A100000 = A1").out().startsWith("A1 = #CYCLE\n"));
        assertValue("1", "(".repeat(100_000) + "1" + ")".repeat(100_000));
        assertValue("1", "-".repeat(100_000) + "1");
    }
}
