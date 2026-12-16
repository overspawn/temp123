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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Crate battles against other players (paid coins only).
 *   rows 2-4  open battles: click to join; your own: left-click calls bots, right-click cancels
 *   row 5     the last finished battles: click to watch
 *   row 6     back, crate, seats, rounds, vs bots / vs players, START or CREATE, refresh
 */
public final class CrateBattleMenu extends Menu {
    private static final int OPEN0 = 9, RECENT0 = 36, BACK = 45, CRATE = 47, SEATS = 48, ROUNDS = 49, MODE = 50, CREATE = 51, REFRESH = 53;
    private static final Map<UUID, Long> WATCH = new HashMap<>();   // players waiting for their battle to fill
    private static BukkitTask watcher;

    private final BlockBet plugin;
    private int sel, seats, rounds;
    private JsonObject state;
    private final List<JsonObject> openList = new ArrayList<>(), recentList = new ArrayList<>();
    private BukkitTask refresher;
    private boolean busy, bots = true;

    public CrateBattleMenu(BlockBet plugin, Player p, int crate, int seats, int rounds) {
        super(p, 6, Theme.ACCENT.text(p, "Crate battles").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  players, paid coins").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin; this.sel = crate; this.seats = seats; this.rounds = rounds;
        CratesMenu.withCatalog(plugin, p, c -> load());
        refresher = Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (isOpen()) load(); else stop(); }, 60L, 60L);
    }

    private void stop() { if (refresher != null) { refresher.cancel(); refresher = null; } }
    @Override public void onClose() { stop(); }

    private void load() {
        plugin.api().then(plugin.api().get(viewer, "/crates/battles"), r -> { state = r; redraw(); }, err -> {});
    }

    private String crateName(String key) { return CratesMenu.crate(key).get("name").getAsString(); }
    private long price() { return CratesMenu.crate(CratesMenu.KEYS[sel]).get("price").getAsLong(); }

    private void redraw() {
        if (CratesMenu.catalog == null) return;
        inv.clear();
        CratesMenu.dark(inv);
        openList.clear(); recentList.clear();
        String me = viewer.getUniqueId().toString();
        if (state != null) {
            for (JsonElement e : state.getAsJsonArray("open")) if (openList.size() < 27) openList.add(e.getAsJsonObject());
            for (JsonElement e : state.getAsJsonArray("recent")) if (recentList.size() < 5) recentList.add(e.getAsJsonObject());
        }
        for (int i = 0; i < 27; i++) inv.setItem(OPEN0 + i, null);
        for (int i = 0; i < openList.size(); i++) {
            JsonObject b = openList.get(i);
            JsonArray pl = b.getAsJsonArray("players");
            boolean mine = isMine(b, me), in = contains(pl, me);
            List<Component> lore = new ArrayList<>();
            lore.add(Theme.MUTED.text(viewer, b.get("rounds").getAsInt() + " x " + crateName(b.get("crate").getAsString())));
            lore.add(Theme.GOLD.text(viewer, "Seat costs " + Fmt.coins(b.get("cost").getAsLong()) + " coins"));
            lore.add(Theme.MUTED.text(viewer, "Seats " + pl.size() + "/" + b.get("seats").getAsInt() + ": " + names(pl)));
            lore.add(Component.empty());
            if (mine) { lore.add(Theme.WIN.text(viewer, "Left-click: fill the empty seats with bots")); lore.add(Theme.LOSS.text(viewer, "Right-click: cancel (refund)")); }
            else if (in) lore.add(Theme.MUTED.text(viewer, "You are in. Waiting for players."));
            else lore.add(Theme.WIN.text(viewer, "Click to join"));
            inv.setItem(OPEN0 + i, Items.of(CratesMenu.ICONS[CratesMenu.index(b.get("crate").getAsString())],
                    (mine ? Theme.GOLD : Theme.TEXT).text(viewer, "Battle #" + b.get("id").getAsLong() + (mine ? " (yours)" : "")).decoration(TextDecoration.BOLD, true), lore));
        }
        if (openList.isEmpty()) inv.setItem(22, Items.of(Material.PAPER, Theme.MUTED.text(viewer, "No open battles. Create one below."), List.of()));
        for (int i = 0; i < recentList.size(); i++) {
            JsonObject b = recentList.get(i);
            JsonObject res = b.getAsJsonObject("result");
            String winner = b.getAsJsonArray("players").get(res.getAsJsonArray("winners").get(0).getAsInt()).getAsJsonObject().get("name").getAsString();
            inv.setItem(RECENT0 + i, Items.of(Material.FILLED_MAP, Theme.TEXT.text(viewer, "Battle #" + b.get("id").getAsLong() + ": " + winner + " won"), List.of(
                    Theme.MUTED.text(viewer, names(b.getAsJsonArray("players"))),
                    Theme.GOLD.text(viewer, "Pot " + Fmt.coins(res.get("pot").getAsLong()) + " coins"),
                    Theme.MUTED.text(viewer, "Seed " + b.get("seed").getAsString().substring(0, 12) + "..."),
                    Theme.WIN.text(viewer, "Click to watch"))));
        }
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back to crates"), List.of()));
        inv.setItem(CRATE, Items.of(CratesMenu.ICONS[sel], Theme.TEXT.text(viewer, crateName(CratesMenu.KEYS[sel])).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, Fmt.coins(price()) + " coins each"), Theme.MUTED.text(viewer, "Click to change"))));
        inv.setItem(SEATS, Items.of(Material.ARMOR_STAND, Theme.TEXT.text(viewer, seats == 2 ? "1v1" : seats == 3 ? "1v1v1" : "1v1v1v1").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, "Click to change (2 to 4 players)"))));
        inv.setItem(MODE, Items.of(bots ? Material.SKELETON_SKULL : Material.PLAYER_HEAD, Theme.TEXT.text(viewer, bots ? "vs bots" : "vs players").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, bots ? "Starts right away against house bots" : "Waits for players to join (paid coins)"), Theme.MUTED.text(viewer, "Click to switch"))));
        inv.setItem(ROUNDS, Items.of(Material.CLOCK, Theme.TEXT.text(viewer, rounds + " round" + (rounds == 1 ? "" : "s")).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Left-click +1, right-click -1 (1 to 10)"))));
        inv.setItem(CREATE, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "..." : bots ? "START" : "CREATE BATTLE").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(viewer, rounds + " x " + crateName(CratesMenu.KEYS[sel]) + " each"),
                Theme.GOLD.text(viewer, "Costs " + Fmt.coins(price() * rounds) + " coins"),
                Theme.MUTED.text(viewer, bots ? "Highest total takes every item" : "Refunded if nobody joins in 10 minutes")))));
        inv.setItem(REFRESH, Items.of(Material.SUNFLOWER, Theme.TEXT.text(viewer, "Refresh"), List.of()));
    }

    private static boolean isMine(JsonObject b, String me) {
        JsonArray pl = b.getAsJsonArray("players");
        return pl.size() > 0 && !pl.get(0).getAsJsonObject().get("uuid").isJsonNull() && pl.get(0).getAsJsonObject().get("uuid").getAsString().equals(me);
    }
    private static boolean contains(JsonArray pl, String me) {
        for (JsonElement e : pl) { JsonObject o = e.getAsJsonObject(); if (!o.get("uuid").isJsonNull() && o.get("uuid").getAsString().equals(me)) return true; }
        return false;
    }
    private static String names(JsonArray pl) {
        List<String> n = new ArrayList<>();
        for (JsonElement e : pl) n.add(e.getAsJsonObject().get("name").isJsonNull() ? "Player" : e.getAsJsonObject().get("name").getAsString());
        return String.join(", ", n);
    }

    @Override public void click(int slot, ClickType type) {
        if (CratesMenu.catalog == null || busy) return;
        boolean right = type.isRightClick();
        String me = viewer.getUniqueId().toString();
        if (slot >= OPEN0 && slot < OPEN0 + openList.size()) {
            JsonObject b = openList.get(slot - OPEN0);
            long id = b.get("id").getAsLong();
            if (isMine(b, me)) act(right ? "/crates/battle/cancel" : "/crates/battle/bots", id);
            else if (!contains(b.getAsJsonArray("players"), me)) act("/crates/battle/join", id);
            return;
        }
        if (slot >= RECENT0 && slot < RECENT0 + recentList.size()) { stop(); watch(plugin, viewer, recentList.get(slot - RECENT0), this::reopen); return; }
        switch (slot) {
            case BACK -> { stop(); new CratesMenu(plugin, viewer).open(); }
            case MODE -> { bots = !bots; ding(); redraw(); }
            case CRATE -> { sel = (sel + 1) % 4; ding(); redraw(); }
            case SEATS -> { seats = seats == 4 ? 2 : seats + 1; ding(); redraw(); }
            case ROUNDS -> { rounds = Math.max(1, Math.min(10, rounds + (right ? -1 : 1))); ding(); redraw(); }
            case CREATE -> create();
            case REFRESH -> { ding(); load(); }
            default -> {}
        }
    }

    private void ding() { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); }
    private void reopen() { new CrateBattleMenu(plugin, viewer, sel, seats, rounds).open(); }

    private void create() {
        if (bots) { botBattle(); return; }
        busy = true; redraw();
        JsonObject b = new JsonObject();
        b.addProperty("crate", CratesMenu.KEYS[sel]); b.addProperty("seats", seats); b.addProperty("rounds", rounds);
        plugin.api().then(plugin.api().post(viewer, "/crates/battle/create", b), r -> {
            busy = false;
            Theme.send(viewer, Theme.MUTED.text(viewer, "Battle #" + r.get("id").getAsLong() + " is open. You'll see it play out when the seats fill."));
            await(plugin, viewer, r.get("id").getAsLong());
            plugin.profiles().refresh(viewer);
            load();
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); redraw(); });
    }

    /** A battle against house bots: settled at once, then played back. */
    private void botBattle() {
        busy = true; redraw();
        JsonObject b = new JsonObject();
        b.addProperty("crate", CratesMenu.KEYS[sel]); b.addProperty("seats", seats); b.addProperty("rounds", rounds);
        final String key = CratesMenu.KEYS[sel];
        final int rd = rounds, s = seats;
        plugin.api().then(plugin.api().post(viewer, "/bet/crates/bots", b), r -> {
            busy = false; stop();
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
            new CrateBattleView(plugin, viewer, key, players, result, rd,
                    () -> plugin.afterBet(viewer, "Crates", r.get("wager").getAsLong(), r.get("payout").getAsLong()), this::reopen).start();
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); redraw(); });
    }

    private void act(String path, long id) {
        busy = true;
        JsonObject b = new JsonObject();
        b.addProperty("id", id);
        plugin.api().then(plugin.api().post(viewer, path, b), r -> {
            busy = false;
            plugin.profiles().refresh(viewer);
            String status = r.get("status").getAsString();
            if ("done".equals(status)) { WATCH.remove(viewer.getUniqueId()); stop(); watch(plugin, viewer, r, this::reopen); }
            else if ("refunded".equals(status)) { WATCH.remove(viewer.getUniqueId()); Theme.send(viewer, Theme.MUTED.text(viewer, "Battle cancelled, your coins are back.")); load(); }
            else { await(plugin, viewer, id); Theme.send(viewer, Theme.MUTED.text(viewer, "You joined battle #" + id + ". Waiting for the other seats.")); load(); }
        }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); load(); });
    }

    /** Play a finished battle for this player. */
    static void watch(BlockBet plugin, Player p, JsonObject battle, Runnable back) {
        CratesMenu.withCatalog(plugin, p, c -> {
            boolean seated = contains(battle.getAsJsonArray("players"), p.getUniqueId().toString());
            new CrateBattleView(plugin, p, battle.get("crate").getAsString(), battle.getAsJsonArray("players"), battle.getAsJsonObject("result"),
                    battle.get("rounds").getAsInt(), seated ? () -> plugin.profiles().refresh(p) : null, back).start();
        });
    }

    /** Remember that this player waits for a battle; it plays for them when it is done. */
    static void await(BlockBet plugin, Player p, long id) {
        WATCH.put(p.getUniqueId(), id);
        if (watcher != null) return;
        watcher = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (WATCH.isEmpty()) { watcher.cancel(); watcher = null; return; }
            for (Map.Entry<UUID, Long> e : new ArrayList<>(WATCH.entrySet())) {
                Player pl = Bukkit.getPlayer(e.getKey());
                if (pl == null) { WATCH.remove(e.getKey()); continue; }
                plugin.api().then(plugin.api().get(pl, "/crates/battle", "id", String.valueOf(e.getValue())), r -> {
                    String st = r.get("status").getAsString();
                    if ("open".equals(st) || !WATCH.containsKey(pl.getUniqueId())) return;
                    WATCH.remove(pl.getUniqueId());
                    if ("refunded".equals(st)) { Theme.send(pl, Theme.MUTED.text(pl, "Nobody filled battle #" + e.getValue() + " in time: your coins are back.")); plugin.profiles().refresh(pl); return; }
                    pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.8f);
                    Theme.send(pl, Theme.ACCENT.text(pl, "Battle #" + e.getValue() + " is full. Here it goes!"));
                    watch(plugin, pl, r, () -> new CratesMenu(plugin, pl).open());
                }, err -> {});
            }
        }, 40L, 40L);
    }
}
