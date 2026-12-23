package com.stevenpg.jacksonerrors;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saves real output under captured/, which is what the article quotes. */
public final class Captured {

    private Captured() {
    }

    public static String save(String name, String text) {
        try {
            Path dir = Path.of(System.getProperty("captured.dir"));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(name + ".txt"), text.strip() + "\n");
            return text;
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** One line per throwable in the cause chain, formatted the way a stack trace prints it. */
    public static String causes(Throwable ex) {
        StringBuilder out = new StringBuilder(ex.toString());
        for (Throwable t = ex.getCause(); t != null; t = t.getCause()) {
            out.append("\nCaused by: ").append(t);
        }
        return out.toString();
    }
}
