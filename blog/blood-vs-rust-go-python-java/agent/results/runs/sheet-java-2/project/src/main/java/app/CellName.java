package app;

import java.util.Comparator;
import java.util.regex.Pattern;

/** A cell name such as {@code AB12}, ordered by column and then by row. */
record CellName(String column, int row) implements Comparable<CellName> {
    private static final Pattern SYNTAX = Pattern.compile("([A-Z]{1,3})([1-9][0-9]{0,5})");

    private static final Comparator<CellName> ORDER =
            Comparator.<CellName>comparingInt(name -> name.column.length())
                    .thenComparing(CellName::column)
                    .thenComparingInt(CellName::row);

    /** Returns the name spelled by {@code text}, or null if it is not a valid name. */
    static CellName parse(String text) {
        var match = SYNTAX.matcher(text);
        return match.matches()
                ? new CellName(match.group(1), Integer.parseInt(match.group(2)))
                : null;
    }

    @Override
    public int compareTo(CellName other) {
        return ORDER.compare(this, other);
    }

    @Override
    public String toString() {
        return column + row;
    }
}
