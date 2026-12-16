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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * /crates: open crates of items worth coins, alone or in a battle against house bots.
 *   row 2  the four crates          row 3  the reel (the item under the hoppers is yours)
 *   row 5  what is in the crate     row 6  back, how many, OPEN, seats, rounds, BATTLE BOTS, player battles
 * Every sound is played to the player only.
 */
public final class CratesMenu extends Menu {
    static final String[] KEYS = {"wood", "iron", "gold", "diamond"};
    static final Material[] ICONS = {Material.CHEST, Material.IRON_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK};
    private static final int[] CRATE_SLOTS = {10, 12, 14, 16};
    private static final int REEL = 18, MARK_TOP = 13, MARK_BOTTOM = 31, CONTENTS = 36,
            BACK = 45, COUNT = 46, OPEN = 47, SEATS = 49, ROUNDS = 50, BOTS = 51, PVP = 53, INFO = 4;
    static JsonObject catalog;                 // GET /crates, fetched once

    private final BlockBet plugin;
    private final Random rnd = new Random();
    private int sel, count = 1, seats = 2, rounds = 3;
    private boolean busy;
    private final ItemStack[] reel = new ItemStack[9];
    private String last = null;
    private Consumer<JsonObject> onPrize = it -> {};

    /** Called with every item the reel lands on (the crate stand pops it out of its chest). */
    public CratesMenu onPrize(Consumer<JsonObject> c) { this.onPrize = c; return this; }

    public CratesMenu(BlockBet plugin, Player p) { this(plugin, p, 0); }

