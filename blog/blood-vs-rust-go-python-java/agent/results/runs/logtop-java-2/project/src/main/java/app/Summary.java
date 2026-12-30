package app;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Reads a log in chunks and accumulates totals per path. */
final class Summary {
    private static final int TOP = 5;
    private static final int MAX_BUFFER = Integer.MAX_VALUE - 8;

    private static final class Stats {
        long count;
        long errors;
        long total;
        long max;
    }

    private final LineParser parser = new LineParser();
    private final Map<Slice, Stats> paths = new HashMap<>();
    private long lines;
    private long bad;

    void read(InputStream in) throws IOException {
        read(in, 1 << 16);
    }

    /** The buffer grows only when a single line does not fit in it. */
    void read(InputStream in, int initialBuffer) throws IOException {
        byte[] buf = new byte[initialBuffer];
        int filled = 0;
        while (true) {
            if (filled == buf.length) {
                if (buf.length == MAX_BUFFER) {
                    throw new IOException("line too long");
                }
                buf = Arrays.copyOf(buf, (int) Math.min(2L * buf.length, MAX_BUFFER));
            }
            int n = in.read(buf, filled, buf.length - filled);
            if (n < 0) {
                break;
            }
            int lineStart = 0;
            // Bytes before 'filled' were already searched for a newline.
            for (int i = filled; i < filled + n; i++) {
                if (buf[i] == '\n') {
                    line(buf, lineStart, i);
                    lineStart = i + 1;
                }
            }
            filled += n;
            if (lineStart > 0) {
                filled -= lineStart;
                System.arraycopy(buf, lineStart, buf, 0, filled);
            }
        }
        line(buf, 0, filled);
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
        Slice path = new Slice(buf, parser.pathFrom(), parser.pathTo());
        Stats stats = paths.get(path);
        if (stats == null) {
            stats = new Stats();
            paths.put(path.copy(), stats);
        }
        long dur = parser.dur();
        stats.count++;
        if (parser.status() >= 500) {
            stats.errors++;
        }
        stats.total += dur;
        stats.max = Math.max(stats.max, dur);
    }

    void write(OutputStream out) throws IOException {
        List<Map.Entry<Slice, Stats>> entries = new ArrayList<>(paths.entrySet());
        entries.sort((a, b) -> {
            int byTotal = Long.compare(b.getValue().total, a.getValue().total);
            return byTotal != 0 ? byTotal : a.getKey().compareTo(b.getKey());
        });
        for (Map.Entry<Slice, Stats> e : entries.subList(0, Math.min(TOP, entries.size()))) {
            Stats s = e.getValue();
            out.write(e.getKey().toByteArray());
            text(out, " count=" + s.count + " errors=" + s.errors + " total=" + s.total + " max=" + s.max + "\n");
        }
        text(out, "lines=" + lines + " bad=" + bad + "\n");
        out.flush();
    }

    private static void text(OutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.US_ASCII));
    }
}
