package app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class Main {
    public static void main(String[] args) throws IOException {
        // ISO-8859-1 maps every byte to a char, so stray non-ASCII input can never fail to decode.
        String input = new String(System.in.readAllBytes(), StandardCharsets.ISO_8859_1);
        String output;
        try {
            output = Sheet.run(input);
        } catch (Sheet.BadLineException e) {
            System.err.println(e.getMessage());
            System.exit(2);
            return;
        }
        System.out.write(output.getBytes(StandardCharsets.US_ASCII));
        System.out.flush();
    }
}
