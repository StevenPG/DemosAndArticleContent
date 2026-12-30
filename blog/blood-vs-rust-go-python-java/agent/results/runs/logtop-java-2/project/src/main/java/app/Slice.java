package app;

import java.util.Arrays;

/** A view of bytes[from, to). It does not copy, so it is only valid while those bytes are unchanged. */
final class Slice implements Comparable<Slice> {
    private final byte[] bytes;
    private final int from;
    private final int to;
    private final int hash;

    Slice(byte[] bytes, int from, int to) {
        this.bytes = bytes;
        this.from = from;
        this.to = to;
        int h = 1;
        for (int i = from; i < to; i++) {
            h = 31 * h + bytes[i];
        }
        this.hash = h;
    }

    /** Returns a slice that owns its bytes, for keeping after the input buffer is reused. */
    Slice copy() {
        return new Slice(Arrays.copyOfRange(bytes, from, to), 0, to - from);
    }

    byte[] toByteArray() {
        return Arrays.copyOfRange(bytes, from, to);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Slice s && Arrays.equals(bytes, from, to, s.bytes, s.from, s.to);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    /** Ascending byte order, bytes taken as unsigned. */
    @Override
    public int compareTo(Slice s) {
        return Arrays.compareUnsigned(bytes, from, to, s.bytes, s.from, s.to);
    }
}