    public CratesMenu(BlockBet plugin, Player p, int crate) {
        super(p, 6, Theme.ACCENT.text(p, "Crates").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  open, battle, win items").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.sel = Math.max(0, Math.min(3, crate));
        withCatalog(plugin, p, c -> { idleReel(); redraw(); });
    }

    /** Load the crate list (items, values, chances) once, then run `then`. */
    static void withCatalog(BlockBet plugin, Player p, Consumer<JsonObject> then) {
        if (catalog != null) { then.accept(catalog); return; }
        plugin.api().then(plugin.api().get(p, "/crates"), r -> { catalog = r; then.accept(r); },
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    static JsonObject crate(String key) {
        for (JsonElement e : catalog.getAsJsonArray("crates")) if (e.getAsJsonObject().get("key").getAsString().equals(key)) return e.getAsJsonObject();
        return null;
    }
    static int index(String key) { for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(key)) return i; return 0; }

    static Material material(String key) {
        Material m = Material.matchMaterial(key);
        return m == null ? Material.PAPER : m;
    }

    static Theme rarity(double mult) { return mult >= 10 ? Theme.GOLD : mult >= 2 ? Theme.ACCENT : mult >= 1 ? Theme.WIN : Theme.MUTED; }

    /** One item as a menu icon: name in its rarity colour, its value underneath. */
    static ItemStack icon(Player p, JsonObject it) {
        double m = it.get("multiplier").getAsDouble();
        ItemStack s = Items.of(material(it.get("key").getAsString()), rarity(m).text(p, it.get("name").getAsString()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.GOLD.text(p, Fmt.coins(it.get("value").getAsLong()) + " coins"), Theme.MUTED.text(p, Fmt.mult(m) + " the crate price")));
        return m >= 10 ? Items.glow(s) : s;
    }

    /** A random item, weighted by its chance (only for the spinning reel; results come from the server). */
    static JsonObject randomItem(JsonObject crate, Random rnd) {
        double x = rnd.nextDouble();
        JsonArray items = crate.getAsJsonArray("items");
        for (JsonElement e : items) { x -= e.getAsJsonObject().get("chance").getAsDouble(); if (x < 0) return e.getAsJsonObject(); }
        return items.get(0).getAsJsonObject();
    }

    private JsonObject current() { return crate(KEYS[sel]); }
    private long price() { return current().get("price").getAsLong(); }

    private void idleReel() { for (int i = 0; i < 9; i++) reel[i] = icon(viewer, randomItem(current(), rnd)); }

    private void redraw() {
        if (catalog == null) return;
        inv.clear();
        Items.frame(inv);
        inv.setItem(INFO, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "How crates work").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "Every item has a coin value and a fixed chance."),
                Theme.MUTED.text(viewer, "A crate returns 96% of its price on average."),
                Theme.MUTED.text(viewer, "Battles: everyone opens the same crates,"),
                Theme.MUTED.text(viewer, "the highest total takes every item (ties split)."),
                Theme.MUTED.text(viewer, "Provably fair with your own seeds."))));
        for (int i = 0; i < 4; i++) {
            JsonObject c = crate(KEYS[i]);
            ItemStack s = Items.of(ICONS[i], (i == sel ? Theme.GOLD : Theme.TEXT).text(viewer, c.get("name").getAsString()).decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, Fmt.coins(c.get("price").getAsLong()) + " coins"), Theme.MUTED.text(viewer, i == sel ? "Selected" : "Click to pick")));
            inv.setItem(CRATE_SLOTS[i], i == sel ? Items.glow(s) : s);
        }
        inv.setItem(MARK_TOP, Items.of(Material.HOPPER, Theme.GOLD.text(viewer, "Your item"), List.of()));
        inv.setItem(MARK_BOTTOM, Items.of(Material.HOPPER, Theme.GOLD.text(viewer, "Your item"), List.of()));
        for (int i = 0; i < 9; i++) inv.setItem(REEL + i, reel[i]);
        JsonArray items = current().getAsJsonArray("items");
        for (int i = 0; i < items.size() && i < 8; i++) {
            JsonObject it = items.get(i).getAsJsonObject();
            ItemStack s = icon(viewer, it);
            var meta = s.getItemMeta();
            List<Component> lore = new ArrayList<>(meta.lore());
            lore.add(Theme.TEXT.text(viewer, "Chance " + pct(it.get("chance").getAsDouble())));
            meta.lore(lore); s.setItemMeta(meta);
            inv.setItem(CONTENTS + i, s);
        }
        if (last != null) inv.setItem(CONTENTS + 8, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last open"), List.of(Theme.MUTED.text(viewer, last))));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        inv.setItem(COUNT, Items.of(Material.CHEST_MINECART, Theme.TEXT.text(viewer, "Open " + count + " at once").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Left-click +1, right-click -1 (1 to 5)"))));
        inv.setItem(OPEN, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "..." : "OPEN").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, count + " x " + current().get("name").getAsString()), Theme.GOLD.text(viewer, Fmt.coins(price() * count) + " coins")))));
        inv.setItem(SEATS, Items.of(Material.ARMOR_STAND, Theme.TEXT.text(viewer, seats + " seats").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "You and " + (seats - 1) + " bot" + (seats > 2 ? "s" : "")), Theme.MUTED.text(viewer, "Click to change (2 to 4)"))));
        inv.setItem(ROUNDS, Items.of(Material.CLOCK, Theme.TEXT.text(viewer, rounds + " round" + (rounds == 1 ? "" : "s")).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Crates each seat opens"), Theme.MUTED.text(viewer, "Left-click +1, right-click -1 (1 to 10)"))));
        inv.setItem(BOTS, Items.glow(Items.of(Material.SKELETON_SKULL, Theme.ACCENT.text(viewer, "BATTLE BOTS").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, seats + " seats, " + rounds + " x " + current().get("name").getAsString()),
                Theme.GOLD.text(viewer, "Costs " + Fmt.coins(price() * rounds) + " coins"),
                Theme.MUTED.text(viewer, "Highest total takes all " + seats + " seats' items")))));
        inv.setItem(PVP, Items.of(Material.DIAMOND_SWORD, Theme.TEXT.text(viewer, "Player battles").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Open or join a battle against players"), Theme.MUTED.text(viewer, "Paid coins only"))));
    }

    static String pct(double c) { return c >= 0.01 ? String.format(java.util.Locale.US, "%.2f%%", c * 100) : String.format(java.util.Locale.US, "%.3f%%", c * 100); }

    @Override public void click(int slot, ClickType type) {
        if (catalog == null || busy) return;
        boolean right = type.isRightClick();
        for (int i = 0; i < 4; i++) if (slot == CRATE_SLOTS[i]) { sel = i; idleReel(); tick(); redraw(); return; }
        switch (slot) {
            case BACK -> new CasinoMenu(plugin, viewer).open();
            case COUNT -> { count = Math.max(1, Math.min(5, count + (right ? -1 : 1))); tick(); redraw(); }
            case SEATS -> { seats = seats == 4 ? 2 : seats + 1; tick(); redraw(); }
            case ROUNDS -> { rounds = Math.max(1, Math.min(10, rounds + (right ? -1 : 1))); tick(); redraw(); }
            case OPEN -> open(count);
            case BOTS -> bots();
            case PVP -> new CrateBattleMenu(plugin, viewer, sel, seats, rounds).open();
            default -> {}
        }
    }

    private void tick() { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); }

    private void open(int n) {
        busy = true; redraw();
        JsonObject b = new JsonObject();
        b.addProperty("crate", KEYS[sel]); b.addProperty("count", n);
        plugin.api().then(plugin.api().post(viewer, "/bet/crates", b), r -> spinAll(r, r.getAsJsonArray("items"), 0),
                err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); redraw(); });
    }

    /** Spin the reel once per crate opened, then report. */
    private void spinAll(JsonObject r, JsonArray won, int i) {
        if (i >= won.size()) { finish(r); return; }
        spin(won.get(i).getAsJsonObject(), won.size() > 1 ? 22 : 34, () -> Bukkit.getScheduler().runTaskLater(plugin, () -> spinAll(r, won, i + 1), 12L));
    }

    /** Scroll a strip of random items left until `prize` sits under the hoppers; slows down at the end. */
    private void spin(JsonObject prize, int steps, Runnable then) {
        List<ItemStack> strip = new ArrayList<>();
        for (int i = 0; i < 9; i++) strip.add(reel[i]);
        for (int i = 0; i < steps - 1; i++) strip.add(icon(viewer, randomItem(current(), rnd)));
        strip.add(icon(viewer, prize));                                  // lands in the middle after `steps` shifts
        for (int i = 0; i < 4; i++) strip.add(icon(viewer, randomItem(current(), rnd)));
        step(strip, 0, steps, prize, then);
    }

    private void step(List<ItemStack> strip, int off, int steps, JsonObject prize, Runnable then) {
        for (int i = 0; i < 9; i++) reel[i] = strip.get(off + i);
        if (isOpen()) for (int i = 0; i < 9; i++) inv.setItem(REEL + i, reel[i]);
        float pitch = 0.8f + 1.2f * off / steps;
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, pitch);
        if (off >= steps) { landed(prize); then.run(); return; }
        int left = steps - off;
        long delay = left > 12 ? 1 : left > 6 ? 2 : left > 3 ? 3 : 5;
        Bukkit.getScheduler().runTaskLater(plugin, () -> step(strip, off + 1, steps, prize, then), delay);
    }

    private void landed(JsonObject prize) {
        onPrize.accept(prize);
        double m = prize.get("multiplier").getAsDouble();
        if (m >= 10) { viewer.playSound(viewer.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1.1f); viewer.playSound(viewer.getLocation(), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.8f, 1f); }
        else if (m >= 2) viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
        else if (m >= 1) viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.6f);
        else viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.8f);
        if (m >= 2) Theme.send(viewer, Theme.MUTED.text(viewer, "Crate: ").append(rarity(m).text(viewer, prize.get("name").getAsString()))
                .append(Theme.GOLD.text(viewer, " (" + Fmt.coins(prize.get("value").getAsLong()) + " coins)")));
    }

    private void finish(JsonObject r) {
        busy = false;
        long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
        last = "Paid " + Fmt.coins(w) + ", got " + Fmt.coins(payout);
        Theme.send(viewer, Theme.MUTED.text(viewer, "Crates: opened " + r.get("count").getAsInt() + " for " + Fmt.coins(w) + " coins, items worth ")
                .append((payout > w ? Theme.WIN : Theme.GOLD).text(viewer, Fmt.coins(payout) + " coins")).append(Theme.MUTED.text(viewer, " added to your balance.")));
        plugin.afterBet(viewer, "Crates", w, payout);
        if (isOpen()) redraw();
    }

    private void bots() {
        busy = true; redraw();
        JsonObject b = new JsonObject();
        b.addProperty("crate", KEYS[sel]); b.addProperty("seats", seats); b.addProperty("rounds", rounds);
        final int crate = sel, s = seats, rd = rounds;
        plugin.api().then(plugin.api().post(viewer, "/bet/crates/bots", b), r -> {
            busy = false;
            JsonArray players = new JsonArray();
            for (int i = 0; i < s; i++) {
                JsonObject pl = new JsonObject();
                pl.addProperty("seat", i); pl.addProperty("bot", i > 0);
                pl.addProperty("name", i == 0 ? viewer.getName() : "Bot " + i);
                if (i == 0) pl.addProperty("uuid", viewer.getUniqueId().toString());
                players.add(pl);
            }
            JsonObject result = new JsonObject();
            for (String k : List.of("pulls", "totals", "winners", "pot", "share")) result.add(k, r.get(k));
            new CrateBattleView(plugin, viewer, KEYS[crate], players, result, rd, () -> {
                long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
                plugin.afterBet(viewer, "Crates", w, payout);
            }, () -> new CratesMenu(plugin, viewer, crate).open()).start();
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); redraw(); });
    }
}
