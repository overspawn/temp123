package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Random;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** Slots: three reels of ores, one payline. The backend decides the stops; the reels then spin to them. */
public final class SlotsMenu extends InstantMenu {
    public static final String[] SYMBOLS = {"diamond", "emerald", "gold", "iron", "redstone", "coal"};
    public static final Material[] BLOCKS = {Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK, Material.GOLD_BLOCK, Material.IRON_BLOCK, Material.REDSTONE_BLOCK, Material.COAL_BLOCK};
    public static final int[] THREE = {500, 90, 35, 14, 7, 4};
    private static final int[] REEL = {20, 22, 24};
    private static final int PAYTABLE = 40;
    private final int[] shown = {0, 2, 4};
    private final Random rnd = new Random();

    public SlotsMenu(BlockBet plugin, Player p) { super(plugin, p, "Slots", "three ores in a row"); redraw(); }

    public static int index(String s) { for (int i = 0; i < SYMBOLS.length; i++) if (SYMBOLS[i].equals(s)) return i; return 5; }

    @Override protected String playLabel() { return "SPIN"; }
    @Override protected String playHint() { return "Three diamonds pay 500x"; }
    @Override protected String path() { return "/bet/slots"; }
    @Override protected JsonObject body() { return new JsonObject(); }

    @Override protected void drawGame() {
        for (int r = 0; r < 3; r++) {
            int s = shown[r];
            inv.setItem(REEL[r], Items.of(BLOCKS[s], Theme.TEXT.text(viewer, cap(SYMBOLS[s])).decoration(TextDecoration.BOLD, true), List.of()));
            inv.setItem(REEL[r] - 9, Items.of(Material.BLACK_STAINED_GLASS_PANE, Theme.MUTED.text(viewer, " "), List.of()));
            inv.setItem(REEL[r] + 9, Items.of(Material.BLACK_STAINED_GLASS_PANE, Theme.MUTED.text(viewer, " "), List.of()));
        }
        inv.setItem(PAYTABLE, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "Pay table").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "3 diamond 500x · 3 emerald 90x · 3 gold 35x"),
                Theme.MUTED.text(viewer, "3 iron 14x · 3 redstone 7x · 3 coal 4x"),
                Theme.MUTED.text(viewer, "2 diamonds 5x · first two match 1.45x"),
                Theme.MUTED.text(viewer, "1 diamond 1.95x · returns 96%, provably fair"))));
    }

    static String cap(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    @Override protected boolean gameClick(int slot, ClickType type) { return false; }

    @Override protected void show(JsonObject r) {
        JsonArray reels = r.getAsJsonArray("reels");
        int[] target = {index(reels.get(0).getAsString()), index(reels.get(1).getAsString()), index(reels.get(2).getAsString())};
        spin(0, target, r);
    }

    /** Reels stop one after another: reel i stops after 8 + 5i frames. */
    private void spin(int frame, int[] target, JsonObject r) {
        boolean all = true;
        for (int i = 0; i < 3; i++) {
            if (frame < 8 + 5 * i) { shown[i] = rnd.nextInt(6); all = false; }
            else shown[i] = target[i];
        }
        if (isOpen()) { drawGame(); viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.2f); }
        if (all) { done(r); return; }
        Bukkit.getScheduler().runTaskLater(plugin, () -> spin(frame + 1, target, r), 2L);
    }

    @Override protected String summary(JsonObject r) {
        JsonArray x = r.getAsJsonArray("reels");
        return cap(x.get(0).getAsString()) + " " + cap(x.get(1).getAsString()) + " " + cap(x.get(2).getAsString()) + " " + Fmt.mult(r.get("multiplier").getAsDouble());
    }
}
