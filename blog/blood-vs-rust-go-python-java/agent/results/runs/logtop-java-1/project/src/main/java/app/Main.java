package app;

import java.io.BufferedOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

public final class Main {
    static final int EXIT_OUTPUT = 1;
    static final int EXIT_UNREADABLE = 3;
    static final int EXIT_USAGE = 64;

    public static void main(String[] args) {
        System.exit(run(args, new BufferedOutputStream(new FileOutputStream(FileDescriptor.out))));
    }

    static int run(String[] args, OutputStream out) {
        if (args.length != 1) {
            System.err.println("usage: run.sh FILE");
            return EXIT_USAGE;
        }
        Summary summary = new Summary();
        try (InputStream in = new FileInputStream(args[0])) {
            summary.read(in);
        } catch (IOException e) {
            System.err.println("logtop: cannot read " + args[0] + ": " + e.getMessage());
            return EXIT_UNREADABLE;
        }
        try {
            summary.write(out);
        } catch (IOException e) {
            System.err.println("logtop: cannot write output: " + e.getMessage());
            return EXIT_OUTPUT;
        }
        return 0;
    }
}
