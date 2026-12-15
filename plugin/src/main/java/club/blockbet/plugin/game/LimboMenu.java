package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import com.google.gson.JsonObject;
import java.util.List;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** Limbo: pick a target multiplier; a random multiplier is drawn and you win your target if it reaches it. */
public final class LimboMenu extends InstantMenu {
    static final double[] PRESETS = {1.5, 2, 3, 5, 10, 25, 100};
    private static final int PRESET = 19, DOWN = 29, TARGET = 31, UP = 33, RESULT = 40;
    private double target = 2;
    private Double lastPoint;
    private boolean lastWin;

    public LimboMenu(BlockBet plugin, Player p) { super(plugin, p, "Limbo", "set a target, hope it flies past"); redraw(); }

    @Override protected String playLabel() { return "BET"; }
    @Override protected String playHint() { return "Target " + Fmt.mult(target) + "  ·  win chance " + String.format(java.util.Locale.US, "%.2f", 96 / target) + "%"; }
    @Override protected String path() { return "/bet/limbo"; }
    @Override protected JsonObject body() { JsonObject b = new JsonObject(); b.addProperty("target", target); return b; }

    @Override protected void drawGame() {
        for (int i = 0; i < PRESETS.length; i++) {
            boolean on = PRESETS[i] == target;
            var it = Items.of(on ? Material.GOLD_BLOCK : Material.YELLOW_STAINED_GLASS_PANE, (on ? Theme.GOLD : Theme.TEXT).text(viewer, Fmt.mult(PRESETS[i])).decoration(TextDecoration.BOLD, on),
                    List.of(Theme.MUTED.text(viewer, "Win chance " + String.format(java.util.Locale.US, "%.2f", 96 / PRESETS[i]) + "%")));
            inv.setItem(PRESET + i, on ? Items.glow(it) : it);
        }
        inv.setItem(DOWN, Items.of(Material.RED_STAINED_GLASS_PANE, Theme.LOSS.text(viewer, "-0.10x"), List.of(Theme.MUTED.text(viewer, "Shift-click: -1.00x"))));
        inv.setItem(UP, Items.of(Material.LIME_STAINED_GLASS_PANE, Theme.WIN.text(viewer, "+0.10x"), List.of(Theme.MUTED.text(viewer, "Shift-click: +1.00x"))));
        inv.setItem(TARGET, Items.of(Material.FIREWORK_ROCKET, Theme.GOLD.text(viewer, "Target " + Fmt.mult(target)).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Pays " + Fmt.coins((long) Math.floor(wager.wager() * target)) + " if it reaches " + Fmt.mult(target)))));
        if (lastPoint != null)
            inv.setItem(RESULT, Items.glow(Items.of(lastWin ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                    (lastWin ? Theme.WIN : Theme.LOSS).text(viewer, "Reached " + Fmt.mult(lastPoint)).decoration(TextDecoration.BOLD, true), List.of())));
    }

    @Override protected boolean gameClick(int slot, ClickType type) {
        if (slot >= PRESET && slot < PRESET + PRESETS.length) { target = PRESETS[slot - PRESET]; return true; }
        double step = type.isShiftClick() ? 1 : 0.1;
        if (slot == DOWN) target -= step; else if (slot == UP) target += step; else return false;
        target = Math.max(1.01, Math.min(1000, Math.round(target * 100) / 100.0));
        return true;
    }

    @Override protected void show(JsonObject r) {
        lastPoint = r.get("point").getAsDouble(); lastWin = r.get("win").getAsBoolean();
        done(r);
    }

    @Override protected String summary(JsonObject r) { return Fmt.mult(r.get("point").getAsDouble()) + " vs " + Fmt.mult(r.get("target").getAsDouble()); }
}
