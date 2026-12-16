package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Crash. The multiplier climbs from 1.00x; cash out before it crashes. The crash point is
 * decided (provably fair) when the round starts, and the backend's clock decides every
 * cash-out. If the player closes the menu the round keeps going; the result arrives in chat.
 *
 *   row 1   balance
 *   row 2   [      MULTIPLIER      ]
 *   row 3   [ progress bar: 1.2x 1.5x 2x 3x 5x 10x 20x ]
 *   row 4   [ wager row ]
 *   row 5   [ auto cash-out   START / CASH OUT   history ]
 */
public final class CrashMenu extends Menu {
    private static final int BALANCE = 4, MULT = 13, AUTO = 38, BUTTON = 40, HISTORY = 42, BACK = 45;
    private static final int[] BAR = {19, 20, 21, 22, 23, 24, 25};
    private static final double[] BAR_AT = {1.2, 1.5, 2, 3, 5, 10, 20};
    private static final double[] AUTO_OPTIONS = {0, 1.5, 2, 3, 5, 10, 25, 100};
    private static final Map<UUID, Round> ROUNDS = new ConcurrentHashMap<>();
    private static final Map<UUID, List<String>> HISTORY_BY_PLAYER = new ConcurrentHashMap<>();

    /** A live round, independent of whether the menu is open. */
    private static final class Round {
        long roundId, wager, startLocal;
        double growth, shown = 1.0;
        boolean done, cashing;
        BukkitTask task;
        CrashMenu menu;
    }

    private final BlockBet plugin;
    private final WagerControl wager;
    private int autoIdx;

