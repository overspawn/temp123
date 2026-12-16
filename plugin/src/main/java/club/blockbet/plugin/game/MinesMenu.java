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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * Mines: a 5x5 board with N hidden mines. Each safe tile raises the multiplier; cash out
 * any time, hit a mine and lose the wager. Mine positions are fixed (provably fair) when
 * the round starts. An unfinished round resumes when the menu is reopened.
 *
 *   col:  0        1   2 3 4 5 6   7   8
 *         balance      [ board ]       mines +
 *                                      mines count
 *                                      mines -
 *                                      START / CASH OUT
 *                                      multiplier info
 *   row 6: back  [ wager row ]
 */
public final class MinesMenu extends Menu {
    private static final int BALANCE = 0, PLUS = 8, COUNT = 17, MINUS = 26, BUTTON = 35, INFO = 44, BACK = 45;

    private final BlockBet plugin;
    private final WagerControl wager;
    private int mines = 3;
    private Long roundId;
    private final Set<Integer> revealed = new HashSet<>();
    private double mult = 1, next = 1;
    private boolean busy;

    public MinesMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Mines").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  mine ores, dodge TNT").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { drawSide(); open(); });
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        drawBoard(null, null);
        drawSide();
        Items.frame(inv);
        balance();
        // resume an unfinished round
        plugin.api().then(plugin.api().get(p, "/bet/mines/open"), r -> {
            if (r.get("round").isJsonNull()) return;
            JsonObject round = r.getAsJsonObject("round");
            apply(round);
            Theme.send(viewer, Theme.MUTED.text(viewer, "Resumed your unfinished mines round."));
        }, e -> {});
    }

    static int slotOf(int tile) { return (tile / 5) * 9 + 2 + (tile % 5); }
    static int tileOf(int slot) { int r = slot / 9, c = slot % 9 - 2; return r < 5 && c >= 0 && c < 5 ? r * 5 + c : -1; }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    private void apply(JsonObject round) {
        roundId = round.get("roundId").getAsLong();
        mines = round.get("mines").getAsInt();
        revealed.clear();
        for (JsonElement e : round.getAsJsonArray("revealed")) revealed.add(e.getAsInt());
        mult = round.get("multiplier").getAsDouble();
        next = round.get("nextMultiplier").getAsDouble();
        drawBoard(null, null);
        drawSide();
    }

    private void drawBoard(Set<Integer> minesAt, Integer hit) {
        for (int t = 0; t < 25; t++) {
            int s = slotOf(t);
            if (revealed.contains(t)) inv.setItem(s, Items.of(oreFor(t), Theme.WIN.text(viewer, "Safe"), List.of()));
            else if (minesAt != null && minesAt.contains(t))
                inv.setItem(s, hit != null && hit == t ? Items.glow(Items.of(Material.TNT, Theme.LOSS.text(viewer, "BOOM").decoration(TextDecoration.BOLD, true), List.of()))
                        : Items.of(Material.TNT, Theme.LOSS.text(viewer, "Mine"), List.of()));
            else if (roundId == null) inv.setItem(s, Items.of(Material.STONE, Theme.MUTED.text(viewer, "Stone"),
                    List.of(Theme.MUTED.text(viewer, minesAt == null ? "Press START to play" : "Safe"))));
            else inv.setItem(s, Items.of(Material.STONE, Theme.TEXT.text(viewer, "Stone"),
                    List.of(Theme.MUTED.text(viewer, "Click to mine"), Theme.MUTED.text(viewer, "Next: ").append(Theme.WIN.text(viewer, Fmt.mult(next))))));
        }
    }

    /**
     * Purely cosmetic: the ore shown for a safe tile depends on the order it was mined in, so
     * the shaft gets richer as the multiplier climbs. It has no effect on any outcome.
     */
    private static final Material[] ORES = {Material.COAL_ORE, Material.IRON_ORE, Material.GOLD_ORE,
            Material.REDSTONE_ORE, Material.DIAMOND_ORE, Material.EMERALD_ORE};
    private final java.util.List<Integer> order = new java.util.ArrayList<>();
    private Material oreFor(int tile) {
        int i = order.indexOf(tile);
        if (i < 0) { order.add(tile); i = order.size() - 1; }
        return ORES[Math.min(ORES.length - 1, i / 2)];
    }

    private void drawSide() {
        boolean playing = roundId != null;
        if (!playing) wager.draw(inv, null);
        inv.setItem(PLUS, Items.of(Material.LIME_STAINED_GLASS_PANE, Theme.WIN.text(viewer, "+1 mine").decoration(TextDecoration.BOLD, true), List.of()));
        inv.setItem(COUNT, Items.of(Material.TNT, Theme.LOSS.text(viewer, mines + (mines == 1 ? " mine" : " mines")).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "More mines = bigger multipliers"))));
        inv.setItem(MINUS, Items.of(Material.RED_STAINED_GLASS_PANE, Theme.LOSS.text(viewer, "-1 mine").decoration(TextDecoration.BOLD, true), List.of()));
        if (!playing) inv.setItem(BUTTON, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, "START").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " with " + mines + " mines")))));
        else if (revealed.isEmpty()) inv.setItem(BUTTON, Items.of(Material.GOLD_BLOCK, Theme.MUTED.text(viewer, "Reveal a tile first").decoration(TextDecoration.BOLD, true), List.of()));
        else inv.setItem(BUTTON, Items.glow(Items.of(Material.GOLD_BLOCK, Theme.GOLD.text(viewer, "CASH OUT  " + Fmt.mult(mult)).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Takes " + Fmt.coins((long) Math.floor(currentWager() * mult)) + " coins")))));
        inv.setItem(INFO, Items.of(Material.PAPER, Theme.TEXT.text(viewer, playing ? "Multiplier " + Fmt.mult(mult) : "Mines"),
                List.of(Theme.MUTED.text(viewer, playing ? "Next safe tile: " + Fmt.mult(next) : "Pick tiles, avoid TNT, cash out any time."),
                        Theme.MUTED.text(viewer, revealed.size() + " safe found"))));
    }

    private long roundWager;
    private long currentWager() { return roundId != null && roundWager > 0 ? roundWager : wager.wager(); }

    @Override public void click(int slot, ClickType type) {
        if (busy) return;
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        int tile = tileOf(slot);
        if (roundId == null) {
            if (wager.click(slot, type)) { drawSide(); return; }
            if (slot == PLUS || slot == MINUS) {
                mines = Math.max(1, Math.min(24, mines + (slot == PLUS ? 1 : -1)));
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
                drawSide();
                return;
            }
            if (slot == BUTTON) start();
            return;
        }
        if (tile >= 0 && !revealed.contains(tile)) reveal(tile);
        else if (slot == BUTTON && !revealed.isEmpty()) cashOut();
    }

    private void start() {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("wager", wager.wager());
        b.addProperty("mines", mines);
        plugin.api().then(plugin.api().post(viewer, "/bet/mines/start", b), r -> {
            busy = false;
            roundWager = wager.wager();
            order.clear();
            apply(r);
            balance();
            club.blockbet.plugin.HouseLimit.tell(viewer, r);
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.0f);
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void reveal(int tile) {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("roundId", roundId);
        b.addProperty("tile", tile);
        plugin.api().then(plugin.api().post(viewer, "/bet/mines/reveal", b), r -> {
            busy = false;
            if (r.has("over") && r.get("over").getAsBoolean()) { end(r); return; }
            revealed.add(tile);
            mult = r.get("multiplier").getAsDouble();
            next = r.get("nextMultiplier").getAsDouble();
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_STONE_BREAK, 0.8f, 1.0f);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, (float) Math.min(2.0, 0.9 + revealed.size() * 0.07));
            drawBoard(null, null);
            drawSide();
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void cashOut() {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("roundId", roundId);
        plugin.api().then(plugin.api().post(viewer, "/bet/mines/cashout", b), r -> { busy = false; end(r); },
                err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void end(JsonObject r) {
        long w = r.get("wager").getAsLong();
        long payout = r.get("payout").getAsLong();
        boolean won = payout > 0;
        Set<Integer> at = new HashSet<>();
        JsonArray arr = r.getAsJsonArray("minesAt");
        if (arr != null) for (JsonElement e : arr) at.add(e.getAsInt());
        revealed.clear();
        for (JsonElement e : r.getAsJsonArray("revealed")) revealed.add(e.getAsInt());
        Integer hit = r.has("hit") ? r.get("hit").getAsInt() : null;
        roundId = null;
        roundWager = 0;
        drawBoard(at, hit);
        order.clear();
        drawSide();
        balance();
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.ENTITY_GENERIC_EXPLODE, 0.6f, won ? 1.2f : 1.0f);
        Theme.send(viewer, Theme.MUTED.text(viewer, "Mines: ").append(won
                ? Theme.WIN.text(viewer, "Cashed out at " + Fmt.mult(r.get("multiplier").getAsDouble()) + " for " + Fmt.coins(payout) + " coins!")
                : Theme.LOSS.text(viewer, "You struck TNT and lost " + Fmt.coins(w) + " coins.")));
        plugin.afterBet(viewer, "Mines", w, payout);
    }
}
