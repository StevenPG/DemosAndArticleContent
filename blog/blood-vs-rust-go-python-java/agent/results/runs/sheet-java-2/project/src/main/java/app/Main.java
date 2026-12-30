package app;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

public final class Main {
    public static void main(String[] args) throws IOException {
        System.exit(run(System.in, System.out, System.err));
    }

    /** Reads a sheet, prints every cell's result and returns the exit status. */
    static int run(InputStream in, PrintStream out, PrintStream err) throws IOException {
        // ISO-8859-1 maps every byte to a character, so no input can fail to decode.
        String input = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        Sheet sheet;
        try {
            sheet = Sheet.read(input);
        } catch (Sheet.BadLineException e) {
            err.println(e.getMessage());
            return 2;
        }
        StringBuilder text = new StringBuilder();
        sheet.evaluate().forEach(
                (name, result) -> text.append(name).append(" = ").append(result).append('\n'));
        out.print(text);
        out.flush();
        return 0;
    }
}
