package app;

/**
 * Validates one log line in place. The result is exposed as index ranges and numbers that
 * refer to the caller's buffer; nothing is copied. An instance is reused from line to line.
 */
final class LineParser {
    private byte[] buf;

    // Results, meaningful only after parse() has returned true.
    private int pathStart;
    private int pathEnd;
    private int status;
    private long dur;

    // Open-addressed set of the current line's keys, stored as ranges into buf. A slot is
    // occupied only if its stamp equals the current line number, so it never needs clearing.
    private int[] keyStart = new int[32];
    private int[] keyEnd = new int[32];
    private long[] stamp = new long[32];
    private long line;
    private int keys;

    /** Path is buf[pathStart(), pathEnd()), without quotes. */
    int pathStart() {
        return pathStart;
    }

    int pathEnd() {
        return pathEnd;
    }

    int status() {
        return status;
    }

    long dur() {
        return dur;
    }

    /** Parses buf[from, to), which excludes the newline. Returns false for a bad line. */
    boolean parse(byte[] buf, int from, int to) {
        this.buf = buf;
        line++;
        keys = 0;
        boolean hasPath = false;
        boolean hasStatus = false;
        boolean hasDur = false;

        int i = from;
        while (true) {
            int k = i;
            while (i < to && isKeyByte(buf[i])) {
                i++;
            }
            if (i == k || i == to || buf[i] != '=' || !addKey(k, i)) {
                return false;
            }
            int keyLimit = i++;

            int v;
            int vEnd;
            if (i < to && buf[i] == '"') {
                v = ++i;
                while (i < to && buf[i] != '"') {
                    i++;
                }
                if (i == to) {
                    return false;
                }
                vEnd = i++;
            } else {
                v = i;
                while (i < to && buf[i] != ' ' && buf[i] != '"' && buf[i] != '=') {
                    i++;
                }
                vEnd = i;
            }

            if (is(k, keyLimit, "path")) {
                if (v == vEnd) {
                    return false;
                }
                pathStart = v;
                pathEnd = vEnd;
                hasPath = true;
            } else if (is(k, keyLimit, "status")) {
                long n = vEnd - v == 3 ? number(v, vEnd) : -1;
                if (n < 100 || n > 599) {
                    return false;
                }
                status = (int) n;
                hasStatus = true;
            } else if (is(k, keyLimit, "dur")) {
                long n = vEnd - v <= 18 ? number(v, vEnd) : -1;
                if (n < 0) {
                    return false;
                }
                dur = n;
                hasDur = true;
            }

            if (i == to) {
                return hasPath && hasStatus && hasDur;
            }
            // Exactly one space, then another pair (an empty key is rejected above).
            if (buf[i++] != ' ') {
                return false;
            }
        }
    }

    private static boolean isKeyByte(byte b) {
        return (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '_';
    }

    private boolean is(int from, int to, String name) {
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

    /** The value of a non-empty run of digits, or -1. The caller limits it to 18 bytes. */
    private long number(int from, int to) {
        if (from == to) {
            return -1;
        }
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

    /** Records a key; returns false if this line already has it. */
    private boolean addKey(int from, int to) {
        if (2 * (keys + 1) > stamp.length) {
            grow();
        }
        int mask = stamp.length - 1;
        int slot = hash(from, to) & mask;
        while (stamp[slot] == line) {
            if (java.util.Arrays.equals(buf, keyStart[slot], keyEnd[slot], buf, from, to)) {
                return false;
            }
            slot = (slot + 1) & mask;
        }
        stamp[slot] = line;
        keyStart[slot] = from;
        keyEnd[slot] = to;
        keys++;
        return true;
    }

    private void grow() {
        int[] oldStart = keyStart;
        int[] oldEnd = keyEnd;
        long[] oldStamp = stamp;
        keyStart = new int[oldStamp.length * 2];
        keyEnd = new int[oldStamp.length * 2];
        stamp = new long[oldStamp.length * 2];
        keys = 0;
        for (int i = 0; i < oldStamp.length; i++) {
            if (oldStamp[i] == line) {
                addKey(oldStart[i], oldEnd[i]);
            }
        }
    }

    private int hash(int from, int to) {
        int h = 0;
        for (int i = from; i < to; i++) {
            h = 31 * h + buf[i];
        }
        return h ^ (h >>> 16);
    }
}
