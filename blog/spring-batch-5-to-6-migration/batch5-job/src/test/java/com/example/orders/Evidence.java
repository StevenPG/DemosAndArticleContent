package com.example.orders;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Writes what a test measured to build/evidence.txt, so the README and the article quote real output. */
final class Evidence {

    static synchronized void record(String what, Object measured) {
        String line = what + " => " + measured + "\n";
        System.out.print(line);
        try {
            Files.writeString(Path.of(System.getProperty("evidence.file")), line, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Evidence() {
    }
}
