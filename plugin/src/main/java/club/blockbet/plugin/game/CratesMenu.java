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
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * /crates: the lobby, like a case site's front page. Four crates in a row (price and top prize on each),
 * Battles below. Clicking a crate opens its own page (CasePage) with the reel, contents and Open button.
 * Also holds the shared crate helpers (catalog, icons, colours).
 */
public final class CratesMenu extends Menu {
    static final String[] KEYS = {"wood", "iron", "gold", "diamond"};
    static final Material[] ICONS = {Material.CHEST, Material.IRON_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK};
    private static final int[] CRATE_SLOTS = {10, 12, 14, 16};
    private static final int BACK = 18, BATTLES = 22, INFO = 4, BALANCE = 26;
    static JsonObject catalog;                 // GET /crates, fetched once

    private final BlockBet plugin;

    public CratesMenu(BlockBet plugin, Player p) {
        super(p, 3, Theme.ACCENT.text(p, "Crates").decoration(TextDecoration.BOLD, true));
        this.plugin = plugin;
        dark(inv);
        withCatalog(plugin, p, c -> draw());
    }

    /** Plain dark background: nothing but the things you can click stands out. */
    static void dark(Inventory inv) { for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, Items.filler()); }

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
                List.of(Theme.GOLD.text(p, Fmt.coins(it.get("value").getAsLong()) + " coins")));
        return m >= 10 ? Items.glow(s) : s;
    }

    /** A random item, weighted by its chance (only for spinning reels; results come from the server). */
    static JsonObject randomItem(JsonObject crate, Random rnd) {
        double x = rnd.nextDouble();
        JsonArray items = crate.getAsJsonArray("items");
        for (JsonElement e : items) { x -= e.getAsJsonObject().get("chance").getAsDouble(); if (x < 0) return e.getAsJsonObject(); }
        return items.get(0).getAsJsonObject();
    }

    static JsonObject best(JsonObject crate) {
        JsonObject b = null;
        for (JsonElement e : crate.getAsJsonArray("items")) if (b == null || e.getAsJsonObject().get("value").getAsLong() > b.get("value").getAsLong()) b = e.getAsJsonObject();
        return b;
    }

    static String pct(double c) { return c >= 0.01 ? String.format(java.util.Locale.US, "%.2f%%", c * 100) : String.format(java.util.Locale.US, "%.3f%%", c * 100); }

    private void draw() {
        inv.setItem(INFO, Items.of(Material.BOOK, Theme.TEXT.text(viewer, "How crates work").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "Every item is worth coins, paid to you"),
                Theme.MUTED.text(viewer, "the moment it lands. Each crate pays"),
                Theme.MUTED.text(viewer, "back 96% of its price on average."))));
        for (int i = 0; i < 4; i++) {
            JsonObject c = crate(KEYS[i]), top = best(c);
            inv.setItem(CRATE_SLOTS[i], Items.of(ICONS[i], Theme.TEXT.text(viewer, c.get("name").getAsString()).decoration(TextDecoration.BOLD, true), List.of(
                    Theme.GOLD.text(viewer, Fmt.coins(c.get("price").getAsLong()) + " coins"),
                    Theme.MUTED.text(viewer, "Top prize: ").append(Theme.GOLD.text(viewer, top.get("name").getAsString() + " (" + Fmt.coins(top.get("value").getAsLong()) + ")")),
                    Component.empty(),
                    Theme.WIN.text(viewer, "Click to open"))));
        }
        inv.setItem(BATTLES, Items.glow(Items.of(Material.DIAMOND_SWORD, Theme.ACCENT.text(viewer, "Battles").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, "Everyone opens the same crates,"),
                Theme.MUTED.text(viewer, "the highest total takes it all."),
                Theme.MUTED.text(viewer, "Play bots or other players.")))));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer, Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    @Override public void click(int slot, ClickType type) {
        if (catalog == null) return;
        for (int i = 0; i < 4; i++) if (slot == CRATE_SLOTS[i]) { viewer.playSound(viewer.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.5f, 1.2f); new CasePage(plugin, viewer, i).open(); return; }
        if (slot == BATTLES) new CrateBattleMenu(plugin, viewer, 0, 2, 3).open();
        else if (slot == BACK) new CasinoMenu(plugin, viewer).open();
    }

    static List<Component> lines(Player p, String... s) { List<Component> l = new ArrayList<>(); for (String x : s) l.add(Theme.MUTED.text(p, x)); return l; }
}
