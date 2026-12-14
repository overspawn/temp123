package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonObject;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Coinflip. The backend settles the bet first (provably fair); the spin is only the reveal.
 * The animation always lands on the real result and is the same for wins and losses.
 *
 *   row 1   [ accent ............ balance ........... accent ]
 *   row 2   [ .. HEADS ....... COIN ....... TAILS .. ]
 *   row 4   [ back | -100 -10  ½  WAGER  x2  +10 +100 ]
 *   row 5   [ accent ........... FLIP ............ accent ]
 */
public final class CoinflipMenu extends Menu {
    private static final int BALANCE = 4, HEADS = 20, COIN = 22, TAILS = 24, WAGER = 31, FLIP = 40, BACK = 27;
    private static final int[] SPIN_TICKS = {2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 5, 6, 8};

    private final BlockBet plugin;
    private String side = "heads";
    private long wager;
    private long balance = -1;
    private boolean busy;

    public CoinflipMenu(BlockBet plugin, Player p) {
        super(p, 5, Theme.ACCENT.text(p, "Coinflip").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  gold or iron · 1.92x").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = WagerControl.clamp(plugin, Fmt.units(plugin.getConfig().getDouble("default-wager", 1)));
        inv.setItem(COIN, coin("heads", Theme.MUTED.text(p, "Pick a side and flip")));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        int[] slots = {28, 29, 30, 32, 33, 34};
        String[] labels = {"-10", "-1", "½", "x2", "+1", "+10"};
        for (int i = 0; i < slots.length; i++) {
            boolean up = i >= 3;
            inv.setItem(slots[i], Items.of(up ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                    (up ? Theme.WIN : Theme.LOSS).text(p, labels[i]).decoration(TextDecoration.BOLD, true),
                    i == 2 || i == 3 ? List.of() : List.of(Theme.MUTED.text(p, "Shift-click for x10"))));
        }
        redraw();
        Items.frame(inv);
        refreshBalance();
    }

    private void refreshBalance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"),
                r -> { balance = r.get("balance").getAsLong(); redraw(); }, err -> {});
    }

    private void redraw() {
        Player p = viewer;
        inv.setItem(BALANCE, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Balance: ").append(Theme.GOLD.text(p, balance < 0 ? "..." : Fmt.coins(balance) + " coins")))));
        inv.setItem(HEADS, selector("heads"));
        inv.setItem(TAILS, selector("tails"));
        inv.setItem(WAGER, Items.of(Material.GOLD_NUGGET, Theme.GOLD.text(p, Fmt.coins(wager) + " coins").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Your wager"), Theme.MUTED.text(p, "Win pays ")
                        .append(Theme.WIN.text(p, Fmt.coins(payoutFor(wager)))))));
        inv.setItem(FLIP, Items.glow(Items.of(Material.EMERALD_BLOCK,
                Theme.WIN.text(p, busy ? "Flipping..." : "FLIP").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Bet " + Fmt.coins(wager) + " on " + face(side).toLowerCase())))));
    }

    private long payoutFor(long w) { return (long) Math.floor(w * 2 * (1 - plugin.getConfig().getDouble("coinflip.house-edge", 0.04))); }

    private ItemStack selector(String s) {
        boolean sel = s.equals(side);
        Player p = viewer;
        ItemStack it = Items.of(s.equals("heads") ? Material.GOLD_BLOCK : Material.IRON_BLOCK,
                (sel ? Theme.ACCENT : Theme.TEXT).text(p, (sel ? "► " : "") + face(s) + " (" + s + ")").decoration(TextDecoration.BOLD, true),
                List.of(sel ? Theme.WIN.text(p, "Selected") : Theme.MUTED.text(p, "Click to pick " + face(s).toLowerCase())));
        return sel ? Items.glow(it) : it;
    }

    private ItemStack coin(String face, Component subtitle) {
        return Items.of(face.equals("heads") ? Material.GOLD_BLOCK : Material.IRON_BLOCK,
                Theme.GOLD.text(viewer, face(face)).decoration(TextDecoration.BOLD, true), List.of(subtitle));
    }

    private static String cap(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    /** Display name of a side: heads is the gold block, tails the iron block. */
    private static String face(String s) { return s.equals("heads") ? "Gold" : "Iron"; }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { if (!busy) new CasinoMenu(plugin, viewer).open(); return; }
        if (busy) return;
        int x = type.isShiftClick() ? 10 : 1;
        long min = WagerControl.min(plugin), max = WagerControl.max(plugin);
        switch (slot) {
            case HEADS -> side = "heads";
            case TAILS -> side = "tails";
            case 28 -> wager -= 10L * Fmt.UNITS_PER_COIN * x;
            case 29 -> wager -= Fmt.UNITS_PER_COIN * x;
            case 30 -> wager /= 2;
            case 31 -> { typeExact(min, max); return; }
            case 32 -> wager *= 2;
            case 33 -> wager += Fmt.UNITS_PER_COIN * x;
            case 34 -> wager += 10L * Fmt.UNITS_PER_COIN * x;
            case FLIP -> { flip(); return; }
            default -> { return; }
        }
        wager = Math.max(min, Math.min(max, wager));
        viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
        redraw();
    }

    /** Type an exact bet in chat (up to 2 decimals); refused, never rounded, if invalid. */
    private void typeExact(long min, long max) {
        plugin.chatPrompt().ask(viewer, "Bet how many coins? (" + Fmt.coins(min) + " to " + Fmt.coins(max) + ", up to 2 decimals)", line -> {
            long v = Fmt.parseCoins(line);
            if (v < 0) Theme.send(viewer, Theme.LOSS.text(viewer, "That is not an amount. Use a number like 5 or 2.50."));
            else if (v < min || v > max) Theme.send(viewer, Theme.LOSS.text(viewer, "Bets are " + Fmt.coins(min) + " to " + Fmt.coins(max) + " coins."));
            else wager = v;
            open();
            redraw();
        });
    }

    private void flip() {
        if (balance >= 0 && wager > balance) {
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.6f);
            Theme.send(viewer, Theme.LOSS.text(viewer, "Not enough coins. ").append(Theme.ACCENT.text(viewer, "/deposit")));
            return;
        }
        busy = true;
        redraw();
        JsonObject body = new JsonObject();
        body.addProperty("side", side);
        body.addProperty("wager", wager);
        final String picked = side;
        final long bet = wager;
        plugin.api().then(plugin.api().post(viewer, "/bet/coinflip", body),
                res -> spin(0, res, picked, bet),
                err -> { busy = false; redraw(); Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void spin(int frame, JsonObject res, String picked, long bet) {
        String result = res.get("result").getAsString();
        if (frame < SPIN_TICKS.length) {
            String face = frame % 2 == 0 ? "heads" : "tails";
            if (isOpen()) {
                inv.setItem(COIN, coin(face, Theme.MUTED.text(viewer, "Flipping...")));
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 0.8f + frame * 0.08f);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> spin(frame + 1, res, picked, bet), SPIN_TICKS[frame]);
            return;
        }
        long payout = res.get("payout").getAsLong();
        balance = res.get("balance").getAsLong();
        boolean won = payout > 0;
        busy = false;
        Component summary = won
                ? Theme.WIN.text(viewer, "You won " + Fmt.coins(payout) + " coins!")
                : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(bet) + " coins.");
        if (isOpen()) {
            inv.setItem(COIN, Items.glow(coin(result, summary)));
            redraw();
        }
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, won ? 1.2f : 0.7f);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.3f, result.equals("heads") ? 1.6f : 1.2f);
        viewer.sendActionBar(Theme.GOLD.text(viewer, face(result) + "! ").append(summary));
        Theme.send(viewer, Theme.MUTED.text(viewer, "Coinflip: " + face(result) + ". ").append(summary)
                .append(Theme.MUTED.text(viewer, "  (bet #" + res.get("nonce").getAsLong() + ", /fair to verify)")));
        plugin.afterBet(viewer, "Coinflip", bet, payout);
    }
}
