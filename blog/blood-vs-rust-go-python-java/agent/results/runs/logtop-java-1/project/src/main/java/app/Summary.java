package app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Streams a log through one reused buffer and accumulates statistics per path. */
final class Summary {
    private static final int TOP = 5;

    /**
     * A path as a byte range. The table's own keys hold private copies; the single probe key
     * is repointed into the read buffer, so looking up a known path copies nothing.
     */
    private static final class Path implements Comparable<Path> {
        byte[] bytes;
        int from;
        int to;

        Path set(byte[] bytes, int from, int to) {
            this.bytes = bytes;
            this.from = from;
            this.to = to;
            return this;
        }

        @Override
        public int hashCode() {
            int h = 0;
            for (int i = from; i < to; i++) {
                h = 31 * h + bytes[i];
            }
            return h;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Path p && Arrays.equals(bytes, from, to, p.bytes, p.from, p.to);
        }

        /** Unsigned byte order. */
        @Override
        public int compareTo(Path p) {
            return Arrays.compareUnsigned(bytes, from, to, p.bytes, p.from, p.to);
        }
    }

    private static final class Stats {
        long count;
        long errors;
        long total;
        long max;
    }

    private final LineParser parser = new LineParser();
    private final Map<Path, Stats> paths = new HashMap<>();
    private final Path probe = new Path();
    private long lines;
    private long bad;

    void read(InputStream in) throws IOException {
        read(in, 1 << 16);
    }

    void read(InputStream in, int bufferSize) throws IOException {
        byte[] buf = new byte[bufferSize];
        int length = 0; // bytes held in buf; they start at the beginning of a line
        int n;
        while ((n = in.read(buf, length, buf.length - length)) >= 0) {
            int start = 0;
            int end = length + n;
            // The first `length` bytes are already known to hold no newline.
            for (int i = length; i < end; i++) {
                if (buf[i] == '\n') {
                    line(buf, start, i);
                    start = i + 1;
                }
            }
            length = end - start;
            System.arraycopy(buf, start, buf, 0, length);
            if (length == buf.length) { // one line fills the buffer
                buf = Arrays.copyOf(buf, Math.multiplyExact(buf.length, 2));
            }
        }
        line(buf, 0, length); // last line without a newline
    }

    private void line(byte[] buf, int from, int to) {
        if (from == to) {
            return;
        }
        lines++;
        if (!parser.parse(buf, from, to)) {
            bad++;
            return;
        }
        Stats s = paths.get(probe.set(buf, parser.pathStart(), parser.pathEnd()));
        if (s == null) {
            byte[] copy = Arrays.copyOfRange(buf, parser.pathStart(), parser.pathEnd());
            s = new Stats();
            paths.put(new Path().set(copy, 0, copy.length), s);
        }
        s.count++;
        if (parser.status() >= 500) {
            s.errors++;
        }
        s.total += parser.dur();
        s.max = Math.max(s.max, parser.dur());
    }

    void write(OutputStream out) throws IOException {
        Comparator<Map.Entry<Path, Stats>> order =
                Comparator.<Map.Entry<Path, Stats>>comparingLong(e -> e.getValue().total)
                        .reversed()
                        .thenComparing(Map.Entry::getKey);
        List<Map.Entry<Path, Stats>> entries = new ArrayList<>(paths.entrySet());
        entries.sort(order);
        for (Map.Entry<Path, Stats> e : entries.subList(0, Math.min(TOP, entries.size()))) {
            Stats s = e.getValue();
            out.write(e.getKey().bytes);
            ascii(out, " count=" + s.count + " errors=" + s.errors
                    + " total=" + s.total + " max=" + s.max + "\n");
        }
        ascii(out, "lines=" + lines + " bad=" + bad + "\n");
        out.flush();
    }

    private static void ascii(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.US_ASCII));
    }
}
