package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Blackjack against the house: 6:5 blackjack, dealer hits soft 17, double on two cards, one split.
 * The backend deals from a provably-fair shoe; an unfinished hand resumes when the menu reopens.
 *
 *   row 1  balance            DEAL / status            rules
 *   row 2  dealer's cards
 *   row 3  (dealer total)
 *   row 4  your hand 1
 *   row 5  your hand 2 (after a split)
 *   row 6  back  [ wager row ]   or   HIT  STAND  DOUBLE  SPLIT while a hand is on
 */
public final class BlackjackMenu extends Menu {
    private static final int BALANCE = 0, STATUS = 4, RULES = 8, DEALER = 10, DTOTAL = 22, HAND1 = 28, HAND2 = 37, BACK = 45,
            HIT = 47, STAND = 49, DOUBLE = 51, SPLIT = 53;

    private final BlockBet plugin;
    private final WagerControl wager;
    private JsonObject round;
    private boolean busy;

    public BlackjackMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Blackjack").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  beat the dealer").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { draw(); open(); });
        draw();
        balance();
        plugin.api().then(plugin.api().get(p, "/bet/blackjack/open"), r -> {
            if (r.get("round").isJsonNull()) return;
            round = r.getAsJsonObject("round");
            draw();
            Theme.send(viewer, Theme.MUTED.text(viewer, "Resumed your unfinished blackjack hand."));
        }, e -> {});
    }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    // ------------------------------------------------------------ cards
    /** "KH" -> "K♥". */
    public static String pretty(String c) {
        if (c == null) return "?";
        String r = c.substring(0, c.length() - 1);
        return r + switch (c.charAt(c.length() - 1)) { case 'H' -> "♥"; case 'D' -> "♦"; case 'C' -> "♣"; default -> "♠"; };
    }
    public static boolean red(String c) { return c != null && (c.endsWith("H") || c.endsWith("D")); }
    private static int rankNumber(String c) {
        String r = c.substring(0, c.length() - 1);
        return switch (r) { case "A" -> 1; case "J" -> 11; case "Q" -> 12; case "K" -> 13; default -> Integer.parseInt(r); };
    }

    private ItemStack card(String c) {
        if (c == null) return Items.of(Material.BLACK_STAINED_GLASS_PANE, Theme.MUTED.text(viewer, "Hidden card"), List.of(Theme.MUTED.text(viewer, "Shown when the hand ends")));
        ItemStack it = Items.of(red(c) ? Material.RED_DYE : Material.PAPER, (red(c) ? Theme.LOSS : Theme.TEXT).text(viewer, pretty(c)).decoration(TextDecoration.BOLD, true), List.of());
        it.setAmount(rankNumber(c));
        return it;
    }

    private void row(int start, JsonArray cards, int max) {
        for (int i = 0; i < max; i++) inv.setItem(start + i, i < cards.size() ? card(cards.get(i).isJsonNull() ? null : cards.get(i).getAsString()) : null);
    }

    private static String handLine(JsonObject h) {
        int t = h.get("total").getAsInt();
        String s = (h.get("soft").getAsBoolean() && t < 21 ? "soft " : "") + t;
        if (!h.get("result").isJsonNull()) s += "  " + h.get("result").getAsString().toUpperCase();
        return s;
    }

    // ------------------------------------------------------------ drawing
    private void draw() {
        inv.clear();
        Items.frame(inv);
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        inv.setItem(RULES, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "Rules"), List.of(
                Theme.MUTED.text(viewer, "Get closer to 21 than the dealer without going over."),
                Theme.MUTED.text(viewer, "Blackjack pays 6:5. Wins pay 1:1, ties push."),
                Theme.MUTED.text(viewer, "Dealer hits soft 17. Double on your first two cards."),
                Theme.MUTED.text(viewer, "Split a pair once; split aces get one card each."),
                Theme.MUTED.text(viewer, "Every shoe is provably fair: /fair"))));
        balance();
        boolean playing = round != null && !round.get("over").getAsBoolean();
        if (round != null) {
            JsonObject d = round.getAsJsonObject("dealer");
            row(DEALER, d.getAsJsonArray("cards"), 7);
            inv.setItem(DTOTAL, Items.of(Material.NAME_TAG, Theme.TEXT.text(viewer, "Dealer: " + d.get("total").getAsInt() + (playing ? " showing" : "")), List.of()));
            JsonArray hands = round.getAsJsonArray("hands");
            int active = round.get("active").getAsInt();
            for (int h = 0; h < hands.size(); h++) {
                JsonObject hand = hands.get(h).getAsJsonObject();
                int start = h == 0 ? HAND1 : HAND2;
                row(start, hand.getAsJsonArray("cards"), 7);
                Theme t = playing && h == active ? Theme.GOLD : Theme.TEXT;
                inv.setItem(start - 1, Items.of(playing && h == active ? Material.ARROW : Material.PAPER,
                        t.text(viewer, (hands.size() > 1 ? "Hand " + (h + 1) + ": " : "You: ") + handLine(hand)).decoration(TextDecoration.BOLD, true),
                        List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(hand.get("bet").getAsLong()) + (hand.get("doubled").getAsBoolean() ? " (doubled)" : "")))));
            }
        }
        if (playing) {
            button(HIT, round.get("canHit").getAsBoolean(), Material.LIME_CONCRETE, Theme.WIN, "HIT", "Take another card");
            button(STAND, round.get("canStand").getAsBoolean(), Material.RED_CONCRETE, Theme.LOSS, "STAND", "Keep your total");
            button(DOUBLE, round.get("canDouble").getAsBoolean(), Material.GOLD_BLOCK, Theme.GOLD, "DOUBLE", "Double the bet, take one card");
            button(SPLIT, round.get("canSplit").getAsBoolean(), Material.DIAMOND_BLOCK, Theme.ACCENT, "SPLIT", "Split the pair into two hands");
            inv.setItem(STATUS, Items.of(Material.CLOCK, Theme.GOLD.text(viewer, "Your move").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, "Total bet " + Fmt.coins(round.get("wager").getAsLong())))));
        } else {
            wager.draw(inv, null);
            List<Component> lore = new ArrayList<>(List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " coins")));
            if (round != null) lore.add(Theme.MUTED.text(viewer, "Last hand paid " + Fmt.coins(round.get("payout").getAsLong())));
            inv.setItem(STATUS, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, "DEAL").decoration(TextDecoration.BOLD, true), lore)));
        }
    }

    private void button(int slot, boolean on, Material m, Theme t, String name, String hint) {
        inv.setItem(slot, on ? Items.glow(Items.of(m, t.text(viewer, name).decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, hint))))
                : Items.of(Material.GRAY_STAINED_GLASS_PANE, Theme.MUTED.text(viewer, name), List.of(Theme.MUTED.text(viewer, "Not available now"))));
    }

    // ------------------------------------------------------------ clicks
    @Override public void click(int slot, ClickType type) {
        if (busy) return;
        boolean playing = round != null && !round.get("over").getAsBoolean();
        if (slot == BACK && !playing) { new CasinoMenu(plugin, viewer).open(); return; }
        if (!playing) {
            if (wager.click(slot, type)) { draw(); return; }
            if (slot == STATUS) deal();
            return;
        }
        String action = slot == HIT ? "hit" : slot == STAND ? "stand" : slot == DOUBLE ? "double" : slot == SPLIT ? "split" : null;
        if (action == null) return;
        String flag = switch (action) { case "hit" -> "canHit"; case "stand" -> "canStand"; case "double" -> "canDouble"; default -> "canSplit"; };
        if (!round.get(flag).getAsBoolean()) return;
        act(action);
    }

    private void deal() {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("wager", wager.wager());
        plugin.api().then(plugin.api().post(viewer, "/bet/blackjack/start", b), r -> {
            busy = false;
            round = r;
            viewer.playSound(viewer.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.2f);
            draw();
            if (r.get("over").getAsBoolean()) ended(r);
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void act(String action) {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("roundId", round.get("roundId").getAsLong());
        b.addProperty("action", action);
        plugin.api().then(plugin.api().post(viewer, "/bet/blackjack/action", b), r -> {
            busy = false;
            round = r;
            viewer.playSound(viewer.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.7f, 1.0f);
            draw();
            if (r.get("over").getAsBoolean()) ended(r);
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void ended(JsonObject r) {
        long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
        StringBuilder res = new StringBuilder();
        for (JsonElement e : r.getAsJsonArray("hands")) { if (res.length() > 0) res.append(", "); res.append(e.getAsJsonObject().get("result").getAsString()); }
        boolean won = payout > w;
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : payout == w ? Sound.BLOCK_NOTE_BLOCK_PLING : Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, won ? 1.2f : 0.8f);
        Theme.send(viewer, Theme.MUTED.text(viewer, "Blackjack (" + res + ", dealer " + r.getAsJsonObject("dealer").get("total").getAsInt() + "): ").append(
                won ? Theme.WIN.text(viewer, "You won " + Fmt.coins(payout) + " coins!")
                        : payout == w ? Theme.GOLD.text(viewer, "Push, your " + Fmt.coins(w) + " coins back.")
                        : payout > 0 ? Theme.GOLD.text(viewer, "You got " + Fmt.coins(payout) + " back on " + Fmt.coins(w) + ".")
                        : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(w) + " coins.")));
        plugin.afterBet(viewer, "Blackjack", w, payout);
        balance();
    }
}
