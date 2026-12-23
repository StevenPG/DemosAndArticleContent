package com.stevenpg.jacksonerrors;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Runs the real javac on a file from snippets/, with this module's own classpath. */
public final class Javac {

    public record Result(int exitCode, String output) {
    }

    private Javac() {
    }

    public static Result broken(String file, String... options) throws Exception {
        return compile("broken", file, options);
    }

    public static Result fixed(String file, String... options) throws Exception {
        return compile("fixed", file, options);
    }

    private static Result compile(String folder, String file, String... options) throws IOException, InterruptedException {
        Path sources = Path.of(System.getProperty("snippets.dir"), folder);
        Path classes = Files.createTempDirectory("snippets");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "javac").toString(),
                "-proc:none", "-parameters", "-d", classes.toString(),
                "-cp", System.getProperty("java.class.path")));
        command.addAll(List.of(options));
        command.add(file);
        Process process = new ProcessBuilder(command)
                .directory(sources.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(process.waitFor(), output);
    }
}
