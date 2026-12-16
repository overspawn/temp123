package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.game.TumbleMenu;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Slot machine: clicking it opens the tumble slots for that player (sounds are theirs alone). The screen
 * shows the last result played here: its final grid and the win, for everyone walking past.
 */
public final class SlotMachine extends Station {
    private static final byte[] COL = {Screen.BLACK, Screen.RED, Screen.BLUE, Screen.MUTED, Screen.GOLD, Screen.GREEN, Screen.LIME, Screen.YELLOW, Screen.WHITE};
    private final Screen screen;
    private JsonObject last;
    private long lastAt, lastDraw;

    public SlotMachine(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "slots", origin, facing);
        screen = new Screen(this, -1, 2, 1, 3, 2);
    }

    @Override protected void layout() {
        set(0, 0, 0, Material.EMERALD_BLOCK);
        set(-1, 0, 0, Material.POLISHED_ANDESITE); set(1, 0, 0, Material.POLISHED_ANDESITE);
        for (int x = -2; x <= 2; x++) { set(x, 0, 1, Material.POLISHED_ANDESITE); set(x, 0, 2, Material.POLISHED_ANDESITE); }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -1; x <= 1; x++) for (int y = 1; y <= 2; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 3; y++) { set(-2, y, 1, Material.QUARTZ_PILLAR); set(2, y, 1, Material.QUARTZ_PILLAR); }
        for (int x = -1; x <= 1; x++) set(x, 3, 1, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-2, 4, 1, Material.SEA_LANTERN); set(2, 4, 1, Material.SEA_LANTERN);
        seat(0, 0, -1);
    }

    @Override public void click(Player p, Block b, boolean left) {
        new TumbleMenu(plugin, p, "/table", r -> {
            last = r; lastAt = System.currentTimeMillis(); lastDraw = 0;
            if (r.get("payout").getAsLong() >= 20L * r.get("bet").getAsLong())
                world.spawnParticle(Particle.TOTEM_OF_UNDYING, loc(0, 1.5, 0.5), 30, 0.6, 0.4, 0.2, 0.25);
        }).open();
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (now - lastDraw < 2000) return;
        lastDraw = now;
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 24, Screen.NAVY);
        s.text("SLOTS", 8, 4, 2, Screen.GOLD);
        String hint = "8+ anywhere pays";
        s.text(hint, s.width - 8 - Screen.textWidth(hint, 1), 9, 1, Screen.MUTED);
        JsonArray grid = null;
        if (last != null) {
            JsonArray spins = last.getAsJsonArray("free");
            JsonObject sp = spins.isEmpty() ? last.getAsJsonObject("base") : spins.get(spins.size() - 1).getAsJsonObject();
            JsonArray frames = sp.getAsJsonArray("frames");
            grid = frames.get(frames.size() - 1).getAsJsonObject().getAsJsonArray("grid");
        }
        for (int c = 0; c < 6; c++) for (int r = 0; r < 5; r++) {
            int x = 12 + c * 34, y = 32 + r * 34;
            byte col;
            if (grid == null) col = COL[(int) ((c * 7 + r * 3 + now / 2000) % 8)];
            else { JsonElement e = grid.get(c).getAsJsonArray().get(r); col = e.isJsonObject() ? Screen.ORANGE : COL[e.getAsInt()]; }
            s.fill(x, y, 30, 30, Screen.GRID);
            s.fill(x + 3, y + 3, 24, 24, col);
        }
        if (last == null) {
            s.textCentered("click the", 300, 80, 2, Screen.WHITE);
            s.textCentered("emerald", 300, 104, 2, Screen.GREEN);
            s.textCentered("to play", 300, 128, 2, Screen.WHITE);
        } else {
            long pay = last.get("payout").getAsLong(), bet = last.get("bet").getAsLong();
            s.textCentered(last.get("_player").getAsString(), 300, 50, 1, Screen.MUTED);
            s.textCentered(Fmt.mult((double) pay / bet), 300, 80, 3, pay > 0 ? Screen.GREEN : Screen.MUTED);
            s.textCentered(Fmt.coins(pay), 300, 120, 2, Screen.GOLD);
            int fs = last.get("freeSpins").getAsInt();
            if (fs > 0) s.textCentered(fs + " free spins", 300, 150, 1, Screen.WHITE);
        }
        s.show();
    }

    @Override public void removeHolos() { screen.remove(); }
}
