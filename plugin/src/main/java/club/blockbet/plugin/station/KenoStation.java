package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.game.KenoMenu;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** Keno table: pick numbers in the keno menu; the draw then plays out on the 40-number board on the screen. */
public final class KenoStation extends InstantStation {
    public KenoStation(BlockBet plugin, String id, Location origin, BlockFace facing) { super(plugin, id, "keno", "Keno", "Keno table", origin, facing); }

    @Override public void click(Player p, Block b, boolean left) { new KenoMenu(plugin, p, this).open(); }

    @Override protected List<BetMenu.Option> options() { return List.of(); }
    @Override protected JsonObject body(String choice) { return new JsonObject(); }
    @Override protected long playMs() { return 3200; }

    @Override protected void draw(Play p, long t) {
        header("KENO", p);
        Set<Integer> picks = new HashSet<>(), drawn = new HashSet<>();
        if (p != null) {
            for (JsonElement e : p.r.getAsJsonArray("picks")) picks.add(e.getAsInt());
            int shown = (int) Math.min(10, t / 300);
            int i = 0;
            for (JsonElement e : p.r.getAsJsonArray("drawn")) { if (i++ < shown) drawn.add(e.getAsInt()); }
        }
        for (int n = 1; n <= 40; n++) {
            int c = (n - 1) % 8, r = (n - 1) / 8;
            int x = 16 + c * 44, y = 30 + r * 38;
            boolean pk = picks.contains(n), dr = drawn.contains(n);
            byte bg = pk && dr ? Screen.GREEN : dr ? Screen.RED : pk ? Screen.GOLD : Screen.PANEL;
            screen.fill(x, y, 40, 34, bg);
            screen.textCentered(String.valueOf(n), x + 20, y + 10, 2, pk || dr ? Screen.BLACK : Screen.WHITE);
        }
        if (p == null) { screen.textCentered("click the emerald to pick numbers", 192, 228, 1, Screen.MUTED); return; }
        if (t >= playMs()) banner(p);
        else screen.textCentered(picks.size() + " picks  -  " + p.r.get("risk").getAsString() + " risk", 192, 228, 1, Screen.MUTED);
    }

    @Override protected String summary(JsonObject r) {
        return r.get("hits").getAsInt() + " of " + r.getAsJsonArray("picks").size() + " hit (" + Fmt.mult(r.get("multiplier").getAsDouble()) + ")";
    }
}
