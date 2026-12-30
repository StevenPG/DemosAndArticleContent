package app;

import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;

public final class Main {
    public static void main(String[] args) {
        // Names are byte strings (one char per byte), so ISO-8859-1 writes the original bytes.
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), false,
                StandardCharsets.ISO_8859_1);
        int status = run(args, out, System.err);
        out.flush();
        if (status == Sweeper.OK && out.checkError()) {
            status = Sweeper.IO_ERROR;
        }
        System.exit(status);
    }

    private static int run(String[] args, PrintStream out, PrintStream err) {
        boolean dryRun = args.length == 2 && args[0].equals("--dry-run");
        if (args.length != (dryRun ? 2 : 1) || args[args.length - 1].startsWith("-")) {
            err.println("usage: run.sh [--dry-run] DIR");
            return Sweeper.USAGE;
        }
        String arg = args[args.length - 1];
        try {
            // Path.of("") would silently mean the current directory.
            Path dir = arg.isEmpty() ? null : Path.of(arg);
            if (dir == null || Files.notExists(dir) || (Files.exists(dir) && !Files.isDirectory(dir))) {
                err.println("no such directory: " + arg);
                return Sweeper.MISSING;
            }
            return new Sweeper(new DiskStore(dir), Clock.systemUTC(), out, err).sweep(dryRun);
        } catch (IOException | RuntimeException e) {
            err.println("error: " + e);
            return Sweeper.IO_ERROR;
        }
    }
}
