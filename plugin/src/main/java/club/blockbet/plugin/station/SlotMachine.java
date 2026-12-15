package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.game.SlotsMenu;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;

/** Slot machine: three ore reels spin on the screen and stop one after another on the provably-fair result. */
public final class SlotMachine extends InstantStation {
    private static final byte[] COL = {Screen.BLUE, Screen.GREEN, Screen.GOLD, Screen.MUTED, Screen.RED, Screen.BLACK};
    private static final String[] NAME = {"DIAMOND", "EMERALD", "GOLD", "IRON", "REDSTONE", "COAL"};

    public SlotMachine(BlockBet plugin, String id, Location origin, BlockFace facing) { super(plugin, id, "slots", "Slots", "Slot machine", origin, facing); }

    @Override protected List<BetMenu.Option> options() { return List.of(); }
    @Override protected JsonObject body(String choice) { return new JsonObject(); }
    @Override protected long playMs() { return 2600; }

    private void reel(int i, int sym, boolean spinning) {
        int x = 24 + i * 116, y = 50;
        screen.fill(x, y, 104, 120, Screen.GRID);
        screen.fill(x + 3, y + 3, 98, 114, Screen.WHITE);
        screen.fill(x + 22, y + 18, 60, 60, COL[sym]);
        screen.fill(x + 30, y + 26, 16, 16, Screen.WHITE);          // shine
        screen.textCentered(NAME[sym], x + 52, y + 92, 1, spinning ? Screen.MUTED : Screen.BLACK);
    }

    @Override protected void draw(Play p, long t) {
        header("SLOTS", p);
        screen.fill(14, 108, 356, 4, Screen.GOLD);                     // payline behind the reels
        if (p == null) {
            for (int i = 0; i < 3; i++) reel(i, (int) ((System.currentTimeMillis() / 1500 + i * 2) % 6), false);
            screen.textCentered("3 diamonds pay 500x", 192, 190, 2, Screen.GOLD);
            screen.textCentered("click the emerald to spin", 192, 230, 1, Screen.MUTED);
            return;
        }
        JsonArray reels = p.r.getAsJsonArray("reels");
        for (int i = 0; i < 3; i++) {
            boolean spinning = t < 900 + i * 700L;
            int sym = spinning ? (int) ((t / 70 + i * 3) % 6) : SlotsMenu.index(reels.get(i).getAsString());
            reel(i, sym, spinning);
        }
        if (t >= playMs()) {
            double m = p.r.get("multiplier").getAsDouble();
            screen.textCentered(m > 0 ? Fmt.mult(m) : "no win", 192, 182, 3, m > 0 ? Screen.GREEN : Screen.MUTED);
            banner(p);
        }
    }

    @Override protected String summary(JsonObject r) {
        JsonArray x = r.getAsJsonArray("reels");
        return x.get(0).getAsString() + " " + x.get(1).getAsString() + " " + x.get(2).getAsString() + " " + Fmt.mult(r.get("multiplier").getAsDouble());
    }
}
