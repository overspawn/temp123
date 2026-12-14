package club.blockbet.plugin.ui;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.game.CasinoMenu;
import com.google.gson.JsonObject;
import java.util.List;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * What shows under your name, and what other players can see.
 *   row 2:  [info]  Wallet  Wagered  Profit  Nothing
 *   row 3:  [info]  Hide wallet  Hide wagered  Hide profit
 */
public final class SettingsMenu extends Menu {
    private static final String[] STATS = {"wallet", "wagered", "profit", "none"};
    private static final String[] STAT_LABELS = {"Wallet", "Wagered", "Profit", "Nothing"};
    private static final Material[] STAT_ICONS = {Material.GOLD_INGOT, Material.GOLD_NUGGET, Material.EMERALD, Material.BARRIER};
    private static final int[] STAT_SLOTS = {11, 12, 13, 14};
    private static final String[] PRIV = {"privateWallet", "privateWagered", "privateProfit"};
    private static final String[] PRIV_LABELS = {"Wallet", "Wagered", "Profit & wins"};
    private static final int[] PRIV_SLOTS = {20, 21, 22};
    private static final int BACK = 27;

    private final BlockBet plugin;
    private JsonObject settings;
    private boolean busy;

    public SettingsMenu(BlockBet plugin, Player p) {
        super(p, 4, Theme.ACCENT.text(p, "Settings").decoration(TextDecoration.BOLD, true));
        this.plugin = plugin;
        inv.setItem(10, Items.of(Material.NAME_TAG, Theme.TEXT.text(p, "Under your name").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Pick the stat other players see"), Theme.MUTED.text(p, "below your name tag"))));
        inv.setItem(19, Items.of(Material.ENDER_EYE, Theme.TEXT.text(p, "Privacy").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Private stats are hidden from"), Theme.MUTED.text(p, "your name tag and leaderboards"))));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        Items.frame(inv);
        plugin.profiles().refresh(p, me -> { settings = me.getAsJsonObject("settings"); render(); });
    }

    private void render() {
        if (!isOpen() || settings == null) return;
        Player p = viewer;
        String show = settings.get("showStat").getAsString();
        for (int i = 0; i < 4; i++) {
            boolean sel = STATS[i].equals(show);
            var it = Items.of(STAT_ICONS[i], (sel ? Theme.ACCENT : Theme.TEXT).text(p, (sel ? "► " : "") + STAT_LABELS[i]).decoration(TextDecoration.BOLD, sel),
                    List.of(sel ? Theme.WIN.text(p, "Showing") : Theme.MUTED.text(p, "Click to show")));
            inv.setItem(STAT_SLOTS[i], sel ? Items.glow(it) : it);
        }
        for (int i = 0; i < 3; i++) {
            boolean priv = settings.get(PRIV[i]).getAsBoolean();
            inv.setItem(PRIV_SLOTS[i], Items.of(priv ? Material.RED_WOOL : Material.LIME_WOOL,
                    Theme.TEXT.text(p, PRIV_LABELS[i] + ": ").append((priv ? Theme.LOSS : Theme.WIN).text(p, priv ? "Private" : "Public")).decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(p, "Click to make it " + (priv ? "public" : "private")))));
        }
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (busy || settings == null) return;
        JsonObject body = new JsonObject();
        for (int i = 0; i < 4; i++) if (slot == STAT_SLOTS[i]) body.addProperty("showStat", STATS[i]);
        for (int i = 0; i < 3; i++) if (slot == PRIV_SLOTS[i]) body.addProperty(PRIV[i], !settings.get(PRIV[i]).getAsBoolean());
        if (body.size() == 0) return;
        busy = true;
        plugin.api().then(plugin.api().post(viewer, "/settings", body), r -> {
            busy = false;
            settings = new JsonObject();
            settings.addProperty("showStat", r.get("show_stat").getAsString());
            settings.addProperty("privateWallet", r.get("private_wallet").getAsBoolean());
            settings.addProperty("privateWagered", r.get("private_wagered").getAsBoolean());
            settings.addProperty("privateProfit", r.get("private_profit").getAsBoolean());
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.3f);
            render();
            plugin.profiles().refresh(viewer); // updates the name tag
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }
}
