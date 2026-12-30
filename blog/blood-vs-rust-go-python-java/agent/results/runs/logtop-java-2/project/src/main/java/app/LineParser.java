package app;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Parses one log line in place. A parser is reused from line to line; after {@link #parse} returns true
 * the accessors describe that line, with the path given as an index range into the caller's buffer.
 */
final class LineParser {
    /** Up to this many keys, duplicates are found by comparing pairs; beyond it, with a hash set. */
    private static final int LINEAR_KEYS = 16;

    private final int[] keyFrom = new int[LINEAR_KEYS];
    private final int[] keyTo = new int[LINEAR_KEYS];
    private int keyCount;
    private Set<Slice> manyKeys;

    private int pathFrom;
    private int pathTo;
    private int status;
    private long dur;

    int pathFrom() {
        return pathFrom;
    }

    int pathTo() {
        return pathTo;
    }

    int status() {
        return status;
    }

    long dur() {
        return dur;
    }

    /** Parses buf[from, to), which excludes the newline. Returns false for a bad line. */
    boolean parse(byte[] buf, int from, int to) {
        keyCount = 0;
        manyKeys = null;
        pathFrom = -1;
        status = -1;
        dur = -1;

        int i = from;
        while (true) {
            int keyStart = i;
            while (i < to && isKeyByte(buf[i])) {
                i++;
            }
            int keyEnd = i;
            if (keyEnd == keyStart || i == to || buf[i] != '=' || !addKey(buf, keyStart, keyEnd)) {
                return false;
            }
            i++;

            int valueStart;
            int valueEnd;
            if (i < to && buf[i] == '"') {
                valueStart = ++i;
                while (i < to && buf[i] != '"') {
                    i++;
                }
                if (i == to) {
                    return false;
                }
                valueEnd = i++;
            } else {
                valueStart = i;
                while (i < to && buf[i] != ' ' && buf[i] != '"' && buf[i] != '=') {
                    i++;
                }
                valueEnd = i;
            }

            if (!take(buf, keyStart, keyEnd, valueStart, valueEnd)) {
                return false;
            }
            if (i == to) {
                return pathFrom >= 0 && status >= 0 && dur >= 0;
            }
            if (buf[i] != ' ') {
                return false;
            }
            i++;
        }
    }

    private static boolean isKeyByte(byte b) {
        return (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '_';
    }

    /** Records a key; returns false if the line already had it. */
    private boolean addKey(byte[] buf, int from, int to) {
        if (manyKeys != null) {
            return manyKeys.add(new Slice(buf, from, to));
        }
        for (int k = 0; k < keyCount; k++) {
            if (Arrays.equals(buf, keyFrom[k], keyTo[k], buf, from, to)) {
                return false;
            }
        }
        if (keyCount < LINEAR_KEYS) {
            keyFrom[keyCount] = from;
            keyTo[keyCount] = to;
            keyCount++;
            return true;
        }
        manyKeys = new HashSet<>();
        for (int k = 0; k < keyCount; k++) {
            manyKeys.add(new Slice(buf, keyFrom[k], keyTo[k]));
        }
        return manyKeys.add(new Slice(buf, from, to));
    }

    /** Validates and stores the value of a required key; other keys are ignored. */
    private boolean take(byte[] buf, int keyStart, int keyEnd, int from, int to) {
        if (is(buf, keyStart, keyEnd, "path")) {
            pathFrom = from;
            pathTo = to;
            return to > from;
        }
        if (is(buf, keyStart, keyEnd, "status")) {
            long n = to - from == 3 ? number(buf, from, to) : -1;
            status = (int) n;
            return n >= 100 && n <= 599;
        }
        if (is(buf, keyStart, keyEnd, "dur")) {
            dur = to > from && to - from <= 18 ? number(buf, from, to) : -1;
            return dur >= 0;
        }
        return true;
    }

    private static boolean is(byte[] buf, int from, int to, String name) {
        if (to - from != name.length()) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (buf[from + i] != name.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** The value of at most 18 decimal digits, or -1 if any byte is not a digit. */
    private static long number(byte[] buf, int from, int to) {
        long n = 0;
        for (int i = from; i < to; i++) {
            int digit = buf[i] - '0';
            if (digit < 0 || digit > 9) {
                return -1;
            }
            n = n * 10 + digit;
        }
        return n;
    }
}
