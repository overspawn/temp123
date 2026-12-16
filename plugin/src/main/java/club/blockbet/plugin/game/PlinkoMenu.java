package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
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
 * Plinko: 16 rows of pegs, 17 bins. The backend settles the drop first (provably fair path);
 * the ball then bounces down the board along that exact path.
 *
 *   row 1   balance   risk      ▼ drop      DROP      last results
 *   rows 2-4  pegs, the ball bounces through
 *   row 5   [ 17 bins in 9 slots: the outer bins share a slot in pairs, the middle bin has its own ]
 *   row 6   back  [ wager row ]  how it works
 */
public final class PlinkoMenu extends Menu {
    public static final List<String> RISKS = List.of("low", "medium", "high");
    /** Same tables as the backend (backend/src/games/plinko.js); only used for labels. */
    public static final double[][] TABLES = {
            {15.5, 8.73, 1.94, 1.36, 1.36, 1.16, 1.07, 0.97, 0.48, 0.97, 1.07, 1.16, 1.36, 1.36, 1.94, 8.73, 15.5},
            {107, 39.8, 9.7, 4.85, 2.91, 1.45, 0.97, 0.48, 0.29, 0.48, 0.97, 1.45, 2.91, 4.85, 9.7, 39.8, 107},
            {970, 126, 25.2, 8.73, 3.88, 1.94, 0.19, 0.19, 0.19, 0.19, 0.19, 1.94, 3.88, 8.73, 25.2, 126, 970}};
    public static final int ROWS = 16, BINS_N = 17;

    /** Menu slot (0-8) that shows bin b: bins 0-7 pair up in slots 0-3, bin 8 is slot 4, bins 9-16 pair up in slots 5-8. */
    public static int slotOf(int bin) { return bin < 8 ? bin / 2 : bin == 8 ? 4 : 5 + (bin - 9) / 2; }
    /** Bins shown in menu slot c. */
    static int[] binsOf(int c) { return c < 4 ? new int[]{2 * c, 2 * c + 1} : c == 4 ? new int[]{8} : new int[]{9 + 2 * (c - 5), 10 + 2 * (c - 5)}; }
    private static final int BALANCE = 0, RISK = 2, DROP_POINT = 4, DROP = 6, BALLS = 7, HISTORY = 8, BINS = 36, BACK = 45, INFO = 53;

    private final BlockBet plugin;
    private final WagerControl wager;
    private int risk = 1, count = 1, inflight;
    private int landed = -1;
    private final List<Ball> active = new ArrayList<>();
    private org.bukkit.scheduler.BukkitTask ticker;

    /** One ball on its way down; `step` counts animation frames (negative = still waiting to drop). */
    private static final class Ball {
        int[] path; int step, rights; JsonObject r; Batch batch;
    }
    /** The balls of one click: reported together once the last one lands. */
    private static final class Batch { int left; long bet, paid, back; double best; String risk; }
    private final List<String> history = new ArrayList<>();

