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

/** The shared wager row: -100 -10 ½ [wager] x2 +10 +100 (shift-click for x10). */
public final class WagerControl {
    private final BlockBet plugin;
    private final Player p;
    private final int[] slots; // 7 slots, left to right
    private long wager;

    public WagerControl(BlockBet plugin, Player p, int[] slots) {
        this.plugin = plugin;
        this.p = p;
        this.slots = slots;
        this.wager = plugin.getConfig().getLong("default-wager", 100);
    }

    public long wager() { return wager; }
    public long min() { return plugin.getConfig().getLong("min-wager", 10); }
    public long max() { return plugin.getConfig().getLong("max-wager", 100_000); }

    public void draw(Inventory inv, String hint) {
        String[] labels = {"-100", "-10", "½", null, "x2", "+10", "+100"};
        for (int i = 0; i < 7; i++) {
            if (i == 3) {
                inv.setItem(slots[i], Items.of(Material.GOLD_NUGGET, Theme.GOLD.text(p, Fmt.coins(wager) + " coins").decoration(TextDecoration.BOLD, true),
                        hint == null ? List.of(Theme.MUTED.text(p, "Your wager")) : List.of(Theme.MUTED.text(p, "Your wager"), Theme.MUTED.text(p, hint))));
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
        if (idx < 0 || idx == 3) return idx == 3;
        int x = type.isShiftClick() ? 10 : 1;
        switch (idx) {
            case 0 -> wager -= 100L * x;
            case 1 -> wager -= 10L * x;
            case 2 -> wager /= 2;
            case 4 -> wager *= 2;
            case 5 -> wager += 10L * x;
            case 6 -> wager += 100L * x;
            default -> {}
        }
        wager = Math.max(min(), Math.min(max(), wager));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
        return true;
    }
}
