package club.blockbet.plugin;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * The backend counts money in units of 1/100 of a coin (1 coin = $1), so every amount can have
 * 2 decimals and stays exact. This turns units into the coins players see and back.
 */
public final class Fmt {
    private Fmt() {}
    public static final long UNITS_PER_COIN = 100;

    /** Units from the backend as coins with 2 decimals: 2000 -> "20.00", 123456 -> "1,234.56". */
    public static String coins(long units) {
        BigDecimal c = BigDecimal.valueOf(units).divide(BigDecimal.valueOf(UNITS_PER_COIN), 2, RoundingMode.UNNECESSARY);
        NumberFormat f = NumberFormat.getNumberInstance(Locale.US);
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return f.format(c);
    }

    /** A config amount in coins (may have decimals) as units. */
    public static long units(double coins) { return Math.round(coins * UNITS_PER_COIN); }

    /**
     * What a player typed ("12", "12.5", "12.50", "$1,200.05") as units, or -1 if it is not an
     * amount with at most 2 decimals. Never rounds: "1.234" is refused rather than guessed.
     */
    public static long parseCoins(String s) {
        String t = s.trim().replace("$", "").replace(",", "").replace(" ", "");
        if (!t.matches("\\d{1,9}(\\.\\d{1,2})?")) return -1;
        return new BigDecimal(t).movePointRight(2).longValueExact();
    }

    /** 1.2K, 3.4M, 5.6B (of coins, not units) */
    public static String compact(long units) {
        long n = units / UNITS_PER_COIN;
        long a = Math.abs(n);
        String s;
        if (a >= 1_000_000_000L) s = trim(a / 1e9) + "B";
        else if (a >= 1_000_000L) s = trim(a / 1e6) + "M";
        else if (a >= 10_000L) s = trim(a / 1e3) + "K";
        else s = NumberFormat.getIntegerInstance(Locale.US).format(a);
        return (n < 0 ? "-" : "") + s;
    }

    public static String mult(double m) { return String.format(Locale.US, "%.2fx", m); }

    private static String trim(double v) {
        String s = String.format(Locale.US, v >= 100 ? "%.0f" : "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }
}
