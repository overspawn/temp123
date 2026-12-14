package club.blockbet.plugin;

import java.text.NumberFormat;
import java.util.Locale;

public final class Fmt {
    private Fmt() {}
    public static String coins(long n) { return NumberFormat.getIntegerInstance(Locale.US).format(n); }
}
