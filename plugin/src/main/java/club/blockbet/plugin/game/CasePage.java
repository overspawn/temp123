package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * One crate's page, like a case site: the crate and its price on top, its contents (best first, with the
 * chance of each) in the middle, and along the bottom how many to open and one big OPEN button.
 * Opening turns the middle into one reel per crate; they slow down and stop, and only the items you won
 * stay lit. Every sound plays to the player alone.
 */
public final class CasePage extends Menu {
    private static final int BACK = 0, CRATE = 4, BALANCE = 8, OPEN = 51, BATTLE = 53;
    private static final int[] QTY = {46, 47, 48, 49};
    private static final int[] CONTENTS = {20, 21, 23, 24, 29, 30, 32, 33};
    private final BlockBet plugin;
    private final int sel;
    private final Random rnd = new Random();
    private int qty = 1;
    private boolean busy;
    private Consumer<JsonObject> onPrize = it -> {};

    public CasePage(BlockBet plugin, Player p, int crate) {
        super(p, 6, Theme.ACCENT.text(p, "Crates").decoration(TextDecoration.BOLD, true));
        this.plugin = plugin; this.sel = crate;
        CratesMenu.dark(inv);
        CratesMenu.withCatalog(plugin, p, c -> { drawTop(); drawContents(); drawBottom(); });
    }

    /** Called with every item a reel lands on (the crate stand pops it out of its chest). */
    public CasePage onPrize(Consumer<JsonObject> c) { this.onPrize = c; return this; }

    private JsonObject crate() { return CratesMenu.crate(CratesMenu.KEYS[sel]); }
    private long price() { return crate().get("price").getAsLong(); }

