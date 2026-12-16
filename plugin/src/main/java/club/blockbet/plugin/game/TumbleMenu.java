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
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Slots: a 5 x 5 tumble grid. 6+ of a symbol anywhere pays; winners pop, the rest fall, new ones drop in.
 * 4+ nether stars start 10 free spins with multiplier orbs that add up for the whole bonus. Bonus buy
 * starts the free spins straight away. The server decides everything first; this only plays it back.
 * Every sound plays to the player alone.
 *
 *   rows 1-5, columns 3-7: the grid      column 1: pay table, free spins, bonus multiplier, spin win, total
 *   column 9: balance, SPIN, BONUS BUY, turbo, last results      row 6: back  [ wager ]  rules
 */
public final class TumbleMenu extends Menu {
    static final String[] SYMBOLS = {"coal", "redstone", "lapis", "iron", "gold", "emerald", "diamond", "apple", "star"};
    static final Material[] ICONS = {Material.COAL, Material.REDSTONE, Material.LAPIS_LAZULI, Material.IRON_INGOT, Material.GOLD_INGOT,
            Material.EMERALD, Material.DIAMOND, Material.GOLDEN_APPLE, Material.NETHER_STAR};
    static final String[] NAMES = {"Coal", "Redstone", "Lapis", "Iron", "Gold", "Emerald", "Diamond", "Golden Apple", "Nether Star"};
    static final Theme[] TONE = {Theme.MUTED, Theme.LOSS, Theme.ACCENT, Theme.TEXT, Theme.GOLD, Theme.WIN, Theme.ACCENT, Theme.GOLD, Theme.GOLD};
    private static final int PAYTABLE = 0, FREE = 9, MULT = 18, SPIN_WIN = 27, TOTAL = 36,
            BALANCE = 8, SPIN = 17, BUY = 26, TURBO = 35, HISTORY = 44, BACK = 45, RULES = 53;
    private static final int BUY_COST = 100, MAX_WIN = 1000;

    private final BlockBet plugin;
    private final WagerControl wager;
    private final String prefix;                       // "/bet" (menu) or "/table" (a slot machine)
    private final Consumer<JsonObject> onResult;
    private final List<String> history = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private boolean busy, turbo, skip, inBonus;
    private long buyArmedUntil;
    private JsonObject cur;
    private long curWager, bet, total;
    private int spinsLeft, bonusMult;

    private record Step(int delay, Runnable run) {}

    public TumbleMenu(BlockBet plugin, Player p) { this(plugin, p, "/bet", r -> {}); }

