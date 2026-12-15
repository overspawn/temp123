package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

/** Dice table: the roll slides along a 0-100 bar; green is the winning side. */
public final class DiceStation extends InstantStation {
    public DiceStation(BlockBet plugin, String id, Location origin, BlockFace facing) { super(plugin, id, "dice", "Dice", "Dice table", origin, facing); }

    @Override protected List<BetMenu.Option> options() {
        return List.of(
                new BetMenu.Option("under:50", Material.LIGHT_BLUE_WOOL, Theme.ACCENT, "Under 50  (1.92x)"),
                new BetMenu.Option("over:50", Material.ORANGE_WOOL, Theme.GOLD, "Over 50  (1.92x)"),
                new BetMenu.Option("under:25", Material.BLUE_WOOL, Theme.ACCENT, "Under 25  (3.84x)"),
                new BetMenu.Option("over:75", Material.RED_WOOL, Theme.LOSS, "Over 75  (3.84x)"),
                new BetMenu.Option("under:10", Material.PURPLE_WOOL, Theme.ACCENT, "Under 10  (9.60x)"),
                new BetMenu.Option("over:90", Material.MAGENTA_WOOL, Theme.LOSS, "Over 90  (9.60x)"));
    }
    @Override protected JsonObject body(String choice) {
        String[] c = choice.split(":");
        JsonObject b = new JsonObject(); b.addProperty("side", c[0]); b.addProperty("target", Integer.parseInt(c[1])); return b;
    }
    @Override protected long playMs() { return 1800; }

    @Override protected void draw(Play p, long t) {
        header("DICE", p);
        int x0 = 24, x1 = 360, y = 120;
        if (p == null) {
            screen.fill(x0, y, x1 - x0, 16, Screen.GRID);
            screen.textCentered("roll under or over", 192, 60, 2, Screen.WHITE);
            screen.textCentered("click the emerald to play", 192, 200, 1, Screen.MUTED);
            return;
        }
        double target = p.r.get("target").getAsDouble(), roll = p.r.get("roll").getAsDouble();
        boolean under = "under".equals(p.r.get("side").getAsString());
        int tx = x0 + (int) ((x1 - x0) * target / 100);
        screen.fill(x0, y, x1 - x0, 16, Screen.RED);
        if (under) screen.fill(x0, y, tx - x0, 16, Screen.GREEN); else screen.fill(tx, y, x1 - tx, 16, Screen.GREEN);
        screen.fill(tx - 1, y - 6, 3, 28, Screen.WHITE);
        screen.text("0", x0, y + 22, 1, Screen.MUTED); screen.text("100", x1 - 18, y + 22, 1, Screen.MUTED);
        double f = Math.min(1, t / (double) playMs());
        double shown = roll * (1 - Math.pow(1 - f, 3));
        int rx = x0 + (int) ((x1 - x0) * shown / 100);
        screen.dot(rx, y + 8, 10, Screen.GOLD);
        screen.textCentered(String.format(Locale.US, "%.2f", shown), 192, 48, 4, t >= playMs() ? (p.r.get("win").getAsBoolean() ? Screen.GREEN : Screen.RED) : Screen.WHITE);
        screen.textCentered((under ? "under " : "over ") + (int) target + "  pays " + Fmt.mult(p.r.get("multiplier").getAsDouble()), 192, 170, 1, Screen.MUTED);
        if (t >= playMs()) banner(p);
    }

    @Override protected String summary(JsonObject r) {
        return String.format(Locale.US, "rolled %.2f (%s %.0f)", r.get("roll").getAsDouble(), r.get("side").getAsString(), r.get("target").getAsDouble());
    }
}
