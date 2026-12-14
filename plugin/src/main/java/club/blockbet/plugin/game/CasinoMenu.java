package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** /casino: the game lobby. */
public final class CasinoMenu extends Menu {
    private final BlockBet plugin;

    public CasinoMenu(BlockBet plugin, Player p) {
        super(p, 5, Component.text().append(Theme.TEXT.text(p, "Block").decoration(TextDecoration.BOLD, true))
                .append(Theme.ACCENT.text(p, "Bet").decoration(TextDecoration.BOLD, true))
                .append(Theme.MUTED.text(p, "  Casino")).build());
        this.plugin = plugin;
        inv.setItem(20, game(Material.SUNFLOWER, "Coinflip", "Pick heads or tails. Win 1.92x.", true));
        inv.setItem(21, game(Material.FIREWORK_ROCKET, "Crash", "Cash out before it crashes.", false));
        inv.setItem(22, game(Material.TNT, "Mines", "Dodge the mines, grow the multiplier.", false));
        inv.setItem(23, game(Material.CLOCK, "Roulette", "Red, black or green.", false));
        inv.setItem(24, game(Material.CHEST, "Jackpot", "Pool coins, one player takes the pot.", false));
        inv.setItem(4, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Balance: loading..."))));
        inv.setItem(40, Items.of(Material.EMERALD, Theme.WIN.text(p, "Deposit").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Buy coins with ETH"), Theme.ACCENT.text(p, "Click to get your address"))));
        Items.frame(inv);
        plugin.api().then(plugin.api().get("/balance", p.getUniqueId()),
                r -> inv.setItem(4, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true),
                        List.of(Theme.MUTED.text(p, "Balance: ").append(Theme.GOLD.text(p, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))),
                err -> {});
    }

    private org.bukkit.inventory.ItemStack game(Material m, String name, String desc, boolean live) {
        Player p = viewer;
        var item = Items.of(m, (live ? Theme.ACCENT : Theme.MUTED).text(p, name).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, desc), Component.empty(),
                        live ? Theme.WIN.text(p, "▶ Click to play") : Theme.MUTED.text(p, "Coming soon")));
        return live ? Items.glow(item) : item;
    }

    @Override public void click(int slot, ClickType type) {
        switch (slot) {
            case 20 -> { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f); new CoinflipMenu(plugin, viewer).open(); }
            case 40 -> { viewer.closeInventory(); plugin.commands().deposit(viewer); }
            case 21, 22, 23, 24 -> viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.8f);
            default -> {}
        }
    }
}
