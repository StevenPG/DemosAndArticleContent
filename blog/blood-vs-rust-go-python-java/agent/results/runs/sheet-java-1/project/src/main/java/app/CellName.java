package app;

import java.util.Comparator;

/** Rules for cell names: 1 to 3 letters A-Z, then 1 to 6 digits with no leading zero. */
final class CellName {
    /** Output order: shorter column first, then column alphabetically, then row number. */
    static final Comparator<String> ORDER = (a, b) -> {
        int columnA = columnLength(a);
        int columnB = columnLength(b);
        if (columnA != columnB) {
            return Integer.compare(columnA, columnB);
        }
        for (int i = 0; i < columnA; i++) {
            if (a.charAt(i) != b.charAt(i)) {
                return Character.compare(a.charAt(i), b.charAt(i));
            }
        }
        // Rows have no leading zeros, so a longer row is a larger number.
        return a.length() != b.length() ? Integer.compare(a.length(), b.length()) : a.compareTo(b);
    };

    private CellName() {}

    static boolean isValid(String s) {
        int letters = columnLength(s);
        int digits = s.length() - letters;
        if (letters < 1 || letters > 3 || digits < 1 || digits > 6 || s.charAt(letters) == '0') {
            return false;
        }
        for (int i = letters; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    private static int columnLength(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) >= 'A' && s.charAt(i) <= 'Z') {
            i++;
        }
        return i;
    }
}