    private void drawTop() {
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "All crates"), List.of()));
        inv.setItem(CRATE, Items.glow(Items.of(CratesMenu.ICONS[sel], Theme.TEXT.text(viewer, crate().get("name").getAsString()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.GOLD.text(viewer, Fmt.coins(price()) + " coins each"), Theme.MUTED.text(viewer, "Pays back 96% on average")))));
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer, Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    /** Middle: the 8 items, most valuable first, each with its value and chance. */
    private void drawContents() {
        for (int r = 1; r <= 4; r++) for (int c = 0; c < 9; c++) inv.setItem(r * 9 + c, Items.filler());
        List<JsonObject> items = new ArrayList<>();
        for (JsonElement e : crate().getAsJsonArray("items")) items.add(e.getAsJsonObject());
        items.sort((a, b) -> Long.compare(b.get("value").getAsLong(), a.get("value").getAsLong()));
        for (int i = 0; i < items.size() && i < CONTENTS.length; i++) {
            JsonObject it = items.get(i);
            double m = it.get("multiplier").getAsDouble();
            ItemStack s = Items.of(CratesMenu.material(it.get("key").getAsString()), CratesMenu.rarity(m).text(viewer, it.get("name").getAsString()).decoration(TextDecoration.BOLD, true), List.of(
                    Theme.GOLD.text(viewer, Fmt.coins(it.get("value").getAsLong()) + " coins"),
                    Theme.MUTED.text(viewer, CratesMenu.pct(it.get("chance").getAsDouble()) + " chance")));
            inv.setItem(CONTENTS[i], m >= 10 ? Items.glow(s) : s);
        }
        inv.setItem(13, Items.of(Material.PAPER, Theme.MUTED.text(viewer, "What's inside, best first"), List.of()));
    }

    private void drawBottom() {
        for (int i = 0; i < QTY.length; i++) {
            int n = i + 1;
            ItemStack s = Items.of(n == qty ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                    (n == qty ? Theme.WIN : Theme.TEXT).text(viewer, n + "x").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, "Open " + n + " at once")));
            s.setAmount(n);
            inv.setItem(QTY[i], n == qty ? Items.glow(s) : s);
        }
        inv.setItem(OPEN, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "OPENING..." : "OPEN " + qty + "x").decoration(TextDecoration.BOLD, true),
                List.of(Theme.GOLD.text(viewer, Fmt.coins(price() * qty) + " coins")))));
        inv.setItem(BATTLE, Items.of(Material.DIAMOND_SWORD, Theme.ACCENT.text(viewer, "Battle with this crate"), List.of(Theme.MUTED.text(viewer, "Bots or players"))));
    }

    @Override public void click(int slot, ClickType type) {
        if (CratesMenu.catalog == null || busy) return;
        for (int i = 0; i < QTY.length; i++) if (slot == QTY[i]) { qty = i + 1; viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); drawBottom(); return; }
        if (slot == BACK) new CratesMenu(plugin, viewer).open();
        else if (slot == BATTLE) new CrateBattleMenu(plugin, viewer, sel, 2, 3).open();
        else if (slot == OPEN) openCrates();
    }

    private void openCrates() {
        busy = true; drawBottom();
        JsonObject b = new JsonObject();
        b.addProperty("crate", CratesMenu.KEYS[sel]); b.addProperty("count", qty);
        plugin.api().then(plugin.api().post(viewer, "/bet/crates", b), this::spin,
                err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); drawBottom(); });
    }

    // ------------------------------------------------------------ reels
    /** Rows used for n reels, centred in rows 1-4. */
    private static int[] rows(int n) { return n == 1 ? new int[]{2} : n == 2 ? new int[]{2, 3} : n == 3 ? new int[]{1, 2, 3} : new int[]{1, 2, 3, 4}; }

    private void spin(JsonObject r) {
        JsonArray won = r.getAsJsonArray("items");
        int n = won.size();
        int[] rows = rows(n);
        for (int row = 1; row <= 4; row++) for (int c = 0; c < 9; c++) inv.setItem(row * 9 + c, Items.filler());
        inv.setItem(13, Items.of(Material.HOPPER, Theme.GOLD.text(viewer, "▼"), List.of()));
        // each reel: a strip of random items with the prize at the end; reel i stops a little after reel i-1
        List<List<ItemStack>> strips = new ArrayList<>();
        int[] steps = new int[n];
        for (int i = 0; i < n; i++) {
            steps[i] = 30 + i * 5;
            List<ItemStack> s = new ArrayList<>();
            for (int k = 0; k < steps[i] + 8; k++) s.add(CratesMenu.icon(viewer, CratesMenu.randomItem(crate(), rnd)));
            s.add(4 + steps[i], CratesMenu.icon(viewer, won.get(i).getAsJsonObject()));   // lands in the middle column
            strips.add(s);
        }
        tick(r, rows, strips, steps, 0);
    }

    /** One frame: every reel still moving shifts by one; the delay grows as the last reel nears its stop. */
    private void tick(JsonObject r, int[] rows, List<List<ItemStack>> strips, int[] steps, int frame) {
        JsonArray won = r.getAsJsonArray("items");
        boolean moving = false;
        for (int i = 0; i < rows.length; i++) {
            int off = Math.min(frame, steps[i]);
            if (frame <= steps[i]) {
                for (int c = 0; c < 9; c++) inv.setItem(rows[i] * 9 + c, strips.get(i).get(off + c));
                if (frame == steps[i]) landed(rows[i], won.get(i).getAsJsonObject());
                else moving = true;
            }
        }
        if (!moving) { done(r); return; }
        int left = steps[steps.length - 1] - frame;
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35f, 0.9f + Math.min(1f, frame / 40f));
        long delay = left > 14 ? 1 : left > 7 ? 2 : left > 3 ? 3 : 4;
        Bukkit.getScheduler().runTaskLater(plugin, () -> tick(r, rows, strips, steps, frame + 1), delay);
    }

    /** A reel stopped: dim everything but the prize in the middle. */
    private void landed(int row, JsonObject prize) {
        for (int c = 0; c < 9; c++) if (c != 4) inv.setItem(row * 9 + c, Items.filler());
        inv.setItem(row * 9 + 4, Items.glow(CratesMenu.icon(viewer, prize)));
        double m = prize.get("multiplier").getAsDouble();
        if (m >= 10) { viewer.playSound(viewer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f); viewer.playSound(viewer.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8f, 1f); }
        else if (m >= 2) viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
        else if (m >= 1) viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.6f);
        else viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.8f);
        onPrize.accept(prize);
    }

    private void done(JsonObject r) {
        long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
        inv.setItem(13, Items.of(Material.GOLD_INGOT, (payout > w ? Theme.WIN : Theme.GOLD).text(viewer, "Won " + Fmt.coins(payout) + " coins").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Paid " + Fmt.coins(w)))));
        Theme.send(viewer, Theme.MUTED.text(viewer, "Crates: paid " + Fmt.coins(w) + ", items worth ")
                .append((payout > w ? Theme.WIN : Theme.GOLD).text(viewer, Fmt.coins(payout) + " coins")).append(Theme.MUTED.text(viewer, " added to your balance.")));
        plugin.afterBet(viewer, "Crates", w, payout);
        busy = false;
        drawBottom(); drawTop();
        // back to the contents after a moment, unless another open started
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (!busy && isOpen()) drawContents(); }, 70L);
    }
}