    public CrashMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Crash").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  bail before it pops").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{28, 29, 30, 31, 32, 33, 34}).reopen(() -> { drawAll(); open(); });
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        Round r = ROUNDS.get(p.getUniqueId());
        if (r != null && !r.done) r.menu = this;
        drawAll();
        Items.frame(inv);
        balance();
    }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    private Round round() { Round r = ROUNDS.get(viewer.getUniqueId()); return r != null && !r.done ? r : null; }

    private void drawAll() {
        Round r = round();
        wager.draw(inv, null);
        double auto = AUTO_OPTIONS[autoIdx];
        inv.setItem(AUTO, Items.of(Material.CLOCK, Theme.ACCENT.text(viewer, "Auto cash-out: " + (auto == 0 ? "off" : Fmt.mult(auto))).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Click to change"), Theme.MUTED.text(viewer, "Cashes out for you, even if you close this menu"))));
        List<Component> hist = new ArrayList<>();
        for (String h : HISTORY_BY_PLAYER.getOrDefault(viewer.getUniqueId(), List.of())) hist.add(Theme.MUTED.text(viewer, h));
        if (hist.isEmpty()) hist.add(Theme.MUTED.text(viewer, "No rounds yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Your last rounds"), hist));
        if (r == null) {
            inv.setItem(MULT, Items.of(Material.FIREWORK_ROCKET, Theme.TEXT.text(viewer, "1.00x").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, "Set your wager and press START"))));
            bar(1.0, false);
            inv.setItem(BUTTON, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, "START").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " coins")))));
        } else frame(r);
    }

    private void bar(double m, boolean crashed) {
        for (int i = 0; i < BAR.length; i++) {
            boolean lit = m >= BAR_AT[i];
            Material mat = crashed && lit ? Material.RED_STAINED_GLASS_PANE : lit ? Material.LIGHT_BLUE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE;
            inv.setItem(BAR[i], Items.of(mat, (lit ? (crashed ? Theme.LOSS : Theme.WIN) : Theme.MUTED).text(viewer, Fmt.mult(BAR_AT[i])), List.of()));
        }
    }

    private void frame(Round r) {
        long would = (long) Math.floor(r.wager * r.shown);
        inv.setItem(MULT, Items.glow(Items.of(Material.FIREWORK_ROCKET, Theme.WIN.text(viewer, Fmt.mult(r.shown)).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Cash out now for ").append(Theme.GOLD.text(viewer, Fmt.coins(would) + " coins"))))));
        bar(r.shown, false);
        inv.setItem(BUTTON, Items.glow(Items.of(Material.GOLD_BLOCK, Theme.GOLD.text(viewer, "CASH OUT  " + Fmt.mult(r.shown)).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, Fmt.coins(would) + " coins")))));
    }

    @Override public void click(int slot, ClickType type) {
        Round r = round();
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (r == null && wager.click(slot, type)) { drawAll(); return; }
        if (slot == AUTO && r == null) { autoIdx = (autoIdx + 1) % AUTO_OPTIONS.length; viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f); drawAll(); return; }
        if (slot == BUTTON) { if (r == null) start(); else cashOut(r); }
    }

    private void start() {
        if (ROUNDS.containsKey(viewer.getUniqueId()) && !ROUNDS.get(viewer.getUniqueId()).done) return;
        JsonObject body = new JsonObject();
        body.addProperty("wager", wager.wager());
        if (AUTO_OPTIONS[autoIdx] > 0) body.addProperty("autoCashout", AUTO_OPTIONS[autoIdx]);
        Round r = new Round();
        r.done = false; r.menu = this; r.wager = wager.wager();
        ROUNDS.put(viewer.getUniqueId(), r);
        plugin.api().then(plugin.api().post(viewer, "/bet/crash/start", body), res -> {
            r.roundId = res.get("roundId").getAsLong();
            r.growth = res.get("growthPerSec").getAsDouble();
            r.startLocal = System.currentTimeMillis();
            club.blockbet.plugin.HouseLimit.tell(viewer, res);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.8f, 1.0f);
            run(r);
        }, err -> { ROUNDS.remove(viewer.getUniqueId()); Theme.send(viewer, Theme.LOSS.text(viewer, err)); drawAll(); });
    }

    private void run(Round r) {
        Player p = viewer;
        int[] tick = {0};
        r.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (r.done) { r.task.cancel(); return; }
            long elapsed = System.currentTimeMillis() - r.startLocal;
            r.shown = Math.floor(100 * Math.exp(r.growth * elapsed / 1000.0)) / 100;
            if (r.menu != null && r.menu.isOpen() && !r.cashing) {
                r.menu.frame(r);
                if (tick[0] % 4 == 0) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, (float) Math.min(2.0, 0.8 + r.shown / 5));
            }
            if (tick[0]++ % 5 == 0) poll(r); // ask the backend every 1/4 second whether it crashed
        }, 0L, 1L);
    }

    private void poll(Round r) {
        plugin.api().then(plugin.api().get(viewer, "/bet/crash/status", "roundId", String.valueOf(r.roundId)), st -> {
            String status = st.get("status").getAsString();
            if (status.equals("running")) {
                // keep the local clock in step with the backend's
                r.startLocal = System.currentTimeMillis() - st.get("elapsedMs").getAsLong();
                return;
            }
            finish(r, st);
        }, err -> {});
    }

    private void cashOut(Round r) {
        if (r.cashing) return;
        r.cashing = true;
        plugin.api().then(plugin.api().post(viewer, "/bet/crash/cashout", obj("roundId", r.roundId)), st -> finish(r, st),
                err -> { r.cashing = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void finish(Round r, JsonObject st) {
        if (r.done) return;
        r.done = true;
        if (r.task != null) r.task.cancel();
        ROUNDS.remove(viewer.getUniqueId(), r);
        boolean cashed = st.get("status").getAsString().equals("cashed");
        double crash = st.get("crash").getAsDouble();
        long payout = st.get("payout").getAsLong();
        List<String> h = HISTORY_BY_PLAYER.computeIfAbsent(viewer.getUniqueId(), k -> new ArrayList<>());
        h.add(0, (cashed ? "Cashed " + Fmt.mult(st.get("multiplier").getAsDouble()) : "Busted") + " · crashed at " + Fmt.mult(crash));
        if (h.size() > 8) h.remove(h.size() - 1);
        Component msg = cashed
                ? Theme.WIN.text(viewer, "Cashed out at " + Fmt.mult(st.get("multiplier").getAsDouble()) + " for " + Fmt.coins(payout) + " coins!")
                : Theme.LOSS.text(viewer, "The rocket popped at " + Fmt.mult(crash) + ". You lost " + Fmt.coins(r.wager) + " coins.");
        Theme.send(viewer, Theme.MUTED.text(viewer, "Crash: ").append(msg)
                .append(Theme.MUTED.text(viewer, cashed ? "  (it crashed at " + Fmt.mult(crash) + ")" : "")));
        viewer.playSound(viewer.getLocation(), cashed ? Sound.ENTITY_PLAYER_LEVELUP : Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 0.6f, cashed ? 1.2f : 1.0f);
        CrashMenu m = r.menu;
        if (m != null && m.isOpen()) {
            m.inv.setItem(MULT, Items.of(cashed ? Material.GOLD_BLOCK : Material.FIRE_CHARGE,
                    (cashed ? Theme.WIN : Theme.LOSS).text(viewer, cashed ? "Cashed " + Fmt.mult(st.get("multiplier").getAsDouble()) : "POPPED " + Fmt.mult(crash)).decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, "Crash point: " + Fmt.mult(crash)))));
            m.bar(crash, !cashed);
            m.drawAllButMult();
            m.balance();
        }
        plugin.afterBet(viewer, "Crash", r.wager, payout);
    }

    private void drawAllButMult() {
        var keep = inv.getItem(MULT);
        drawAll();
        inv.setItem(MULT, keep);
    }

    private static JsonObject obj(String k, long v) { JsonObject o = new JsonObject(); o.addProperty(k, v); return o; }

    @Override public void onClose() {
        Round r = round();
        if (r != null && r.menu == this) {
            r.menu = null;
            Bukkit.getScheduler().runTask(plugin, () -> Theme.send(viewer, Theme.MUTED.text(viewer,
                    "Your crash round is still running" + (AUTO_OPTIONS[autoIdx] > 0 ? " (auto cash-out " + Fmt.mult(AUTO_OPTIONS[autoIdx]) + ")" : "")
                            + ". Reopen ").append(Theme.ACCENT.text(viewer, "/crash")).append(Theme.MUTED.text(viewer, " to cash out."))));
        }
    }
}
