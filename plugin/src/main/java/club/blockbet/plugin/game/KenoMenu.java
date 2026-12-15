package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.station.KenoStation;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Keno: pick 1-10 of 40 numbers, 10 are drawn, pays by how many you hit (low / medium / high risk).
 *   rows 1-5, columns 1-8: numbers 1-40      column 9: balance, risk, random pick, clear, PLAY
 *   row 6: back  [ wager row ]  last results
 * At a keno table the same menu is used and the draw also plays on the table's screen.
 */
public final class KenoMenu extends Menu {
    public static final double[][][] TABLES = {
        {{0, 3.84}, {0, 1.75, 4.97}, {0, 1.21, 2.32, 8.78}, {0, 0, 2.8, 7.13, 34.0}, {0, 0, 1.88, 3.74, 11.9, 70.4}, {0, 0, 1.43, 2.38, 5.99, 23.6, 169}, {0, 0, 0, 2.97, 6.25, 19.3, 93.0, 822}, {0, 0, 0, 2.14, 3.91, 10.1, 38.2, 226, 1000}, {0, 0, 0, 1.66, 2.69, 6.02, 19.0, 88.5, 660, 1000}, {0, 0, 0, 1.37, 1.99, 3.96, 10.8, 42.1, 247, 1000, 1000}},
        {{0, 3.84}, {0, 1.53, 6.38}, {0, 0, 4.54, 27.9}, {0, 0, 2.26, 8.08, 68.0}, {0, 0, 0, 6.53, 31.9, 356}, {0, 0, 0, 3.55, 12.4, 80.9, 1000}, {0, 0, 0, 0, 11.0, 51.4, 438, 1000}, {0, 0, 0, 0, 6.08, 22.2, 136, 1000, 1000}, {0, 0, 0, 0, 0, 20.0, 96.3, 783, 1000, 1000}, {0, 0, 0, 0, 0, 11.2, 44.2, 281, 1000, 1000, 1000}},
        {{0, 3.84}, {0, 0, 16.6}, {0, 0, 3.72, 37.1}, {0, 0, 0, 13.0, 194}, {0, 0, 0, 4.54, 33.8, 721}, {0, 0, 0, 0, 20.2, 215, 1000}, {0, 0, 0, 0, 0, 104, 1000, 1000}, {0, 0, 0, 0, 0, 36.3, 361, 1000, 1000}, {0, 0, 0, 0, 0, 0, 245, 1000, 1000, 1000}, {0, 0, 0, 0, 0, 0, 73.2, 764, 1000, 1000, 1000}}};
    public static final String[] RISKS = {"low", "medium", "high"};
    private static final int BALANCE = 8, RISK = 17, RANDOM = 26, CLEAR = 35, PLAY = 44, BACK = 45, HISTORY = 53;

    private final BlockBet plugin;
    private final WagerControl wager;
    private final KenoStation station;
    private final Set<Integer> picks = new TreeSet<>();
    private final Set<Integer> drawnShown = new TreeSet<>();
    private final List<String> history = new ArrayList<>();
    private int risk = 1;
    private boolean busy;

