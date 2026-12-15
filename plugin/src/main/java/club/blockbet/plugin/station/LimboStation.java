package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;

/** Limbo table: the multiplier races up on the screen and stops; win if it passed your target. */
public final class LimboStation extends InstantStation {
    private static final double[] TARGETS = {1.5, 2, 3, 5, 10, 100};

    public LimboStation(BlockBet plugin, String id, Location origin, BlockFace facing) { super(plugin, id, "limbo", "Limbo", "Limbo table", origin, facing); }

    @Override protected List<BetMenu.Option> options() {
        List<BetMenu.Option> o = new ArrayList<>();
        Material[] m = {Material.LIME_WOOL, Material.GREEN_WOOL, Material.YELLOW_WOOL, Material.ORANGE_WOOL, Material.RED_WOOL, Material.PURPLE_WOOL};
        for (int i = 0; i < TARGETS.length; i++)
            o.add(new BetMenu.Option(String.valueOf(TARGETS[i]), m[i], i < 2 ? Theme.WIN : i < 4 ? Theme.GOLD : Theme.LOSS,
                    "Target " + Fmt.mult(TARGETS[i]) + "  (" + String.format(java.util.Locale.US, "%.1f", 96 / TARGETS[i]) + "% chance)"));
        return o;
    }
    @Override protected JsonObject body(String choice) { JsonObject b = new JsonObject(); b.addProperty("target", Double.parseDouble(choice)); return b; }
    @Override protected long playMs() { return 1600; }

    @Override protected void draw(Play p, long t) {
        header("LIMBO", p);
        if (p == null) {
            screen.textCentered("pick a target", 192, 70, 2, Screen.WHITE);
            screen.textCentered("win if the multiplier reaches it", 192, 110, 1, Screen.MUTED);
            screen.textCentered("click the emerald to play", 192, 200, 1, Screen.MUTED);
            return;
        }
        double point = p.r.get("point").getAsDouble(), target = p.r.get("target").getAsDouble();
        double f = Math.min(1, t / (double) playMs());
        double shown = Math.floor(Math.exp(Math.log(point) * (1 - Math.pow(1 - f, 3))) * 100) / 100;
        boolean over = t >= playMs();
        byte col = !over ? Screen.WHITE : point >= target ? Screen.GREEN : Screen.RED;
        screen.textCentered(Fmt.mult(shown), 192, 70, 6, col);
        screen.textCentered("target " + Fmt.mult(target), 192, 140, 2, Screen.GOLD);
        if (over) banner(p);
    }

    @Override protected String summary(JsonObject r) { return Fmt.mult(r.get("point").getAsDouble()) + " vs target " + Fmt.mult(r.get("target").getAsDouble()); }
}