    public TumbleMenu(BlockBet plugin, Player p, String prefix, Consumer<JsonObject> onResult) {
        super(p, 6, Theme.ACCENT.text(p, "Slots").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  6+ anywhere pays").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin; this.prefix = prefix; this.onResult = onResult;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { drawSide(); open(); });
        CratesMenu.dark(inv);
        idleGrid();
        drawSide();
    }

    // ------------------------------------------------------------ drawing
    private static int slot(int c, int r) { return r * 9 + 2 + c; }

    private ItemStack cell(JsonElement e, boolean lit) {
        if (e.isJsonObject()) {
            int m = e.getAsJsonObject().get("orb").getAsInt();
            ItemStack s = Items.of(Material.FIREWORK_STAR, Theme.GOLD.text(viewer, "x" + m + " orb").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, "Adds x" + m + " to the bonus multiplier"), Theme.MUTED.text(viewer, "when this free spin wins")));
            s.setAmount(Math.max(1, Math.min(64, m)));
            return Items.glow(s);
        }
        int i = e.getAsInt();
        ItemStack s = Items.of(ICONS[i], TONE[i].text(viewer, NAMES[i]).decoration(TextDecoration.BOLD, lit), lit ? List.of(Theme.WIN.text(viewer, "WIN")) : List.of());
        return lit || i == 8 ? Items.glow(s) : s;
    }

    private void idleGrid() {
        java.util.Random rnd = new java.util.Random();
        for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
            int i = rnd.nextInt(8);
            inv.setItem(slot(c, r), Items.of(ICONS[i], TONE[i].text(viewer, NAMES[i]), List.of()));
        }
    }

    private void showGrid(JsonArray grid, Set<Integer> lit) {
        for (int c = 0; c < 5; c++) {
            JsonArray col = grid.get(c).getAsJsonArray();
            for (int r = 0; r < 5; r++) {
                JsonElement e = col.get(r);
                inv.setItem(slot(c, r), cell(e, !e.isJsonObject() && lit.contains(e.getAsInt())));
            }
        }
    }

    private void drawSide() {
        inv.setItem(PAYTABLE, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "Pay table (x your bet)").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "6-7 / 8-9 / 10+ of a symbol, anywhere:"),
                Theme.GOLD.text(viewer, "Golden Apple  2.5 / 6.25 / 12.5"),
                Theme.ACCENT.text(viewer, "Diamond  0.63 / 2.5 / 6.25"),
                Theme.WIN.text(viewer, "Emerald  0.5 / 1.25 / 3.75"),
                Theme.GOLD.text(viewer, "Gold  0.38 / 0.5 / 3"),
                Theme.TEXT.text(viewer, "Iron  0.25 / 0.38 / 2.5"),
                Theme.ACCENT.text(viewer, "Lapis  0.2 / 0.3 / 2"),
                Theme.LOSS.text(viewer, "Redstone  0.13 / 0.25 / 1.25"),
                Theme.MUTED.text(viewer, "Coal  0.06 / 0.19 / 0.5"),
                Theme.GOLD.text(viewer, "Nether Star 4/5/6: 3x / 5x / 100x"),
                Theme.MUTED.text(viewer, "4+ stars: 10 free spins"))));
        inv.setItem(BALANCE, Items.head(viewer, Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, "Balance: ..."))));
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
        wager.draw(inv, null);
        inv.setItem(SPIN, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "SKIP" : "SPIN").decoration(TextDecoration.BOLD, true),
                busy ? List.of(Theme.MUTED.text(viewer, "Click to skip to the result"))
                        : List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " coins"), Theme.MUTED.text(viewer, "Max win " + MAX_WIN + "x")))));
        boolean armed = System.currentTimeMillis() < buyArmedUntil;
        inv.setItem(BUY, Items.glow(Items.of(Material.NETHER_STAR, Theme.GOLD.text(viewer, armed ? "CLICK AGAIN TO BUY" : "BONUS BUY").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "10 free spins right away"),
                Theme.GOLD.text(viewer, "Costs " + Fmt.coins(wager.wager() * BUY_COST) + " coins (" + BUY_COST + "x bet)"),
                Theme.MUTED.text(viewer, "Returns about 96% on average")))));
        inv.setItem(TURBO, Items.of(turbo ? Material.SUGAR : Material.FEATHER, Theme.TEXT.text(viewer, "Turbo: " + (turbo ? "on" : "off")).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Faster tumbles"))));
        List<Component> lore = new ArrayList<>();
        for (String h : history) lore.add(Theme.TEXT.text(viewer, h));
        if (lore.isEmpty()) lore.add(Theme.MUTED.text(viewer, "No spins yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last results"), lore));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        inv.setItem(RULES, Items.of(Material.MAP, Theme.TEXT.text(viewer, "How it works"), List.of(
                Theme.MUTED.text(viewer, "6 or more of a symbol anywhere pay."),
                Theme.MUTED.text(viewer, "Winners pop, the rest fall, new drop in:"),
                Theme.MUTED.text(viewer, "one spin can win again and again."),
                Theme.MUTED.text(viewer, "Free spins: orbs on a winning grid add"),
                Theme.MUTED.text(viewer, "to a multiplier kept for the whole bonus."),
                Theme.MUTED.text(viewer, "3+ stars in free spins: +5 spins."),
                Theme.MUTED.text(viewer, "Returns about 96%. Provably fair: /fair"))));
        counters();
    }

    private void counters() {
        Material bg = inBonus ? Material.PURPLE_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE;
        for (int r = 0; r < 5; r++) { inv.setItem(r * 9 + 1, Items.of(bg, Component.text(" "), List.of())); inv.setItem(r * 9 + 7, Items.of(bg, Component.text(" "), List.of())); }
        ItemStack fs = Items.of(Material.NETHER_STAR, Theme.GOLD.text(viewer, inBonus ? spinsLeft + " free spins left" : "Free spins").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "4+ nether stars start 10")));
        if (inBonus) { fs.setAmount(Math.max(1, Math.min(64, spinsLeft))); fs = Items.glow(fs); }
        inv.setItem(FREE, fs);
        inv.setItem(MULT, Items.of(Material.FIREWORK_STAR, Theme.GOLD.text(viewer, "Bonus multiplier: " + (bonusMult > 0 ? "x" + bonusMult : "-")).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Orbs add to it in free spins"))));
        inv.setItem(TOTAL, Items.of(Material.GOLD_INGOT, Theme.GOLD.text(viewer, "Win: " + Fmt.coins(total) + " coins").decoration(TextDecoration.BOLD, true), List.of()));
    }

    private void spinWin(long units) {
        inv.setItem(SPIN_WIN, Items.of(Material.GOLD_NUGGET, (units > 0 ? Theme.WIN : Theme.MUTED).text(viewer, "This spin: " + Fmt.coins(units)).decoration(TextDecoration.BOLD, true), List.of()));
    }

    // ------------------------------------------------------------ clicks
    @Override public void click(int slot, ClickType type) {
        if (slot == SPIN && busy) { skip = true; return; }
        if (busy) return;
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (wager.click(slot, type)) { drawSide(); return; }
        if (slot == TURBO) { turbo = !turbo; ding(); drawSide(); return; }
        if (slot == SPIN) { play(false); return; }
        if (slot == BUY) {
            if (System.currentTimeMillis() < buyArmedUntil) { buyArmedUntil = 0; play(true); }
            else { buyArmedUntil = System.currentTimeMillis() + 4000; ding(); drawSide(); }
        }
    }

    private void ding() { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); }
    private void sound(Sound s, float vol, float pitch) { if (!skip) viewer.playSound(viewer.getLocation(), s, vol, pitch); }

    private void play(boolean buy) {
        busy = true; skip = false;
        bet = wager.wager(); curWager = buy ? bet * BUY_COST : bet;
        drawSide();
        JsonObject b = new JsonObject();
        if (buy) b.addProperty("bet", bet); else b.addProperty("wager", bet);
        plugin.api().then(plugin.api().post(viewer, prefix + (buy ? "/tumble/buy" : "/tumble"), b), r -> {
            cur = r;
            sound(Sound.BLOCK_DISPENSER_DISPENSE, 0.5f, 1.4f);
            build(r, buy);
            run(0);
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); drawSide(); });
    }

    // ------------------------------------------------------------ playback
    private int d(int ticks) { return turbo ? Math.max(1, ticks / 2) : ticks; }
    private void at(int delay, Runnable r) { steps.add(new Step(delay, r)); }

    private void run(int i) {
        while (i < steps.size()) {
            Step s = steps.get(i);
            if (s.delay() > 0 && !skip) { final int next = i; Bukkit.getScheduler().runTaskLater(plugin, () -> { steps.get(next).run().run(); run(next + 1); }, s.delay()); return; }
            s.run().run();
            i++;
        }
    }

    private long units(long hundredths) { return Math.floor(bet * hundredths / 100.0) > 0 ? (long) Math.floor(bet * hundredths / 100.0) : 0; }

    /** Turn the result into a timeline of steps. */
    private void build(JsonObject r, boolean buy) {
        steps.clear();
        total = 0; bonusMult = 0; inBonus = false;
        at(0, () -> { counters(); spinWin(0); });
        JsonObject base = r.getAsJsonObject("base");
        long baseTotal = base.get("total").getAsLong();
        spinSteps(base, false);
        at(0, () -> { total += units(baseTotal); counters(); spinWin(units(baseTotal)); });
        int free = r.get("freeSpins").getAsInt();
        if (free > 0) {
            at(d(10), () -> {
                inBonus = true; spinsLeft = free; counters();
                sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1f);
                sound(Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8f, 1.2f);
                title(Component.text(free + " FREE SPINS", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true), Component.text(buy ? "bonus bought" : "4+ nether stars!", NamedTextColor.WHITE));
            });
            at(d(30), () -> {});
            for (JsonElement e : r.getAsJsonArray("free")) {
                JsonObject s = e.getAsJsonObject();
                at(0, () -> { spinsLeft--; counters(); spinWin(0); });
                spinSteps(s, true);
                long sTotal = s.get("total").getAsLong(), sWin = s.get("win").getAsLong();
                int mult = s.get("multiplier").getAsInt();
                at(0, () -> {
                    if (sWin > 0 && mult > 0) {
                        if (mult != bonusMult) { sound(Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f); }
                        bonusMult = mult;
                        sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.2f);
                    }
                    total += units(sTotal); counters(); spinWin(units(sTotal));
                });
                if (s.has("retrigger")) {
                    int more = s.get("retrigger").getAsInt();
                    at(d(6), () -> { spinsLeft += more; counters(); sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.3f);
                        title(Component.text("+" + more + " FREE SPINS", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true), Component.empty()); });
                }
                at(d(12), () -> {});
            }
        }
        at(d(6), this::finish);
    }

    /** One spin: the columns drop in, then every tumble lights its winners, pops them and refills. */
    private void spinSteps(JsonObject s, boolean free) {
        JsonArray frames = s.getAsJsonArray("frames");
        JsonArray first = frames.get(0).getAsJsonObject().getAsJsonArray("grid");
        for (int c = 0; c < 5; c++) {
            final int col = c;
            at(c == 0 ? d(4) : d(2), () -> {
                JsonArray g = first.get(col).getAsJsonArray();
                for (int r = 0; r < 5; r++) inv.setItem(slot(col, r), cell(g.get(r), false));
                sound(Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 0.8f + col * 0.15f);
            });
        }
        int stars = s.get("stars").getAsInt();
        if (stars >= 3) at(d(3), () -> { for (int k = 0; k < Math.min(stars, 6); k++) sound(Sound.BLOCK_NOTE_BLOCK_BELL, 0.6f, 1f + k * 0.15f); });
        for (int i = 0; i < frames.size(); i++) {
            JsonObject f = frames.get(i).getAsJsonObject();
            JsonArray wins = f.getAsJsonArray("wins");
            if (wins.isEmpty()) break;
            Set<Integer> lit = new HashSet<>();
            long pay = 0;
            for (JsonElement w : wins) { lit.add(index(w.getAsJsonObject().get("symbol").getAsString())); pay += w.getAsJsonObject().get("pay").getAsLong(); }
            final JsonArray grid = f.getAsJsonArray("grid");
            final int tumble = i;
            final long p = pay;
            at(d(6), () -> {
                showGrid(grid, lit);
                sound(Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, Math.min(2f, 1f + tumble * 0.15f));
                if (p >= 500) sound(Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.4f);
            });
            at(d(8), () -> {     // pop
                for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
                    JsonElement e = grid.get(c).getAsJsonArray().get(r);
                    if (!e.isJsonObject() && lit.contains(e.getAsInt())) inv.setItem(slot(c, r), Items.of(Material.WHITE_STAINED_GLASS_PANE, Theme.WIN.text(viewer, "+"), List.of()));
                }
                sound(Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.2f + tumble * 0.1f);
            });
            final JsonArray next = frames.get(i + 1).getAsJsonObject().getAsJsonArray("grid");
            at(d(5), () -> { showGrid(next, Set.of()); sound(Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.6f); });
        }
    }

    static int index(String sym) { for (int i = 0; i < SYMBOLS.length; i++) if (SYMBOLS[i].equals(sym)) return i; return 0; }

    private void title(Component t, Component sub) {
        if (skip) return;
        viewer.showTitle(Title.title(t, sub, Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1400), Duration.ofMillis(300))));
    }

    private void finish() {
        busy = false; skip = false; inBonus = false;
        JsonObject r = cur;
        long payout = r.get("payout").getAsLong();
        double x = curWager > 0 ? (double) payout / bet : 0;
        total = payout;
        counters(); drawSide();
        if (x >= 20) {
            String word = x >= 500 ? "MAX WIN" : x >= 100 ? "EPIC WIN" : x >= 50 ? "MEGA WIN" : "BIG WIN";
            title(Component.text(word, NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true), Component.text(Fmt.coins(payout) + " coins (" + Fmt.mult(x) + ")", NamedTextColor.YELLOW));
            for (int k = 0; k < 6; k++) { final int kk = k; Bukkit.getScheduler().runTaskLater(plugin, () -> viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 0.8f + kk * 0.2f), k * 3L); }
            viewer.playSound(viewer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1f);
        } else if (payout > curWager) viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.3f);
        else if (payout == 0) viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.4f, 0.8f);
        boolean buy = r.get("bought").getAsBoolean();
        history.add(0, (buy ? "Buy " : "") + Fmt.mult(x) + "  " + (payout >= curWager ? "+" : "-") + Fmt.coins(Math.abs(payout - curWager)));
        if (history.size() > 8) history.remove(history.size() - 1);
        drawSide();
        if (payout > 0 || buy || r.get("freeSpins").getAsInt() > 0)
            Theme.send(viewer, Theme.MUTED.text(viewer, "Slots: " + (buy ? "bonus buy, " : "") + (r.get("freeSpins").getAsInt() > 0 ? r.get("freeSpins").getAsInt() + " free spins, " : "") + Fmt.mult(x) + ". ")
                    .append((payout > curWager ? Theme.WIN : payout > 0 ? Theme.GOLD : Theme.LOSS).text(viewer, payout > 0 ? "You got " + Fmt.coins(payout) + " coins on " + Fmt.coins(curWager) + "." : "You lost " + Fmt.coins(curWager) + " coins.")));
        plugin.afterBet(viewer, "Slots", curWager, payout);
        r.addProperty("_player", viewer.getName());
        onResult.accept(r);
    }
}
