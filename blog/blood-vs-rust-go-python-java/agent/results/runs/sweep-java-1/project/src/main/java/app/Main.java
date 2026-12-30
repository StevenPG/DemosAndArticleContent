package app;

import static java.nio.charset.StandardCharsets.ISO_8859_1;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;

public final class Main {
    private static final int OK = 0;
    private static final int IO_ERROR = 1;
    private static final int BAD_RULE = 2;
    private static final int NOT_FOUND = 3;
    private static final int USAGE = 64;

    public static void main(String[] args) {
        System.exit(run(args));
    }

    private static int run(String[] args) {
        boolean dryRun = args.length == 2 && args[0].equals("--dry-run");
        if (args.length != (dryRun ? 2 : 1) || args[args.length - 1].startsWith("-")) {
            System.err.println("usage: sweep [--dry-run] DIR");
            return USAGE;
        }
        String argument = args[args.length - 1];
        PrintStream out =
                new PrintStream(new FileOutputStream(FileDescriptor.out), true, ISO_8859_1);
        try {
            // Path.of("") would mean the current directory.
            if (argument.isEmpty()) {
                System.err.println("sweep: directory does not exist: ''");
                return NOT_FOUND;
            }
            Path dir = directory(argument);
            try {
                if (!Files.readAttributes(dir, BasicFileAttributes.class).isDirectory()) {
                    System.err.println("sweep: not a directory: " + argument);
                    return NOT_FOUND;
                }
            } catch (NoSuchFileException e) {
                System.err.println("sweep: directory does not exist: " + argument);
                return NOT_FOUND;
            }
            Policy policy;
            try {
                policy = Policy.parse(
                        new String(Files.readAllBytes(dir.resolve("retention.conf")), ISO_8859_1));
            } catch (NoSuchFileException e) {
                System.err.println("sweep: no retention.conf in " + argument);
                return NOT_FOUND;
            }
            new Sweeper(new DiskFileStore(dir), Clock.systemUTC(), out).sweep(policy, dryRun);
            if (out.checkError()) {
                System.err.println("sweep: cannot write to standard output");
                return IO_ERROR;
            }
            return OK;
        } catch (Policy.InvalidRuleException e) {
            System.err.println(e.getMessage());
            return BAD_RULE;
        } catch (IOException | RuntimeException e) {
            System.err.println("sweep: I/O error: " + e);
            return IO_ERROR;
        }
    }

    /** The DIR argument as a path, preserving non-ASCII bytes that the locale cannot decode. */
    private static Path directory(String argument) throws IOException {
        if (argument.chars().allMatch(c -> c < 128)) {
            return Path.of(argument);
        }
        String commandLine =
                new String(Files.readAllBytes(Path.of("/proc/self/cmdline")), ISO_8859_1);
        String[] words = commandLine.split("\0");
        String raw = words[words.length - 1];
        String absolute = raw.startsWith("/") ? raw : "/proc/self/cwd/" + raw;
        return Path.of(URI.create("file://" + DiskFileStore.encode(absolute)));
    }
}