    public PlinkoMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Plinko").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  drop the ball").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { drawControls(); drawBoard(); open(); });
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        inv.setItem(DROP_POINT, Items.of(Material.HOPPER, Theme.GOLD.text(p, "▼"), List.of()));
        inv.setItem(INFO, Items.of(Material.BOOK, Theme.TEXT.text(p, "How it works"), List.of(
                Theme.MUTED.text(p, "The ball bounces left or right 16 times."),
                Theme.MUTED.text(p, "Edge bins are rare and pay big;"),
                Theme.MUTED.text(p, "the middle is common and pays less."),
                Theme.MUTED.text(p, "Higher risk = bigger edges, smaller middle."),
                Theme.MUTED.text(p, "Every path is provably fair: /fair"))));
        drawBoard();
        drawControls();
        Items.frame(inv);
        balance();
    }

    public static String fmtMult(double m) { return (m == Math.floor(m) ? String.valueOf((long) m) : String.valueOf(m)) + "x"; }

    /** Bin colour by multiplier: big wins green, around even yellow, losses red. */
    public static Material binBlock(double m) {
        return m >= 10 ? Material.EMERALD_BLOCK : m >= 2 ? Material.LIME_WOOL : m >= 1 ? Material.YELLOW_WOOL : m >= 0.5 ? Material.ORANGE_WOOL : Material.RED_WOOL;
    }
    public static Theme binTheme(double m) { return m >= 2 ? Theme.WIN : m >= 1 ? Theme.GOLD : Theme.LOSS; }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    /** Board rows 1-3 (slots 9-35) with pegs and every ball in flight; bins on row 4. */
    private void drawBoard() {
        java.util.Set<Integer> at = new java.util.HashSet<>();
        for (Ball b : active) if (b.step >= 1) at.add(ballSlot(b));
        for (int r = 1; r <= 3; r++) for (int c = 0; c < 9; c++) {
            ItemStack it = at.contains(r * 9 + c)
                    ? Items.of(Material.SNOWBALL, Theme.TEXT.text(viewer, "Ball"), List.of())
                    : (c + r) % 2 == 0 ? Items.of(Material.WHITE_STAINED_GLASS_PANE, Component.text(" "), List.of()) : Items.filler();
            inv.setItem(r * 9 + c, it);
        }
        for (int c = 0; c < 9; c++) {
            int[] bs = binsOf(c);
            boolean hit = (landed >= 0 && slotOf(landed) == c) || at.contains(BINS + c);
            // name: the landed bin's multiplier if it landed here, else every multiplier in this slot
            String name; double colour;
            if (landed >= 0 && slotOf(landed) == c) { name = fmtMult(TABLES[risk][landed]); colour = TABLES[risk][landed]; }
            else {
                StringBuilder sb = new StringBuilder(); colour = 0;
                for (int b : bs) { if (sb.length() > 0) sb.append(" · "); sb.append(fmtMult(TABLES[risk][b])); colour = Math.max(colour, TABLES[risk][b]); }
                name = sb.toString();
            }
            List<Component> lore = new ArrayList<>();
            for (int b : bs) lore.add(Theme.MUTED.text(viewer, fmtMult(TABLES[risk][b]) + " pays " + Fmt.coins((long) Math.floor(wager.wager() * TABLES[risk][b])) + " on " + Fmt.coins(wager.wager())));
            ItemStack it = Items.of(binBlock(colour), binTheme(colour).text(viewer, name).decoration(TextDecoration.BOLD, true), lore);
            inv.setItem(BINS + c, hit ? Items.glow(it) : it);
        }
    }

    private void drawControls() {
        inv.setItem(RISK, Items.of(Material.CLOCK, Theme.ACCENT.text(viewer, "Risk: " + RISKS.get(risk)).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Edges pay up to " + fmtMult(TABLES[risk][0])), Theme.MUTED.text(viewer, "Click to change"))));
        wager.draw(inv, null);
        inv.setItem(DROP, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, count == 1 ? "DROP" : "DROP " + count).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, count + " ball" + (count == 1 ? "" : "s") + " x " + Fmt.coins(wager.wager()) + " coins, " + RISKS.get(risk) + " risk"),
                        Theme.MUTED.text(viewer, "Click again while they fall to drop more")))));
        inv.setItem(BALLS, Items.of(Material.SNOWBALL, Theme.TEXT.text(viewer, count + " ball" + (count == 1 ? "" : "s") + " per drop").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Each ball is its own bet"), Theme.MUTED.text(viewer, "Left-click +1, right-click -1 (1 to 10)"),
                        Theme.GOLD.text(viewer, "Total " + Fmt.coins(wager.wager() * count) + " coins"))));
        List<Component> lore = new ArrayList<>();
        for (String h : history) lore.add(Theme.TEXT.text(viewer, h));
        if (lore.isEmpty()) lore.add(Theme.MUTED.text(viewer, "No drops yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last drops"), lore));
    }

    @Override public void click(int slot, ClickType type) {
        boolean busy = !active.isEmpty() || inflight > 0;
        if (slot == BACK) { if (!busy) new CasinoMenu(plugin, viewer).open(); return; }
        if (slot == DROP) { drop(); return; }
        if (busy) return;                     // wager and risk stay fixed while balls are falling
        if (wager.click(slot, type)) { drawControls(); drawBoard(); return; }
        if (slot == RISK) { risk = (risk + 1) % 3; landed = -1; viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); drawControls(); drawBoard(); return; }
        if (slot == BALLS) { count = Math.max(1, Math.min(10, count + (type.isRightClick() ? -1 : 1))); viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); drawControls(); }
    }

    @Override public void onClose() { }

    private void drop() {
        if (active.size() + inflight * 10 >= 40) return;   // enough on the board already
        inflight++;
        JsonObject b = new JsonObject();
        b.addProperty("risk", RISKS.get(risk));
        b.addProperty("wager", wager.wager());
        b.addProperty("count", count);
        final long bet = wager.wager();
        final String rk = RISKS.get(risk);
        plugin.api().then(plugin.api().post(viewer, "/bet/plinko/multi", b), r -> {
            inflight--;
            JsonArray balls = r.getAsJsonArray("balls");
            Batch batch = new Batch(); batch.left = balls.size(); batch.bet = bet; batch.risk = rk;
            for (int i = 0; i < balls.size(); i++) {
                Ball ball = new Ball();
                ball.r = balls.get(i).getAsJsonObject(); ball.batch = batch; ball.step = -2 * i;   // a ball every 2 frames
                JsonArray path = ball.r.getAsJsonArray("path");
                ball.path = new int[path.size()];
                for (int j = 0; j < ball.path.length; j++) ball.path[j] = path.get(j).getAsInt();
                active.add(ball);
            }
            if (!r.get("error").isJsonNull()) Theme.send(viewer, Theme.LOSS.text(viewer, "Dropped " + balls.size() + " of " + count + ": " + r.get("error").getAsString()));
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_DISPENSER_DISPENSE, 0.5f, 1.3f);
            startTicker();
        }, err -> { inflight--; drawControls(); Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    /** Menu column for the ball after k bounces with `rights` rights: x = 2*rights - k runs -16..16, squeezed into columns 0..8. */
    static int column(int k, int rights) { return Math.max(0, Math.min(8, 4 + (int) Math.round((2 * rights - k) / 4.0))); }

    private static int ballSlot(Ball b) {
        int k = b.step;
        if (k >= ROWS) return BINS + slotOf(b.rights);
        int row = Math.min(3, 1 + (k - 1) * 3 / ROWS);   // bounces spread over rows 1-3, the last one lands in a bin
        return row * 9 + column(k, b.rights);
    }

    private void startTicker() {
        if (ticker != null) return;
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            boolean bounced = false;
            for (java.util.Iterator<Ball> it = active.iterator(); it.hasNext(); ) {
                Ball b = it.next();
                b.step++;
                if (b.step < 1) continue;
                if (b.step <= ROWS) { b.rights += b.path[b.step - 1]; bounced = true; continue; }
                it.remove();
                land(b);
            }
            if (isOpen()) { drawBoard(); if (bounced) viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.0f + (float) Math.random() * 0.6f); }
            if (active.isEmpty() && inflight == 0) { ticker.cancel(); ticker = null; if (isOpen()) { drawControls(); balance(); } }
        }, 2L, 2L);
    }

    private void land(Ball b) {
        JsonObject r = b.r;
        int bin = r.get("bin").getAsInt();
        double m = r.get("multiplier").getAsDouble();
        long payout = r.get("payout").getAsLong(), bet = b.batch.bet;
        landed = bin;
        history.add(0, fmtMult(m) + "  " + (payout >= bet ? "+" : "-") + Fmt.coins(Math.abs(payout - bet)));
        if (history.size() > 8) history.remove(history.size() - 1);
        boolean won = payout > bet;
        viewer.playSound(viewer.getLocation(), m >= 10 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : won ? Sound.ENTITY_EXPERIENCE_ORB_PICKUP : Sound.BLOCK_NOTE_BLOCK_BASS,
                m >= 10 ? 0.8f : 0.5f, won ? 1.2f + (float) Math.min(0.8, m / 20) : 0.7f);
        plugin.afterBet(viewer, "Plinko", bet, payout);
        Batch t = b.batch;
        t.paid += bet; t.back += payout; t.best = Math.max(t.best, m);
        if (--t.left > 0) return;
        if (isOpen()) drawControls();
        long n = t.paid / Math.max(1, t.bet);
        Theme.send(viewer, Theme.MUTED.text(viewer, "Plinko: " + (n == 1 ? fmtMult(m) : n + " balls, best " + fmtMult(t.best)) + ". ").append(t.back > 0
                ? (t.back > t.paid ? Theme.WIN : Theme.GOLD).text(viewer, "You got " + Fmt.coins(t.back) + " coins back on " + Fmt.coins(t.paid) + ".")
                : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(t.paid) + " coins.")));
    }
}
