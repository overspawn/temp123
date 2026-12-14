package club.blockbet.plugin.ui;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** One player's rank on every board, for a period. target null = yourself. */
public final class RanksMenu extends Menu {
    private static final int[] PERIOD_SLOTS = {1, 3, 5, 7};
    private static final int[] BOARD_SLOTS = {19, 20, 21, 23, 24, 25};
    private static final int HEAD = 13, BACK = 27;
    private static final Material[] ICONS = {Material.EMERALD, Material.REDSTONE, Material.GOLD_INGOT, Material.DIAMOND, Material.COAL, Material.RABBIT_FOOT};

    private final BlockBet plugin;
    private final String target, period;

    public RanksMenu(BlockBet plugin, Player p, String target, String period) {
        super(p, 4, Theme.ACCENT.text(p, target == null ? "Your ranks" : "Ranks: " + target).decoration(TextDecoration.BOLD, true));
        this.plugin = plugin;
        this.target = target;
        this.period = period;
        for (int i = 0; i < 4; i++) {
            boolean sel = LeaderboardMenu.PERIODS[i].equals(period);
            ItemStack it = Items.of(sel ? Material.LIGHT_BLUE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                    (sel ? Theme.ACCENT : Theme.MUTED).text(p, LeaderboardMenu.PERIOD_LABELS[i]).decoration(TextDecoration.BOLD, sel), List.of());
            inv.setItem(PERIOD_SLOTS[i], sel ? Items.glow(it) : it);
        }
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back to High Scores"), List.of()));
        Items.frame(inv);
        String[] q = target == null ? new String[]{"period", period} : new String[]{"period", period, "target", target};
        plugin.api().then(plugin.api().get(p, "/ranks", q), this::render, err -> {
            Theme.send(p, Theme.LOSS.text(p, err.equals("user not found") ? "No casino player called " + target + "." : err));
            if (isOpen()) p.closeInventory();
        });
    }

    private void render(JsonObject r) {
        if (!isOpen()) return;
        String name = r.get("name").isJsonNull() ? (target == null ? viewer.getName() : target) : r.get("name").getAsString();
        OfflinePlayer op = target == null ? viewer : Bukkit.getOfflinePlayerIfCached(name);
        var title = Theme.TEXT.text(viewer, name).decoration(TextDecoration.BOLD, true);
        inv.setItem(HEAD, op != null ? Items.head(op, title, List.of()) : Items.of(Material.NAME_TAG, title, List.of()));
        JsonObject ranks = r.getAsJsonObject("ranks");
        for (int i = 0; i < 6; i++) {
            String b = LeaderboardMenu.BOARDS[i];
            JsonElement e = ranks.get(b);
            String label = LeaderboardMenu.BOARD_LABELS[i];
            List<net.kyori.adventure.text.Component> lore;
            if (e == null || e.isJsonNull()) lore = List.of(Theme.MUTED.text(viewer, "Unranked"));
            else if (e.getAsJsonObject().has("hidden")) lore = List.of(Theme.MUTED.text(viewer, "Private"));
            else {
                JsonObject o = e.getAsJsonObject();
                lore = List.of(Theme.GOLD.text(viewer, "#" + o.get("rank").getAsInt()).decoration(TextDecoration.BOLD, true),
                        Theme.MUTED.text(viewer, LeaderboardMenu.value(viewer, o, b.equals("luckiest"))));
            }
            inv.setItem(BOARD_SLOTS[i], Items.of(ICONS[i], Theme.TEXT.text(viewer, label), lore));
        }
    }

    @Override public void click(int slot, ClickType type) {
        for (int i = 0; i < 4; i++) if (slot == PERIOD_SLOTS[i]) {
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
            new RanksMenu(plugin, viewer, target, LeaderboardMenu.PERIODS[i]).open();
        }
        if (slot == BACK) new LeaderboardMenu(plugin, viewer, "winners", period, 0).open();
    }
}