    public KenoMenu(BlockBet plugin, Player p, KenoStation station) {
        super(p, 6, Theme.ACCENT.text(p, "Keno").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  pick up to 10 numbers").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin; this.station = station;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { draw(); open(); });
        draw();
    }

    static int slotOf(int n) { int i = n - 1; return (i / 8) * 9 + (i % 8); }
    static int numberOf(int slot) { int r = slot / 9, c = slot % 9; return r < 5 && c < 8 ? r * 8 + c + 1 : -1; }

    /** Pay table for the current risk and pick count (same numbers as backend/src/games/keno.js, which decides payouts). */
    private double[] table() {
        if (picks.isEmpty()) return new double[0];
        return TABLES[risk][picks.size() - 1];
    }


    private void draw() {
        inv.clear();
        Items.frame(inv);
        for (int n = 1; n <= 40; n++) {
            boolean picked = picks.contains(n), drawn = drawnShown.contains(n);
            Material m = picked && drawn ? Material.EMERALD_BLOCK : drawn ? Material.REDSTONE_BLOCK : picked ? Material.GOLD_BLOCK : Material.PAPER;
            Theme t = picked && drawn ? Theme.WIN : drawn ? Theme.LOSS : picked ? Theme.GOLD : Theme.TEXT;
            ItemStack it = Items.of(m, t.text(viewer, String.valueOf(n)).decoration(TextDecoration.BOLD, picked || drawn),
                    List.of(Theme.MUTED.text(viewer, picked && drawn ? "Hit!" : drawn ? "Drawn" : picked ? "Your pick (click to remove)" : "Click to pick")));
            it.setAmount(n);
            inv.setItem(slotOf(n), picked && drawn ? Items.glow(it) : it);
        }
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
        inv.setItem(RISK, Items.of(Material.CLOCK, Theme.ACCENT.text(viewer, "Risk: " + RISKS[risk]).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Higher risk: fewer small wins, bigger top prizes"), Theme.MUTED.text(viewer, "Click to change"))));
        inv.setItem(RANDOM, Items.of(Material.ENDER_PEARL, Theme.TEXT.text(viewer, "Random pick"), List.of(Theme.MUTED.text(viewer, "Fill up to 10 random numbers"))));
        inv.setItem(CLEAR, Items.of(Material.BARRIER, Theme.LOSS.text(viewer, "Clear"), List.of()));
        List<Component> lore = new ArrayList<>();
        double[] t = table();
        if (picks.isEmpty()) lore.add(Theme.MUTED.text(viewer, "Pick 1 to 10 numbers first"));
        else {
            lore.add(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + "  ·  " + picks.size() + " picks  ·  " + RISKS[risk]));
            for (int k = t.length - 1; k >= 0; k--) if (t[k] > 0) lore.add(Theme.TEXT.text(viewer, k + " hits: " + Fmt.mult(t[k])));
        }
        inv.setItem(PLAY, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "Drawing..." : "PLAY").decoration(TextDecoration.BOLD, true), lore)));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        wager.draw(inv, null);
        List<Component> h = new ArrayList<>();
        for (String s : history) h.add(Theme.TEXT.text(viewer, s));
        if (h.isEmpty()) h.add(Theme.MUTED.text(viewer, "No games yet"));
        inv.setItem(HISTORY, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "Last results"), h));
    }

    @Override public void click(int slot, ClickType type) {
        if (busy) return;
        if (slot == BACK) { if (station == null) new CasinoMenu(plugin, viewer).open(); else viewer.closeInventory(); return; }
        if (wager.click(slot, type)) { draw(); return; }
        int n = numberOf(slot);
        if (n > 0) {
            if (!drawnShown.isEmpty()) drawnShown.clear();
            if (picks.contains(n)) picks.remove(n);
            else if (picks.size() < 10) picks.add(n);
            else { Theme.send(viewer, Theme.MUTED.text(viewer, "10 numbers at most.")); return; }
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.4f, 1.6f);
            draw(); return;
        }
        if (slot == RISK) { risk = (risk + 1) % 3; draw(); return; }
        if (slot == CLEAR) { picks.clear(); drawnShown.clear(); draw(); return; }
        if (slot == RANDOM) {
            drawnShown.clear();
            Random r = new Random();
            while (picks.size() < 10) picks.add(1 + r.nextInt(40));
            draw(); return;
        }
        if (slot == PLAY) play();
    }

    private void play() {
        if (picks.isEmpty()) { Theme.send(viewer, Theme.MUTED.text(viewer, "Pick at least one number.")); return; }
        busy = true; drawnShown.clear(); draw();
        JsonObject b = new JsonObject();
        JsonArray arr = new JsonArray(); for (int n : picks) arr.add(n);
        b.add("picks", arr); b.addProperty("risk", RISKS[risk]); b.addProperty("wager", wager.wager());
        final long bet = wager.wager();
        plugin.api().then(plugin.api().post(viewer, station == null ? "/bet/keno" : "/table/keno", b), r -> {
            if (station != null) station.enqueue(viewer, bet, r);
            List<Integer> drawn = new ArrayList<>();
            for (JsonElement e : r.getAsJsonArray("drawn")) drawn.add(e.getAsInt());
            reveal(0, drawn, r, bet);
        }, err -> { busy = false; draw(); Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void reveal(int i, List<Integer> drawn, JsonObject r, long bet) {
        if (i < drawn.size()) {
            drawnShown.add(drawn.get(i));
            if (isOpen()) { draw(); viewer.playSound(viewer.getLocation(), picks.contains(drawn.get(i)) ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.BLOCK_NOTE_BLOCK_HAT,
                    0.5f, picks.contains(drawn.get(i)) ? 1.4f : 1.0f); }
            Bukkit.getScheduler().runTaskLater(plugin, () -> reveal(i + 1, drawn, r, bet), 3L);
            return;
        }
        busy = false;
        long payout = r.get("payout").getAsLong();
        int hits = r.get("hits").getAsInt();
        double m = r.get("multiplier").getAsDouble();
        boolean won = payout > bet;
        history.add(0, hits + "/" + picks.size() + " hits  " + Fmt.mult(m) + "  " + (payout >= bet ? "+" : "-") + Fmt.coins(Math.abs(payout - bet)));
        if (history.size() > 8) history.remove(history.size() - 1);
        if (isOpen()) draw();
        if (station == null) {
            viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, won ? 1.2f : 0.8f);
            Theme.send(viewer, Theme.MUTED.text(viewer, "Keno: " + hits + " of " + picks.size() + " hit (" + Fmt.mult(m) + "). ").append(payout > 0
                    ? (won ? Theme.WIN : Theme.GOLD).text(viewer, "You got " + Fmt.coins(payout) + " coins back on " + Fmt.coins(bet) + ".")
                    : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(bet) + " coins.")));
            plugin.afterBet(viewer, "Keno", bet, payout);
        }
    }
}
