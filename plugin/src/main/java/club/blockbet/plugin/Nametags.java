package club.blockbet.plugin;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * What other players see around a name (above heads and in the tab list), on every client version:
 *   [Gold] Skilled $10,147.81
 * The prefix is the VIP tier in its colour; the suffix is the one stat the player chose (wallet, wagered
 * or profit), formatted with commas and 2 decimals (1.25M past a million) and coloured by size.
 * Private stats and "none" show no suffix. Uses one scoreboard team per player, because team prefixes
 * and suffixes are drawn by every client from 1.8 up (the old below-name score could only show a raw number).
 */
public final class Nametags {
    private final Scoreboard sb;

    public Nametags() {
        sb = Bukkit.getScoreboardManager().getMainScoreboard();
        // the old below-name line showed a raw unit count on older clients: retire it
        Objective old = sb.getObjective("bb_stat");
        if (old != null) old.unregister();
        if (sb.getObjective(DisplaySlot.BELOW_NAME) != null && "bb_stat".equals(sb.getObjective(DisplaySlot.BELOW_NAME).getName()))
            sb.clearSlot(DisplaySlot.BELOW_NAME);
    }

    /** 12,345.67 below a million, then 1.23M / 4.56B. Never more than 11 characters. */
    public static String amount(long units) {
        BigDecimal coins = BigDecimal.valueOf(Math.abs(units)).movePointLeft(2);
        String s;
        if (coins.compareTo(BigDecimal.valueOf(1_000_000_000)) >= 0) s = coins.divide(BigDecimal.valueOf(1_000_000_000), 2, RoundingMode.DOWN).toPlainString() + "B";
        else if (coins.compareTo(BigDecimal.valueOf(1_000_000)) >= 0) s = coins.divide(BigDecimal.valueOf(1_000_000), 2, RoundingMode.DOWN).toPlainString() + "M";
        else s = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US)).format(coins);
        return (units < 0 ? "-" : "") + s;
    }

    /** Colour by size (in coins): grey < 100, white < 1K, green < 10K, aqua < 100K, purple < 1M, gold < 10M, red beyond. */
    public static NamedTextColor colour(long units) {
        long c = Math.abs(units) / Fmt.UNITS_PER_COIN;
        return c < 100 ? NamedTextColor.GRAY : c < 1_000 ? NamedTextColor.WHITE : c < 10_000 ? NamedTextColor.GREEN
                : c < 100_000 ? NamedTextColor.AQUA : c < 1_000_000 ? NamedTextColor.LIGHT_PURPLE : c < 10_000_000 ? NamedTextColor.GOLD : NamedTextColor.RED;
    }

    public static NamedTextColor tierColour(String tier) {
        return switch (tier) {
            case "Silver" -> NamedTextColor.GRAY;
            case "Gold" -> NamedTextColor.YELLOW;
            case "Platinum" -> NamedTextColor.AQUA;
            case "Diamond" -> NamedTextColor.LIGHT_PURPLE;
            default -> NamedTextColor.GOLD;          // Bronze
        };
    }

    private Team team(Player p) {
        String name = "bb" + p.getUniqueId().toString().replace("-", "").substring(0, 14);
        Team t = sb.getTeam(name);
        if (t == null) t = sb.registerNewTeam(name);
        if (!t.hasEntry(p.getName())) t.addEntry(p.getName());
        return t;
    }

    /** Staff ranks replace the VIP tier, in colours no tier uses: Admin dark red, Dealer dark green. */
    public static Component rankTag(String rank) {
        return switch (rank) {
            case "admin" -> Component.text("[Admin] ", NamedTextColor.DARK_RED).decoration(TextDecoration.BOLD, true);
            case "dealer" -> Component.text("[Dealer] ", NamedTextColor.DARK_GREEN).decoration(TextDecoration.BOLD, true);
            default -> null;
        };
    }

    public void update(Player p, JsonObject me) { update(p, me, null); }

    public void update(Player p, JsonObject me, String rank) {
        Team t = team(p);
        String tier = me.has("tier") ? me.get("tier").getAsString() : "Bronze";
        Component staff = rank == null ? null : rankTag(rank);
        t.prefix(staff != null ? staff.append(Component.text("", NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false)) : Component.text("[" + tier + "] ", tierColour(tier)));
        JsonObject s = me.getAsJsonObject("settings");
        String stat = s.get("showStat").getAsString();
        Component suffix = switch (stat) {
            case "wallet" -> s.get("privateWallet").getAsBoolean() ? null : stat("$", me.get("balance").getAsLong(), false);
            case "wagered" -> s.get("privateWagered").getAsBoolean() ? null : stat("W ", me.get("wagered").getAsLong(), false);
            case "profit" -> s.get("privateProfit").getAsBoolean() ? null : stat("", me.get("profit").getAsLong(), true);
            default -> null;
        };
        t.suffix(suffix == null ? Component.empty() : suffix);
    }

    private static Component stat(String label, long units, boolean signed) {
        NamedTextColor c = signed ? (units >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED) : colour(units);
        String n = (signed && units > 0 ? "+" : "") + amount(units);
        Component value = Component.text(n, c);
        if (!signed && Math.abs(units) / Fmt.UNITS_PER_COIN >= 10_000_000) value = value.decorate(TextDecoration.BOLD);
        return Component.text(" " + label, NamedTextColor.DARK_GRAY).append(value);
    }

    public void clear(Player p) {
        String name = "bb" + p.getUniqueId().toString().replace("-", "").substring(0, 14);
        Team t = sb.getTeam(name);
        if (t != null) t.unregister();
    }
}
