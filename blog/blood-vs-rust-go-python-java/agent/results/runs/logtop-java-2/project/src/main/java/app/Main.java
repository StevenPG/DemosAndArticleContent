package app;

import java.io.BufferedOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;

public final class Main {
    static final int OK = 0;
    static final int UNREADABLE = 3;
    static final int USAGE = 64;

    public static void main(String[] args) {
        System.exit(run(args, new BufferedOutputStream(System.out), System.err));
    }

    static int run(String[] args, OutputStream out, PrintStream err) {
        if (args.length != 1) {
            err.println("usage: logtop FILE");
            return USAGE;
        }
        Summary summary = new Summary();
        try (InputStream in = new FileInputStream(args[0])) {
            summary.read(in);
        } catch (IOException e) {
            err.println("logtop: cannot read " + args[0] + ": " + e.getMessage());
            return UNREADABLE;
        }
        try {
            summary.write(out);
        } catch (IOException e) {
            err.println("logtop: cannot write output: " + e.getMessage());
            return 1;
        }
        return OK;
    }
}
