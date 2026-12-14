package club.blockbet.plugin;

import java.text.NumberFormat;
import java.util.Locale;

public final class Fmt {
    private Fmt() {}
    public static String coins(long n) { return NumberFormat.getIntegerInstance(Locale.US).format(n); }

    /** 1.2K, 3.4M, 5.6B */
    public static String compact(long n) {
        long a = Math.abs(n);
        String s;
        if (a >= 1_000_000_000L) s = trim(a / 1e9) + "B";
        else if (a >= 1_000_000L) s = trim(a / 1e6) + "M";
        else if (a >= 10_000L) s = trim(a / 1e3) + "K";
        else s = coins(a);
        return (n < 0 ? "-" : "") + s;
    }

    public static String mult(double m) { return String.format(Locale.US, "%.2fx", m); }

    private static String trim(double v) {
        String s = String.format(Locale.US, v >= 100 ? "%.0f" : "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }
}
