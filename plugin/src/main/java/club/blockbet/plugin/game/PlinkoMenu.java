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
    private static final int BALANCE = 0, RISK = 2, DROP_POINT = 4, DROP = 6, HISTORY = 8, BINS = 36, BACK = 45, INFO = 53;

    private final BlockBet plugin;
    private final WagerControl wager;
    private int risk = 1;
    private boolean dropping;
    private int landed = -1;
    private final List<String> history = new ArrayList<>();

    public PlinkoMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Plinko").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  drop the ball").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { drawControls(); drawBoard(-1, -1); open(); });
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        inv.setItem(DROP_POINT, Items.of(Material.HOPPER, Theme.GOLD.text(p, "▼"), List.of()));
        inv.setItem(INFO, Items.of(Material.BOOK, Theme.TEXT.text(p, "How it works"), List.of(
                Theme.MUTED.text(p, "The ball bounces left or right 16 times."),
                Theme.MUTED.text(p, "Edge bins are rare and pay big;"),
                Theme.MUTED.text(p, "the middle is common and pays less."),
                Theme.MUTED.text(p, "Higher risk = bigger edges, smaller middle."),
                Theme.MUTED.text(p, "Every path is provably fair: /fair"))));
        drawBoard(-1, -1);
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

    /** Board rows 1-3 (slots 9-35) with pegs; the ball at (row, col) if row >= 0; bins on row 4. */
    private void drawBoard(int ballRow, int ballCol) {
        for (int r = 1; r <= 3; r++) for (int c = 0; c < 9; c++) {
            ItemStack it = (r == ballRow && c == ballCol)
                    ? Items.of(Material.SNOWBALL, Theme.TEXT.text(viewer, "Ball"), List.of())
                    : (c + r) % 2 == 0 ? Items.of(Material.WHITE_STAINED_GLASS_PANE, Component.text(" "), List.of()) : Items.filler();
            inv.setItem(r * 9 + c, it);
        }
        for (int c = 0; c < 9; c++) {
            int[] bs = binsOf(c);
            boolean hit = (landed >= 0 && slotOf(landed) == c) || (ballRow == 4 && c == ballCol);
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
        inv.setItem(DROP, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, dropping ? "Dropping..." : "DROP").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " coins, " + RISKS.get(risk) + " risk")))));
        List<Component> lore = new ArrayList<>();
        for (String h : history) lore.add(Theme.TEXT.text(viewer, h));
        if (lore.isEmpty()) lore.add(Theme.MUTED.text(viewer, "No drops yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last drops"), lore));
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { if (!dropping) new CasinoMenu(plugin, viewer).open(); return; }
        if (dropping) return;
        if (wager.click(slot, type)) { drawControls(); drawBoard(-1, -1); return; }
        if (slot == RISK) { risk = (risk + 1) % 3; landed = -1; viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); drawControls(); drawBoard(-1, -1); return; }
        if (slot == DROP) drop();
    }

    private void drop() {
        dropping = true; landed = -1;
        drawControls();
        JsonObject b = new JsonObject();
        b.addProperty("risk", RISKS.get(risk));
        b.addProperty("wager", wager.wager());
        final long bet = wager.wager();
        plugin.api().then(plugin.api().post(viewer, "/bet/plinko", b), r -> animate(1, 0, r, bet),
                err -> { dropping = false; drawControls(); Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    /** Menu column for the ball after k bounces with `rights` rights: x = 2*rights - k runs -16..16, squeezed into columns 0..8. */
    static int column(int k, int rights) { return Math.max(0, Math.min(8, 4 + (int) Math.round((2 * rights - k) / 4.0))); }

    private void animate(int k, int rights, JsonObject r, long bet) {
        JsonArray path = r.getAsJsonArray("path");
        if (k <= ROWS) {
            int nr = rights + path.get(k - 1).getAsInt();
            int row = k == ROWS ? 4 : Math.min(3, 1 + (k - 1) * 3 / ROWS); // bounces spread over rows 1-3, the last one lands in a bin
            if (isOpen()) {
                drawBoard(row, k == ROWS ? slotOf(nr) : column(k, nr));
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 0.9f + k * 0.05f);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> animate(k + 1, nr, r, bet), 2L);
            return;
        }
        dropping = false;
        int bin = r.get("bin").getAsInt();
        double m = r.get("multiplier").getAsDouble();
        long payout = r.get("payout").getAsLong();
        landed = bin;
        history.add(0, fmtMult(m) + "  " + (payout >= bet ? "+" : "-") + Fmt.coins(Math.abs(payout - bet)));
        if (history.size() > 8) history.remove(history.size() - 1);
        if (isOpen()) { drawBoard(-1, -1); drawControls(); balance(); }
        boolean won = payout > bet;
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, won ? 1.2f : 0.7f);
        Theme.send(viewer, Theme.MUTED.text(viewer, "Plinko: " + fmtMult(m) + ". ").append(payout > 0
                ? (won ? Theme.WIN : Theme.GOLD).text(viewer, "You got " + Fmt.coins(payout) + " coins back on " + Fmt.coins(bet) + ".")
                : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(bet) + " coins.")));
        plugin.afterBet(viewer, "Plinko", bet, payout);
    }
}
