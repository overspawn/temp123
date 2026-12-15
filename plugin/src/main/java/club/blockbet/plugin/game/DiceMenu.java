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

/** Dice: a roll from 0.00 to 99.99. Bet under or over a target; the lower the chance, the bigger the payout. */
public final class DiceMenu extends InstantMenu {
    private static final int MINUS10 = 19, MINUS1 = 20, TARGET = 22, PLUS1 = 24, PLUS10 = 25, UNDER = 29, INFO = 31, OVER = 33, BAR = 37;
    private int target = 50;
    private boolean under = true;
    private Double lastRoll;
    private boolean lastWin;

    public DiceMenu(BlockBet plugin, Player p) { super(plugin, p, "Dice", "roll under or over"); redraw(); }

    static double multiplier(double target, boolean under) {
        double chance = under ? target / 100 : (100 - target) / 100;
        return Math.floor(0.96 / chance * 100) / 100;
    }

    @Override protected String playLabel() { return "ROLL"; }
    @Override protected String playHint() { return (under ? "Under " : "Over ") + target + "  ·  " + Fmt.mult(multiplier(target, under)); }
    @Override protected String path() { return "/bet/dice"; }
    @Override protected JsonObject body() { JsonObject b = new JsonObject(); b.addProperty("target", target); b.addProperty("side", under ? "under" : "over"); return b; }

    @Override protected void drawGame() {
        inv.setItem(MINUS10, Items.of(Material.RED_STAINED_GLASS_PANE, Theme.LOSS.text(viewer, "-10"), List.of()));
        inv.setItem(MINUS1, Items.of(Material.RED_STAINED_GLASS_PANE, Theme.LOSS.text(viewer, "-1"), List.of()));
        inv.setItem(PLUS1, Items.of(Material.LIME_STAINED_GLASS_PANE, Theme.WIN.text(viewer, "+1"), List.of()));
        inv.setItem(PLUS10, Items.of(Material.LIME_STAINED_GLASS_PANE, Theme.WIN.text(viewer, "+10"), List.of()));
        inv.setItem(TARGET, Items.of(Material.TARGET, Theme.GOLD.text(viewer, "Target " + target).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "2 to 98"))));
        inv.setItem(UNDER, under ? Items.glow(Items.of(Material.LIGHT_BLUE_CONCRETE, Theme.ACCENT.text(viewer, "ROLL UNDER").decoration(TextDecoration.BOLD, true), List.of()))
                : Items.of(Material.GRAY_CONCRETE, Theme.MUTED.text(viewer, "Roll under"), List.of(Theme.MUTED.text(viewer, "Click to switch"))));
        inv.setItem(OVER, !under ? Items.glow(Items.of(Material.ORANGE_CONCRETE, Theme.GOLD.text(viewer, "ROLL OVER").decoration(TextDecoration.BOLD, true), List.of()))
                : Items.of(Material.GRAY_CONCRETE, Theme.MUTED.text(viewer, "Roll over"), List.of(Theme.MUTED.text(viewer, "Click to switch"))));
        double chance = under ? target : 100 - target;
        inv.setItem(INFO, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "Pays " + Fmt.mult(multiplier(target, under))).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Win chance " + String.format(java.util.Locale.US, "%.0f", chance) + "%"),
                        Theme.MUTED.text(viewer, "Roll is 0.00 to 99.99, provably fair: /fair"))));
        // a 0-100 bar: green where you win, the last roll marked
        for (int i = 0; i < 7; i++) {
            double lo = i * 100.0 / 7, hi = (i + 1) * 100.0 / 7, mid = (lo + hi) / 2;
            boolean winZone = under ? mid < target : mid > target;
            boolean hit = lastRoll != null && lastRoll >= lo && lastRoll < hi;
            inv.setItem(BAR + i, hit ? Items.glow(Items.of(lastWin ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK,
                    (lastWin ? Theme.WIN : Theme.LOSS).text(viewer, "Rolled " + String.format(java.util.Locale.US, "%.2f", lastRoll)).decoration(TextDecoration.BOLD, true), List.of()))
                    : Items.of(winZone ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                    (winZone ? Theme.WIN : Theme.LOSS).text(viewer, String.format(java.util.Locale.US, "%.0f-%.0f", lo, hi)), List.of()));
        }
    }

    @Override protected boolean gameClick(int slot, ClickType type) {
        switch (slot) {
            case MINUS10 -> target -= 10; case MINUS1 -> target -= 1; case PLUS1 -> target += 1; case PLUS10 -> target += 10;
            case UNDER -> under = true; case OVER -> under = false;
            default -> { return false; }
        }
        target = Math.max(2, Math.min(98, target));
        return true;
    }

    @Override protected void show(JsonObject r) {
        lastRoll = r.get("roll").getAsDouble(); lastWin = r.get("win").getAsBoolean();
        done(r);
    }

    @Override protected String summary(JsonObject r) {
        return String.format(java.util.Locale.US, "%.2f", r.get("roll").getAsDouble()) + " (" + r.get("side").getAsString() + " " + r.get("target").getAsDouble() + ")";
    }
}
