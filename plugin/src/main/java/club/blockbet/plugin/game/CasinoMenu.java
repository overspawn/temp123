package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.LeaderboardMenu;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.RewardsMenu;
import club.blockbet.plugin.ui.SettingsMenu;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** /casino: the lobby. Twelve games in the middle, everything else along the bottom. */
public final class CasinoMenu extends Menu {
    private static final int HEAD = 4, COINFLIP = 20, CRASH = 21, MINES = 22, ROULETTE = 23, JACKPOT = 24, CRATES = 25, PLINKO = 29, BLACKJACK = 30, DICE = 31, LIMBO = 32, SLOTS = 33, KENO = 34,
            BOARDS = 38, REWARDS = 39, DEPOSIT = 40, SETTINGS = 41, FAIR = 42;
    private final BlockBet plugin;

    public CasinoMenu(BlockBet plugin, Player p) {
        super(p, 5, Component.text().append(Theme.TEXT.text(p, "Block").decoration(TextDecoration.BOLD, true))
                .append(Theme.ACCENT.text(p, "Bet").decoration(TextDecoration.BOLD, true))
                .append(Theme.MUTED.text(p, "  Casino")).build());
        this.plugin = plugin;
        inv.setItem(COINFLIP, game(Material.GOLD_BLOCK, "Coinflip", "Gold or iron. Win 1.92x."));
        inv.setItem(CRASH, game(Material.FIREWORK_ROCKET, "Crash", "Ride the rocket, bail before it pops."));
        inv.setItem(MINES, game(Material.DIAMOND_ORE, "Mines", "Mine ores, dodge the TNT."));
        inv.setItem(ROULETTE, game(Material.REDSTONE_BLOCK, "Roulette", "Redstone, coal or emerald."));
        inv.setItem(JACKPOT, game(Material.CHEST, "Jackpot", "Throw coins in, one player loots the chest."));
        inv.setItem(CRATES, game(Material.ENDER_CHEST, "Crates", "Open crates, battle bots or players."));
        inv.setItem(PLINKO, game(Material.SNOWBALL, "Plinko", "Drop the ball, land on a multiplier."));
        inv.setItem(BLACKJACK, game(Material.PAPER, "Blackjack", "Beat the dealer to 21. Blackjack pays 6:5."));
        inv.setItem(DICE, game(Material.TARGET, "Dice", "Roll under or over your target."));
        inv.setItem(LIMBO, game(Material.FIREWORK_STAR, "Limbo", "Pick a multiplier, hope it flies past."));
        inv.setItem(SLOTS, game(Material.DIAMOND_BLOCK, "Slots", "Three ores in a row. Diamonds pay 500x."));
        inv.setItem(KENO, game(Material.MAP, "Keno", "Pick up to 10 of 40 numbers. Up to 1000x."));
        inv.setItem(HEAD, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Balance: loading..."))));
        inv.setItem(BOARDS, button(Material.DIAMOND, Theme.ACCENT, "Leaderboards", "High scores and your ranks"));
        inv.setItem(REWARDS, button(Material.GOLD_INGOT, Theme.GOLD, "Rewards & VIP", "Daily reward, rakeback, tiers"));
        inv.setItem(DEPOSIT, button(Material.EMERALD, Theme.WIN, "Deposit", "Buy coins with ETH"));
        inv.setItem(SETTINGS, button(Material.COMPARATOR, Theme.TEXT, "Settings", "Name tag and privacy"));
        inv.setItem(FAIR, button(Material.BOOK, Theme.TEXT, "Provably fair", "Your seeds, and how to verify"));
        Items.frame(inv);
        plugin.profiles().refresh(p, me -> {
            if (!isOpen()) return;
            inv.setItem(HEAD, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true), List.of(
                    Theme.MUTED.text(p, "Balance: ").append(Theme.GOLD.text(p, Fmt.coins(me.get("balance").getAsLong()) + " coins")),
                    Theme.MUTED.text(p, "Tier: ").append(Theme.ACCENT.text(p, me.get("tier").getAsString())),
                    Theme.MUTED.text(p, "Wagered: ").append(Theme.TEXT.text(p, Fmt.compact(me.get("wagered").getAsLong()))))));
        });
    }

    private ItemStack game(Material m, String name, String desc) {
        return Items.glow(Items.of(m, Theme.ACCENT.text(viewer, name).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, desc), Component.empty(), Theme.WIN.text(viewer, "▶ Click to play"))));
    }

    private ItemStack button(Material m, Theme t, String name, String desc) {
        return Items.of(m, t.text(viewer, name).decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, desc)));
    }

    @Override public void click(int slot, ClickType type) {
        Menu next = switch (slot) {
            case COINFLIP -> new CoinflipMenu(plugin, viewer);
            case CRASH -> new CrashMenu(plugin, viewer);
            case MINES -> new MinesMenu(plugin, viewer);
            case ROULETTE -> new RouletteMenu(plugin, viewer);
            case JACKPOT -> new JackpotMenu(plugin, viewer);
            case PLINKO -> new PlinkoMenu(plugin, viewer);
            case BLACKJACK -> new BlackjackMenu(plugin, viewer);
            case DICE -> new DiceMenu(plugin, viewer);
            case LIMBO -> new LimboMenu(plugin, viewer);
            case SLOTS -> new SlotsMenu(plugin, viewer);
            case KENO -> new KenoMenu(plugin, viewer, null);
            case CRATES -> new CratesMenu(plugin, viewer);
            case BOARDS -> new LeaderboardMenu(plugin, viewer, "winners", "all", 0);
            case REWARDS -> new RewardsMenu(plugin, viewer);
            case SETTINGS -> new SettingsMenu(plugin, viewer);
            default -> null;
        };
        if (next != null) { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f); next.open(); return; }
        if (slot == DEPOSIT) { viewer.closeInventory(); plugin.commands().deposit(viewer); }
        if (slot == FAIR) { viewer.closeInventory(); plugin.commands().fair(viewer); }
    }
}
