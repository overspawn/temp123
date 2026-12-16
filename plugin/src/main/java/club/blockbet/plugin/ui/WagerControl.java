package club.blockbet.plugin.ui;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import java.util.List;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;

/**
 * The shared wager row: -10 -1 ½ [wager] x2 +1 +10 (coins; shift-click for x10). Click the
 * middle to type an exact amount with up to 2 decimals. Internally the wager is in units of 0.01 coin.
 */
public final class WagerControl {
    private final BlockBet plugin;
    private final Player p;
    private final int[] slots; // 7 slots, left to right
    private long wager;
    private Runnable reopen = () -> {};

    public WagerControl(BlockBet plugin, Player p, int[] slots) {
        this.plugin = plugin;
        this.p = p;
        this.slots = slots;
        this.floor = plugin.rooms() == null ? 0 : plugin.rooms().minWager(p);   // VIP rooms raise the minimum
        this.wager = Math.max(min(), clamp(plugin, Fmt.units(plugin.getConfig().getDouble("default-wager", 1))));
    }
    private final long floor;

    /** What to run after the player typed an amount in chat: redraw the menu (the wager changed) and re-open it. */
    public WagerControl reopen(Runnable r) { this.reopen = r; return this; }

    public long wager() { return wager; }
    public long min() { return Math.max(floor, min(plugin)); }
    public long max() { return max(plugin); }
    public static long min(BlockBet plugin) { return Fmt.units(plugin.getConfig().getDouble("min-wager", 0.10)); }
    public static long max(BlockBet plugin) { return Fmt.units(plugin.getConfig().getDouble("max-wager", 1000)); }
    public static long clamp(BlockBet plugin, long units) { return Math.max(min(plugin), Math.min(max(plugin), units)); }

    /** Ask for an exact amount in chat. Anything that is not a valid amount inside the limits is refused, not rounded. */
    public void promptExact() {
        plugin.chatPrompt().ask(p, "Bet how many coins? (" + Fmt.coins(min()) + " to " + Fmt.coins(max()) + ", up to 2 decimals)", line -> {
            long v = Fmt.parseCoins(line);
            if (v < 0) Theme.send(p, Theme.LOSS.text(p, "That is not an amount. Use a number like 5 or 2.50."));
            else if (v < min() || v > max()) Theme.send(p, Theme.LOSS.text(p, "Bets are " + Fmt.coins(min()) + " to " + Fmt.coins(max()) + " coins."));
            else wager = v;
            reopen.run();
        });
    }

    public void draw(Inventory inv, String hint) {
        String[] labels = {"-10", "-1", "½", null, "x2", "+1", "+10"};
        for (int i = 0; i < 7; i++) {
            if (i == 3) {
                inv.setItem(slots[i], Items.of(Material.GOLD_NUGGET, Theme.GOLD.text(p, Fmt.coins(wager) + " coins").decoration(TextDecoration.BOLD, true),
                        hint == null ? List.of(Theme.MUTED.text(p, "Your wager"), Theme.MUTED.text(p, "Click to type an exact amount"))
                                : List.of(Theme.MUTED.text(p, "Your wager"), Theme.MUTED.text(p, "Click to type an exact amount"), Theme.MUTED.text(p, hint))));
                continue;
            }
            boolean up = i > 3;
            inv.setItem(slots[i], Items.of(up ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                    (up ? Theme.WIN : Theme.LOSS).text(p, labels[i]).decoration(TextDecoration.BOLD, true),
                    i == 2 || i == 4 ? List.of() : List.of(Theme.MUTED.text(p, "Shift-click for x10"))));
        }
    }

    /** @return true if the click was on the wager row (and the wager may have changed). */
    public boolean click(int slot, ClickType type) {
        int idx = -1;
        for (int i = 0; i < 7; i++) if (slots[i] == slot) idx = i;
        if (idx < 0) return false;
        if (idx == 3) { promptExact(); return true; }
        int x = type.isShiftClick() ? 10 : 1;
        switch (idx) {
            case 0 -> wager -= 10L * Fmt.UNITS_PER_COIN * x;
            case 1 -> wager -= Fmt.UNITS_PER_COIN * x;
            case 2 -> wager /= 2;
            case 4 -> wager *= 2;
            case 5 -> wager += Fmt.UNITS_PER_COIN * x;
            case 6 -> wager += 10L * Fmt.UNITS_PER_COIN * x;
            default -> {}
        }
        wager = Math.max(min(), Math.min(max(), wager));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
        return true;
    }
}
