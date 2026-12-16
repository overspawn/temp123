package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.VipRooms;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.map.MapPalette;
import org.bukkit.util.EulerAngle;

/**
 * Live blackjack: a dealer behind the table and five seats in front of it, all playing against the same
 * dealer hand (backend: src/games/livebj.js). Click the green spot in front of a seat to bet there; when
 * betting closes the dealer deals, every seat acts in turn (menu or chat buttons), then the dealer plays.
 * Inside a VIP room the room's minimum bet and tier apply.
 *
 *   z=-1  five chairs (x -2..2)
 *   z=0   the betting spots (x -2..2, green wool; yellow = whose turn it is), dark oak ends
 *   z=1   felt
 *   z=2   the dealer
 *   z=3   5 x 2 screen (x -2..2, y 2..3) over a dark oak back; z=4 wall
 */
public final class LiveBlackjackTable extends Station {
    private static final int SEATS = 5;
    private static final long REVEAL_MS = 380;
    /** Who sits where, so the chat buttons know the table. */
    private static final Map<UUID, LiveBlackjackTable> SEATED = new HashMap<>();

    private final Screen screen;
    private ArmorStand dealer;
    private Holo sign;
    private JsonObject state;
    private long stateAt, lastDraw, lastReveal, lastSettled = -1;
    private long shownRound = -1, liveRound = -1;   // results only for rounds this table saw being played
    private final Map<String, Integer> shown = new HashMap<>();
    private String turnKey = "";
    /** The admin or dealer hosting the table. No host: the table is closed to new bets. */
    private UUID host;
    private String hostName;

    public LiveBlackjackTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "livebj", origin, facing);
        screen = new Screen(this, -2, 3, 3, 5, 2);   // y 2..3: above the dealer's head, nothing in front of it
    }

    @Override protected void layout() {
        for (int x = -3; x <= 3; x++) {
            boolean end = Math.abs(x) == 3;
            set(x, 0, 0, end ? Material.DARK_OAK_LOG : Material.GREEN_WOOL);
            set(x, 0, 1, end ? Material.DARK_OAK_LOG : Material.GREEN_WOOL);
        }
        for (int x = -2; x <= 2; x++) seat(x, 0, -1);
        // behind the dealer: a low counter (y 0), then open space and the screen on a dark wall
        for (int x = -2; x <= 2; x++) { set(x, 0, 3, Material.DARK_OAK_SLAB); set(x, 1, 3, Material.AIR); set(x, 2, 3, Material.AIR); set(x, 3, 3, Material.AIR); }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -2; x <= 2; x++) { set(x, 0, 4, Material.BLACK_TERRACOTTA); set(x, 1, 4, Material.BLACK_TERRACOTTA); }
        for (int y = 0; y <= 4; y++) { set(-3, y, 3, Material.QUARTZ_PILLAR); set(3, y, 3, Material.QUARTZ_PILLAR); }
        for (int x = -2; x <= 2; x++) set(x, 4, 3, x == 0 ? Material.GOLD_BLOCK : Material.DARK_OAK_PLANKS);
    }

    // ------------------------------------------------------------ rules of this table
    private VipRooms.Room room() { return plugin.rooms() == null ? null : plugin.rooms().at(loc(0, 1, 0)); }
    private long minBet() {
        VipRooms.Room r = room();
        long base = Fmt.units(plugin.getConfig().getDouble("live-blackjack.min-bet", 1));
        return Math.max(base, r == null ? 0 : r.minBet);
    }

    private JsonObject round() { return state == null || !state.has("round") || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round"); }
    private String status() { JsonObject r = round(); return r == null ? "none" : r.get("status").getAsString(); }
    private JsonObject seatOf(int n) {
        JsonObject r = round();
        if (r == null) return null;
        for (JsonElement e : r.getAsJsonArray("seats")) if (e.getAsJsonObject().get("seat").getAsInt() == n) return e.getAsJsonObject();
        return null;
    }
    private JsonObject seatOf(Player p) {
        JsonObject r = round();
        if (r == null) return null;
        for (JsonElement e : r.getAsJsonArray("seats")) if (e.getAsJsonObject().get("uuid").getAsString().equals(p.getUniqueId().toString())) return e.getAsJsonObject();
        return null;
    }
    private boolean showingResult() {
        JsonObject r = round();
        return r != null && "done".equals(status()) && r.get("doneAgoMs").getAsLong() + (System.currentTimeMillis() - stateAt) < 9000;
    }

    // ------------------------------------------------------------ clicks
    @Override public void click(Player p, Block b, boolean left) {
        if (p.getUniqueId().equals(host)) { hostButtons(p); return; }
        boolean live = "betting".equals(status()) || "playing".equals(status());
        if (host == null && !(live && seatOf(p) != null)) {
            Theme.send(p, Theme.MUTED.text(p, "This table is closed. It opens when a dealer is hosting it."));
            return;
        }
        int seat = 0;
        for (int x = -2; x <= 2; x++) if (at(x, 0, 0).equals(b)) seat = x + 3;
        JsonObject mine = seatOf(p);
        String st = status();
        if ("playing".equals(st)) {
            JsonObject turn = round().getAsJsonObject("turn");
            if (mine != null && turn != null && turn.get("seat").getAsInt() == mine.get("seat").getAsInt()) { actionMenu(p); return; }
            Theme.send(p, Theme.MUTED.text(p, mine != null ? "Wait for your turn: the seat lights up yellow." : "A hand is being played. Pick a seat for the next one when it ends."));
            return;
        }
        if ("betting".equals(st) && mine != null) {
            BetMenu.confirm(p, "Leave the table?", Theme.MUTED.text(p, "Your " + Fmt.coins(mine.get("wager").getAsLong()) + " coins come back"), "LEAVE", () -> post(p, "/table/livebj/leave", new JsonObject())).open();
            return;
        }
        if (seat == 0) { Theme.send(p, Theme.MUTED.text(p, "Click one of the green spots on the table to sit there.")); return; }
        if (seatOf(seat) != null && "betting".equals(st)) { Theme.send(p, Theme.MUTED.text(p, "That seat is taken. Pick another green spot.")); return; }
        final int s = seat;
        long min = minBet();
        new BetMenu(plugin, p, "Seat " + seat + "  ·  min " + Fmt.coins(min), List.of(), null, null, "BET", (pl, c, set, w) -> placeBet(pl, s, w)).open();
    }

    /** Last seat and bet per player, for the REBET button. */
    private static final Map<UUID, long[]> LAST_BET = new HashMap<>();
    private static final Map<UUID, LiveBlackjackTable> LAST_TABLE = new HashMap<>();

    private void placeBet(Player pl, int s, long w) {
        long min = minBet();
        VipRooms.Room room = room();
        if (host == null) { Theme.send(pl, Theme.MUTED.text(pl, "This table is closed. It opens when a dealer is hosting it.")); return; }
        if (w < min) { Theme.send(pl, Theme.LOSS.text(pl, "The minimum bet at this table is " + Fmt.coins(min) + " coins.")); return; }
        JsonObject body = new JsonObject();
        body.addProperty("station", id); body.addProperty("seat", s); body.addProperty("wager", w);
        body.addProperty("minWager", min);
        body.addProperty("bjPays", room != null ? 2.5 : 2.2);   // lounge tables pay 3:2
        if (room != null && !plugin.rooms().staff(pl)) body.addProperty("minTier", room.tier);
        plugin.api().then(plugin.api().post(pl, "/table/livebj/bet", body), r -> {
            SEATED.put(pl.getUniqueId(), this);
            LAST_BET.put(pl.getUniqueId(), new long[]{s, w}); LAST_TABLE.put(pl.getUniqueId(), this);
            onState(r);
            pl.playSound(pl.getLocation(), Sound.BLOCK_CHAIN_PLACE, 0.8f, 1.4f);
            world.spawnParticle(Particle.HAPPY_VILLAGER, loc(s - 3, 1.1, 0), 6, 0.2, 0.05, 0.2, 0);
            Theme.send(pl, Theme.WIN.text(pl, "You're in seat " + s + " with " + Fmt.coins(w) + " coins. ").append(Theme.MUTED.text(pl, "Cards are dealt when betting closes.")));
            Player h = host == null ? null : Bukkit.getPlayer(host);
            if (h != null) Theme.send(h, Theme.MUTED.text(h, pl.getName() + " sat at seat " + s + " with " + Fmt.coins(w) + " coins."));
        }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
    }

    /** Same seat and bet as last hand (or the first free seat). */
    private void rebet(Player p) {
        long[] last = LAST_BET.get(p.getUniqueId());
        if (last == null) { Theme.send(p, Theme.MUTED.text(p, "Click a green spot to bet.")); return; }
        if ("playing".equals(status())) { Theme.send(p, Theme.MUTED.text(p, "A hand is being played: rebet when it ends.")); return; }
        int seat = (int) last[0];
        if ("betting".equals(status()) && seatOf(seat) != null) { seat = 0; for (int n = 1; n <= SEATS && seat == 0; n++) if (seatOf(n) == null) seat = n; }
        if (seat == 0) { Theme.send(p, Theme.MUTED.text(p, "Every seat is taken.")); return; }
        placeBet(p, seat, Math.max(last[1], minBet()));
    }

    private void post(Player p, String path, JsonObject body) {
        body.addProperty("station", id);
        plugin.api().then(plugin.api().post(p, path, body), r -> { onState(r); lastPollMs = 0; },
                err -> Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))));
    }

    private void act(Player p, String action) {
        JsonObject b = new JsonObject(); b.addProperty("action", action);
        post(p, "/table/livebj/act", b);
    }

    /** /livebj hit|stand|double|split|leave from the chat buttons. */
    public static void command(Player p, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("rebet")) {
            LiveBlackjackTable lt = LAST_TABLE.get(p.getUniqueId());
            if (lt == null) Theme.send(p, Theme.MUTED.text(p, "Click a green spot at a live blackjack table to bet."));
            else lt.rebet(p);
            return;
        }
        LiveBlackjackTable t = SEATED.get(p.getUniqueId());
        if (t == null || args.length == 0) { Theme.send(p, Theme.MUTED.text(p, "You aren't seated at a live blackjack table.")); return; }
        String a = args[0].toLowerCase();
        if (a.equals("leave")) t.post(p, "/table/livebj/leave", new JsonObject());
        else if (List.of("hit", "stand", "double", "split").contains(a)) t.act(p, a);
    }

    private void actionMenu(Player p) {
        JsonObject r = round(), me = seatOf(p);
        if (r == null || me == null) return;
        JsonArray hands = me.getAsJsonArray("hands");
        JsonObject h = hands.get(me.get("active").getAsInt()).getAsJsonObject();
        String cards = String.join(" ", strings(h.getAsJsonArray("cards")));
        String up = r.getAsJsonObject("dealer").getAsJsonArray("cards").get(0).getAsString();
        boolean[] o = options(me);
        boolean dbl = o[0], spl = o[1];
        new Menu(p, 3, Theme.ACCENT.text(p, "Your hand: " + h.get("total").getAsInt() + "  ·  dealer shows " + up).decoration(TextDecoration.BOLD, true)) {
            {
                inv.setItem(4, Items.of(Material.PAPER, Theme.TEXT.text(p, cards + "  =  " + h.get("total").getAsInt()).decoration(TextDecoration.BOLD, true),
                        List.of(Theme.MUTED.text(p, "Bet " + Fmt.coins(h.get("bet").getAsLong()) + " coins"), Theme.MUTED.text(p, "Dealer shows " + up))));
                inv.setItem(19, Items.glow(Items.of(Material.LIME_WOOL, Theme.WIN.text(p, "HIT").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(p, "Take another card")))));
                inv.setItem(21, Items.of(Material.RED_WOOL, Theme.LOSS.text(p, "STAND").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(p, "Keep this hand"))));
                inv.setItem(23, dbl ? Items.of(Material.GOLD_BLOCK, Theme.GOLD.text(p, "DOUBLE").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(p, "Double the bet, take one card")))
                        : Items.of(Material.GRAY_DYE, Theme.MUTED.text(p, "Double"), List.of(Theme.MUTED.text(p, "Only on your first two cards"))));
                inv.setItem(25, spl ? Items.of(Material.DIAMOND_BLOCK, Theme.ACCENT.text(p, "SPLIT").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(p, "Play the pair as two hands")))
                        : Items.of(Material.GRAY_DYE, Theme.MUTED.text(p, "Split"), List.of(Theme.MUTED.text(p, "Only with a pair, once"))));
                Items.frame(inv);
            }
            @Override public void click(int slot, ClickType type) {
                String a = slot == 19 ? "hit" : slot == 21 ? "stand" : slot == 23 && dbl ? "double" : slot == 25 && spl ? "split" : null;
                if (a == null) return;
                viewer.closeInventory();
                act(viewer, a);
            }
        }.open();
    }

    private static int value(String card) {
        String r = card.substring(0, card.length() - 1);
        return r.equals("A") ? 1 : r.matches("10|J|Q|K") ? 10 : Integer.parseInt(r);
    }
    /** [can double, can split] for this seat's current hand (worked out here: the polled view is someone else's). */
    private static boolean[] options(JsonObject seat) {
        JsonArray hands = seat.getAsJsonArray("hands");
        JsonArray c = hands.get(seat.get("active").getAsInt()).getAsJsonObject().getAsJsonArray("cards");
        boolean two = c.size() == 2;
        return new boolean[]{two, two && hands.size() == 1 && value(c.get(0).getAsString()) == value(c.get(1).getAsString())};
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : a) out.add(e.isJsonNull() ? "?" : e.getAsString());
        return out;
    }

    // ------------------------------------------------------------ state
    private void onState(JsonObject s) {
        state = s; stateAt = System.currentTimeMillis();
        JsonObject r = round();
        if (r == null) return;
        long rid = r.get("id").getAsLong();
        if (rid != shownRound) { shownRound = rid; shown.clear(); }
        for (JsonElement e : r.getAsJsonArray("seats")) {
            JsonObject x = e.getAsJsonObject();
            Player p = Bukkit.getPlayer(UUID.fromString(x.get("uuid").getAsString()));
            if (p != null && "open".equals(x.get("status").getAsString())) SEATED.put(p.getUniqueId(), this);
        }
        // whose turn
        JsonObject turn = r.has("turn") && !r.get("turn").isJsonNull() ? r.getAsJsonObject("turn") : null;
        String key = turn == null ? "" : rid + ":" + turn.get("seat").getAsInt() + ":" + turn.get("hand").getAsInt() + ":" + handSize(turn);
        if (!key.equals(turnKey)) {
            turnKey = key;
            if (turn != null) yourTurn(seatOf(turn.get("seat").getAsInt()));
        }
        if ("betting".equals(status()) || "playing".equals(status())) liveRound = rid;
        if ("done".equals(status()) && rid != lastSettled && rid == liveRound) { lastSettled = rid; Bukkit.getScheduler().runTaskLater(plugin, () -> results(r), 30L); }
    }

    private int handSize(JsonObject turn) {
        JsonObject s = seatOf(turn.get("seat").getAsInt());
        if (s == null) return 0;
        return s.getAsJsonArray("hands").get(turn.get("hand").getAsInt()).getAsJsonObject().getAsJsonArray("cards").size();
    }

    private void yourTurn(JsonObject seat) {
        if (seat == null) return;
        Player p = Bukkit.getPlayer(UUID.fromString(seat.get("uuid").getAsString()));
        if (p == null) return;
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.9f, 1.6f);
        p.showTitle(Title.title(Theme.GOLD.text(p, "YOUR TURN"), Theme.MUTED.text(p, "click your spot, or the buttons in chat"),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ofMillis(300))));
        boolean[] o = options(seat);
        boolean dbl = o[0], spl = o[1];
        Component line = Component.text("   ").append(button(p, "HIT", Theme.WIN, "hit")).append(Component.text("  ")).append(button(p, "STAND", Theme.LOSS, "stand"));
        if (dbl) line = line.append(Component.text("  ")).append(button(p, "DOUBLE", Theme.GOLD, "double"));
        if (spl) line = line.append(Component.text("  ")).append(button(p, "SPLIT", Theme.ACCENT, "split"));
        p.sendMessage(line);
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && p.getOpenInventory().getTopInventory().getSize() <= 5 && seatOf(p) != null) actionMenu(p); }, 12L);
    }

    private static Component button(Player p, String label, Theme t, String action) {
        return t.text(p, "[" + label + "]").decoration(TextDecoration.BOLD, true).clickEvent(ClickEvent.runCommand("/livebj " + action));
    }

    private void results(JsonObject r) {
        String dealerLine = "Dealer: " + String.join(" ", strings(r.getAsJsonObject("dealer").getAsJsonArray("cards"))) + " = " + r.getAsJsonObject("dealer").get("total").getAsInt();
        for (JsonElement e : r.getAsJsonArray("seats")) {
            JsonObject x = e.getAsJsonObject();
            UUID u = UUID.fromString(x.get("uuid").getAsString());
            SEATED.remove(u);
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            long w = x.get("wager").getAsLong(), pay = x.get("payout").getAsLong();
            boolean bj = false;
            for (JsonElement h : x.getAsJsonArray("hands")) bj |= "blackjack".equals(h.getAsJsonObject().get("result").getAsString());
            Theme.send(p, Theme.MUTED.text(p, dealerLine + ". ").append(pay == w ? Theme.TEXT.text(p, "Push: your " + Fmt.coins(w) + " coins come back.") : result(p, w, pay)));
            p.playSound(p.getLocation(), pay > w ? (bj ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP) : pay == w ? Sound.BLOCK_NOTE_BLOCK_HAT : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 1.1f);
            if (pay > w) world.spawnParticle(bj ? Particle.TOTEM_OF_UNDYING : Particle.HAPPY_VILLAGER, loc(x.get("seat").getAsInt() - 3, 1.3, 0), bj ? 30 : 10, 0.2, 0.2, 0.2, 0.1);
            plugin.afterBet(p, "Blackjack", w, pay);
            if (host != null) {
                Component again = Component.text("   ").append(Theme.WIN.text(p, "[REBET " + Fmt.coins(w) + "]").decoration(TextDecoration.BOLD, true)
                        .clickEvent(ClickEvent.runCommand("/livebj rebet")));
                if (hostName != null && pay > w) again = again.append(Component.text("   ")).append(Theme.GOLD.text(p, "[TIP " + hostName.toUpperCase() + "]")
                        .clickEvent(ClickEvent.suggestCommand("/tip " + hostName + " ")));
                p.sendMessage(again);
            }
        }
        Player h = host == null ? null : Bukkit.getPlayer(host);
        if (h != null) {
            long staked = 0, paid = 0;
            for (JsonElement e : r.getAsJsonArray("seats")) { staked += e.getAsJsonObject().get("wager").getAsLong(); paid += e.getAsJsonObject().get("payout").getAsLong(); }
            Theme.send(h, Theme.MUTED.text(h, dealerLine + ". Hand over: ").append(staked >= paid ? Theme.WIN.text(h, "house +" + Fmt.coins(staked - paid)) : Theme.LOSS.text(h, "house -" + Fmt.coins(paid - staked))));
            hostButtons(h);
        }
    }

    // ------------------------------------------------------------ live info on the action bar
    private long lastHud;
    private String handText(JsonObject seat, int shownCards) {
        JsonArray hands = seat.getAsJsonArray("hands");
        if (hands.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (int h = 0; h < hands.size(); h++) {
            JsonObject hand = hands.get(h).getAsJsonObject();
            List<String> cs = strings(hand.getAsJsonArray("cards"));
            int v = visible(seat.get("seat").getAsInt() + ":" + h, cs.size());
            parts.add(String.join(" ", cs.subList(0, v)) + (v == cs.size() ? " = " + hand.get("total").getAsInt() : ""));
        }
        return String.join("  |  ", parts);
    }

    private void hud(long now) {
        if (now - lastHud < 500) return;
        lastHud = now;
        JsonObject r = round();
        String st = status();
        long age = System.currentTimeMillis() - stateAt;
        Player h = host == null ? null : Bukkit.getPlayer(host);
        if (r == null || !("betting".equals(st) || "playing".equals(st))) {
            if (h != null) h.sendActionBar(Theme.MUTED.text(h, "Hosting " + id + ": waiting for the first bet"));
            return;
        }
        String up = "";
        JsonArray dc = r.getAsJsonObject("dealer").getAsJsonArray("cards");
        if (!dc.isEmpty() && visible("dealer", dc.size()) > 0) up = dc.get(0).getAsString();
        JsonObject turn = "playing".equals(st) ? r.getAsJsonObject("turn") : null;
        long left = turn != null ? Math.max(0, turn.get("msLeft").getAsLong() - age) : Math.max(0, r.get("closesInMs").getAsLong() - age);
        long onTable = 0; int seats = 0;
        for (JsonElement e : r.getAsJsonArray("seats")) {
            JsonObject x = e.getAsJsonObject();
            seats++; onTable += x.get("wager").getAsLong();
            Player p = Bukkit.getPlayer(UUID.fromString(x.get("uuid").getAsString()));
            if (p == null) continue;
            boolean mine = turn != null && turn.get("seat").getAsInt() == x.get("seat").getAsInt();
            Component bar = "betting".equals(st)
                    ? Theme.GOLD.text(p, "Seat " + x.get("seat").getAsInt() + "  ·  bet " + Fmt.coins(x.get("wager").getAsLong()) + "  ·  cards in " + secs(left))
                    : Theme.TEXT.text(p, "You: " + handText(x, 0) + (up.isEmpty() ? "" : "   Dealer shows " + up) + "   ")
                    .append(mine ? Theme.GOLD.text(p, "YOUR TURN " + secs(left)) : Theme.MUTED.text(p, turn == null ? "" : "seat " + turn.get("seat").getAsInt() + " to act"));
            p.sendActionBar(bar);
        }
        if (h != null) {
            if ("betting".equals(st)) h.sendActionBar(Theme.GOLD.text(h, seats + " seat" + (seats == 1 ? "" : "s") + "  ·  " + Fmt.coins(onTable) + " on the table  ·  cards in " + secs(left) + "  ·  click the table for DEAL NOW"));
            else if (turn != null) {
                JsonObject s = seatOf(turn.get("seat").getAsInt());
                h.sendActionBar(Theme.TEXT.text(h, "Seat " + turn.get("seat").getAsInt() + " " + (s == null ? "" : s.get("name").getAsString()) + ": " + (s == null ? "" : handText(s, 0)) + "   ")
                        .append(Theme.GOLD.text(h, secs(left))));
            }
        }
    }

    // ------------------------------------------------------------ tick
    /** Tables built before the screen moved down still have item frames one block higher: take them off once. */
    private boolean oldFramesGone;
    private void removeOldFrames() {
        if (oldFramesGone || !loc(0, 3, 3).isChunkLoaded()) return;
        oldFramesGone = true;
        for (int x = -2; x <= 2; x++)
            for (org.bukkit.entity.Entity e : world.getNearbyEntities(loc(x, 1.5, 3), 0.4, 0.3, 0.4))
                if (e instanceof org.bukkit.entity.ItemFrame) e.remove();
        // a table built by an older version still has blocks where the screen hangs now: rebuild it once
        boolean stale = at(0, 0, 3).getType() != Material.DARK_OAK_SLAB;
        for (int x = -2; x <= 2 && !stale; x++) for (int y = 1; y <= 3; y++) if (!at(x, y, 3).getType().isAir()) stale = true;
        if (stale) { build(); plugin.getLogger().info("Rebuilt live blackjack table " + id + " to the new layout."); }
    }

    @Override public void tick(long now) {
        removeOldFrames();
        screen.ensure();
        checkHost();
        if (host == null) ensureDealer(); else if (dealer != null) { dealer.remove(); dealer = null; }
        String st = status();
        poll(now, "playing".equals(st) || "betting".equals(st) ? 400 : 1500, "/table/livebj", this::onState, "station", id);
        // betting spots: green free, lime taken, yellow = whose turn
        JsonObject turn = "playing".equals(st) ? round().getAsJsonObject("turn") : null;
        boolean live = "betting".equals(st) || "playing".equals(st) || showingResult();
        for (int n = 1; n <= SEATS; n++) {
            Material m = turn != null && turn.get("seat").getAsInt() == n ? Material.YELLOW_WOOL : live && seatOf(n) != null ? Material.LIME_WOOL : Material.GREEN_WOOL;
            paint(n - 3, 0, 0, m);
        }
        if (now - lastReveal >= REVEAL_MS && revealNext()) {
            lastReveal = now;
            world.playSound(loc(0, 1, 1), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.2f);
            Player h = host == null ? null : Bukkit.getPlayer(host);
            if (h != null) h.swingMainHand();
            lastDraw = 0;
        }
        hud(now);
        if (now - lastDraw > 250) { lastDraw = now; draw(now); }
        sign();
    }

    /** Show the next dealt card (round-robin, like a real deal: every seat, then the dealer, again). */
    private boolean revealNext() {
        JsonObject r = round();
        if (r == null || "betting".equals(status())) return false;
        String best = null; int bestShown = Integer.MAX_VALUE;
        List<String> keys = new ArrayList<>();
        Map<String, Integer> total = new HashMap<>();
        for (JsonElement e : r.getAsJsonArray("seats")) {
            JsonObject x = e.getAsJsonObject();
            JsonArray hands = x.getAsJsonArray("hands");
            for (int h = 0; h < hands.size(); h++) {
                String k = x.get("seat").getAsInt() + ":" + h;
                keys.add(k); total.put(k, hands.get(h).getAsJsonObject().getAsJsonArray("cards").size());
            }
        }
        keys.add("dealer"); total.put("dealer", r.getAsJsonObject("dealer").getAsJsonArray("cards").size());
        for (String k : keys) {
            int s = shown.getOrDefault(k, 0);
            if (s < total.get(k) && s < bestShown) { best = k; bestShown = s; }
        }
        if (best == null) return false;
        shown.merge(best, 1, Integer::sum);
        lookAt(best);
        cardSound(best);
        return true;
    }

    /** The player whose hand got the card hears it; a bust or 21 gets its own sound and a puff on the table. */
    private void cardSound(String key) {
        if (key.equals("dealer")) return;
        String[] k = key.split(":");
        JsonObject seat = seatOf(Integer.parseInt(k[0]));
        if (seat == null) return;
        JsonObject hand = seat.getAsJsonArray("hands").get(Integer.parseInt(k[1])).getAsJsonObject();
        int n = hand.getAsJsonArray("cards").size();
        Player p = Bukkit.getPlayer(UUID.fromString(seat.get("uuid").getAsString()));
        if (p == null || shown.getOrDefault(key, 0) < n) { if (p != null) p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.4f); return; }
        int total = hand.get("total").getAsInt();
        Location spot = loc(Integer.parseInt(k[0]) - 3, 1.1, 0);
        if (total > 21) { p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.8f, 0.9f); world.spawnParticle(Particle.SMOKE, spot, 12, 0.2, 0.1, 0.2, 0.01); }
        else if (total == 21) { p.playSound(p.getLocation(), n == 2 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1.4f); world.spawnParticle(Particle.HAPPY_VILLAGER, spot, 12, 0.2, 0.1, 0.2, 0); }
        else p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.4f);
    }

    private int visible(String key, int actual) { return Math.min(actual, shown.getOrDefault(key, 0)); }

    // ------------------------------------------------------------ host (a real dealer)
    /** Admins (op or the config's admins list), the blockbet.dealer permission, or the config's dealers list. */
    public static boolean canHost(BlockBet plugin, Player p) {
        String u = p.getUniqueId().toString();
        return p.isOp() || p.hasPermission("blockbet.dealer")
                || plugin.getConfig().getStringList("admins").stream().anyMatch(u::equalsIgnoreCase)
                || plugin.getConfig().getStringList("dealers").stream().anyMatch(u::equalsIgnoreCase);
    }
    private static boolean isAdmin(BlockBet plugin, Player p) {
        return p.isOp() || plugin.getConfig().getStringList("admins").stream().anyMatch(p.getUniqueId().toString()::equalsIgnoreCase);
    }

    private static LiveBlackjackTable hosting(BlockBet plugin, Player p) {
        for (Station s : plugin.stations().all()) if (s instanceof LiveBlackjackTable t && p.getUniqueId().equals(t.host)) return t;
        return null;
    }

    private void startHosting(Player p) {
        host = p.getUniqueId(); hostName = p.getName();
        if (dealer != null) { dealer.remove(); dealer = null; }
        Location spot = loc(0, 0, 2);
        spot.setDirection(loc(0, 0, -1).toVector().subtract(spot.toVector()));
        p.teleport(spot);
        Theme.send(p, Theme.WIN.text(p, "You're hosting " + id + ". ").append(Theme.MUTED.text(p, "Players can bet now. Betting closes by itself after the timer, or when you deal. You can't bet at your own table.")));
        hostButtons(p);
        for (Player o : world.getPlayers()) if (!o.equals(p) && o.getLocation().distanceSquared(loc(0, 0, 0)) < 40 * 40)
            Theme.send(o, Theme.GOLD.text(o, "Live blackjack is open: " + p.getName() + " is dealing" + (room() == null ? "." : " in the " + room().label() + ".")));
    }

    private void stopHosting(String why) {
        Player p = host == null ? null : Bukkit.getPlayer(host);
        host = null; hostName = null;
        if (p != null) Theme.send(p, Theme.MUTED.text(p, "You stopped hosting " + id + (why == null ? "." : ": " + why + ".") + " Hands already dealt finish by themselves."));
    }

    private void checkHost() {
        if (host == null) return;
        Player p = Bukkit.getPlayer(host);
        if (p == null) { stopHosting(null); return; }
        if (!p.getWorld().equals(world) || p.getLocation().distanceSquared(loc(0, 0, 2)) > 12 * 12) stopHosting("you walked away from the table");
    }

    private void lastCall(Player h) {
        for (Player o : world.getPlayers()) if (o.getLocation().distanceSquared(loc(0, 0, 0)) < 16 * 16) {
            o.showTitle(Title.title(Theme.GOLD.text(o, "LAST CALL"), Theme.MUTED.text(o, "click a green spot to get in on this hand"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ofMillis(300))));
            o.playSound(o.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.9f, 1.2f);
        }
    }

    private void hurry(Player h) {
        JsonObject r = round();
        if (r == null || !"playing".equals(status())) { Theme.send(h, Theme.MUTED.text(h, "Nobody is acting right now.")); return; }
        JsonObject s = seatOf(r.getAsJsonObject("turn").get("seat").getAsInt());
        Player p = s == null ? null : Bukkit.getPlayer(UUID.fromString(s.get("uuid").getAsString()));
        if (p == null) { Theme.send(h, Theme.MUTED.text(h, "That player isn't online: their hand stands when the timer runs out.")); return; }
        p.showTitle(Title.title(Theme.GOLD.text(p, "YOUR MOVE"), Theme.MUTED.text(p, "the dealer is waiting"), Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(300))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1.8f);
        Theme.send(h, Theme.MUTED.text(h, "Nudged " + p.getName() + "."));
    }

    private void hostButtons(Player p) {
        p.sendMessage(Component.text("   ")
                .append(Theme.WIN.text(p, "[DEAL NOW]").decoration(TextDecoration.BOLD, true).clickEvent(ClickEvent.runCommand("/dealer deal")))
                .append(Component.text("   "))
                .append(Theme.GOLD.text(p, "[LAST CALL]").decoration(TextDecoration.BOLD, true).clickEvent(ClickEvent.runCommand("/dealer lastcall")))
                .append(Component.text("   "))
                .append(Theme.ACCENT.text(p, "[HURRY]").decoration(TextDecoration.BOLD, true).clickEvent(ClickEvent.runCommand("/dealer hurry")))
                .append(Component.text("   "))
                .append(Theme.LOSS.text(p, "[STOP HOSTING]").decoration(TextDecoration.BOLD, true).clickEvent(ClickEvent.runCommand("/dealer off"))));
    }

    /**
     * /dealer            start hosting the live blackjack table you're standing at (or stop)
     * /dealer deal       close betting and deal now
     * /dealer off        stop hosting
     * /dealer add|remove <player>, /dealer list   (admins) who has the dealer rank
     */
    public static void dealerCommand(BlockBet plugin, Player p, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase();
        if (sub.equals("add") || sub.equals("remove") || sub.equals("list")) {
            if (!isAdmin(plugin, p)) { Theme.send(p, Theme.LOSS.text(p, "Only admins can change who is a dealer.")); return; }
            List<String> list = new ArrayList<>(plugin.getConfig().getStringList("dealers"));
            if (sub.equals("list")) {
                List<String> names = new ArrayList<>();
                for (String u : list) { var op = Bukkit.getOfflinePlayer(UUID.fromString(u)); names.add(op.getName() == null ? u : op.getName()); }
                Theme.send(p, Theme.TEXT.text(p, names.isEmpty() ? "No dealers yet (admins can always deal). Add one with /dealer add <player>." : "Dealers: " + String.join(", ", names)));
                return;
            }
            if (args.length < 2) { Theme.send(p, Theme.MUTED.text(p, "Usage: /dealer " + sub + " <player>")); return; }
            Player t = Bukkit.getPlayerExact(args[1]);
            String u = t != null ? t.getUniqueId().toString() : null;
            if (u == null) for (String x : list) { var op = Bukkit.getOfflinePlayer(UUID.fromString(x)); if (args[1].equalsIgnoreCase(op.getName())) u = x; }
            if (u == null) { Theme.send(p, Theme.LOSS.text(p, args[1] + " must be online to be " + (sub.equals("add") ? "added." : "found."))); return; }
            if (sub.equals("add")) { if (!list.contains(u)) list.add(u); } else list.remove(u);
            plugin.getConfig().set("dealers", list);
            plugin.saveConfig();
            Theme.send(p, Theme.WIN.text(p, args[1] + (sub.equals("add") ? " can now host live blackjack." : " is no longer a dealer.")));
            if (t != null) plugin.profiles().refresh(t);   // name tag: [Dealer] or back to their VIP tier
            if (t != null && sub.equals("add")) Theme.send(t, Theme.GOLD.text(t, "You're a dealer now: stand at a live blackjack table and type /dealer to host it."));
            if (sub.equals("remove")) { for (Station s : plugin.stations().all()) if (s instanceof LiveBlackjackTable lt && lt.host != null && lt.host.toString().equals(u) && (t == null || !canHost(plugin, t))) lt.stopHosting("your dealer rank was removed"); }
            return;
        }
        if (!canHost(plugin, p)) { Theme.send(p, Theme.LOSS.text(p, "Only admins and dealers can host live blackjack.")); return; }
        LiveBlackjackTable mine = hosting(plugin, p);
        if (sub.equals("lastcall") || sub.equals("hurry")) {
            if (mine == null) { Theme.send(p, Theme.MUTED.text(p, "You aren't hosting a table. Stand at one and type /dealer.")); return; }
            if (sub.equals("lastcall")) mine.lastCall(p); else mine.hurry(p);
            return;
        }
        if (sub.equals("deal")) {
            if (mine == null) { Theme.send(p, Theme.MUTED.text(p, "You aren't hosting a table. Stand at one and type /dealer.")); return; }
            JsonObject body = new JsonObject(); body.addProperty("station", mine.id);
            plugin.api().then(plugin.api().post(p, "/table/livebj/deal", body), r -> { mine.onState(r); mine.lastPollMs = 0; },
                    err -> Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))));
            return;
        }
        if (mine != null && (sub.equals("off") || sub.isEmpty())) { mine.stopHosting(null); return; }
        if (sub.equals("off")) { Theme.send(p, Theme.MUTED.text(p, "You aren't hosting a table.")); return; }
        LiveBlackjackTable best = null; double bd = 10 * 10;
        for (Station s : plugin.stations().all()) if (s instanceof LiveBlackjackTable t && t.world.equals(p.getWorld())) {
            double d = p.getLocation().distanceSquared(t.loc(0, 0, 0));
            if (d < bd) { bd = d; best = t; }
        }
        if (best == null) { Theme.send(p, Theme.MUTED.text(p, "Stand at a live blackjack table, then type /dealer.")); return; }
        if (best.host != null && Bukkit.getPlayer(best.host) != null) { Theme.send(p, Theme.LOSS.text(p, best.hostName + " is already hosting this table.")); return; }
        if (best.seatOf(p) != null) { Theme.send(p, Theme.LOSS.text(p, "You have a bet at this table: finish that hand first.")); return; }
        best.startHosting(p);
    }

    // ------------------------------------------------------------ dealer
    private void ensureDealer() {
        if (dealer != null && dealer.isValid()) return;
        Location l = loc(0, 0, 2);
        if (!l.isChunkLoaded()) return;
        l.setDirection(loc(0, 0, -1).toVector().subtract(l.toVector()));
        dealer = world.spawn(l, ArmorStand.class, a -> {
            a.setPersistent(false); a.setInvulnerable(true); a.setGravity(false); a.setArms(true); a.setBasePlate(false);
            a.customName(Component.text("Dealer", net.kyori.adventure.text.format.NamedTextColor.GOLD)); a.setCustomNameVisible(true);
            String skin = plugin.getConfig().getString("live-blackjack.dealer-skin", "");
            @SuppressWarnings("deprecation")
            ItemStack head = skin.isBlank() ? new ItemStack(Material.PLAYER_HEAD) : Items.head(Bukkit.getOfflinePlayer(skin), Component.text("Dealer"), List.of());
            a.getEquipment().setHelmet(head);
            a.getEquipment().setChestplate(leather(Material.LEATHER_CHESTPLATE, Color.fromRGB(20, 20, 24)));
            a.getEquipment().setLeggings(leather(Material.LEATHER_LEGGINGS, Color.fromRGB(20, 20, 24)));
            a.getEquipment().setBoots(leather(Material.LEATHER_BOOTS, Color.fromRGB(10, 10, 10)));
            for (EquipmentSlot s : EquipmentSlot.values()) a.addEquipmentLock(s, ArmorStand.LockType.REMOVING_OR_CHANGING);
            a.setRightArmPose(new EulerAngle(Math.toRadians(-40), 0, 0));
            a.setLeftArmPose(new EulerAngle(Math.toRadians(-40), 0, 0));
        });
    }

    private static ItemStack leather(Material m, Color c) {
        ItemStack it = new ItemStack(m);
        LeatherArmorMeta meta = (LeatherArmorMeta) it.getItemMeta();
        meta.setColor(c); it.setItemMeta(meta);
        return it;
    }

    /** Turn the dealer's head toward whoever gets the card, and flick the dealing arm. */
    private void lookAt(String key) {
        if (dealer == null) return;
        double yaw = key.equals("dealer") ? 0 : -(Integer.parseInt(key.split(":")[0]) - 3) * 0.35;
        dealer.setHeadPose(new EulerAngle(Math.toRadians(key.equals("dealer") ? 25 : 10), yaw, 0));
        dealer.setRightArmPose(new EulerAngle(Math.toRadians(-75), yaw, 0));
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (dealer != null) dealer.setRightArmPose(new EulerAngle(Math.toRadians(-40), 0, 0)); }, 5L);
    }

    private void sign() {
        if (sign == null) sign = new Holo(loc(0, 5.6, 3));
        VipRooms.Room r = room();
        sign.set(List.of(
                host == null ? Component.text("CLOSED: waiting for a dealer", net.kyori.adventure.text.format.NamedTextColor.RED)
                        : Component.text("Your dealer: " + hostName, net.kyori.adventure.text.format.NamedTextColor.WHITE),
                Component.text("LIVE BLACKJACK", net.kyori.adventure.text.format.NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true),
                Component.text((r == null ? "" : r.label() + "  ·  blackjack pays 3:2  ·  ") + "min " + Fmt.coins(minBet()) + " coins", net.kyori.adventure.text.format.NamedTextColor.GRAY)));
    }

    // ------------------------------------------------------------ screen (640 x 256)
    @SuppressWarnings("deprecation")
    private static byte rgb(int r, int g, int b) { return MapPalette.matchColor(r, g, b); }
    private static final byte FELT = rgb(0, 106, 0), FELT_DARK = rgb(0, 66, 0), CARD = rgb(255, 255, 255), BACK = rgb(150, 30, 40), INK = rgb(25, 25, 30);
    private static final int CW = 30, CH = 42;   // card size on the screen
    private static final String[] HEART = {".X.X.", "XXXXX", "XXXXX", ".XXX.", "..X.."}, DIAMOND = {"..X..", ".XXX.", "XXXXX", ".XXX.", "..X.."},
            SPADE = {"..X..", ".XXX.", "XXXXX", "XXXXX", "..X.."}, CLUB = {".XXX.", ".XXX.", "XXXXX", "XXXXX", "..X.."};

    private void card(int x, int y, String c) {
        screen.fill(x, y, CW, CH, INK);
        if (c == null) { screen.fill(x + 1, y + 1, CW - 2, CH - 2, BACK); screen.fill(x + 5, y + 5, CW - 10, CH - 10, rgb(190, 60, 70)); return; }
        screen.fill(x + 1, y + 1, CW - 2, CH - 2, CARD);
        char suit = c.charAt(c.length() - 1);
        String rank = c.substring(0, c.length() - 1);
        boolean red = suit == 'H' || suit == 'D';
        byte col = red ? Screen.RED : INK;
        screen.text(rank, x + 3, y + 3, 2, col);
        String[] pip = suit == 'H' ? HEART : suit == 'D' ? DIAMOND : suit == 'S' ? SPADE : CLUB;
        for (int r = 0; r < 5; r++) for (int k = 0; k < 5; k++) if (pip[r].charAt(k) == 'X') screen.fill(x + 8 + k * 3, y + 22 + r * 3, 3, 3, col);
    }

    private void cards(int x, int y, List<String> cs, int step) {
        for (int i = 0; i < cs.size(); i++) card(x + i * step, y, cs.get(i));
    }

    private void draw(long now) {
        screen.fill(0, 0, screen.width, screen.height, FELT);
        screen.fill(0, 0, screen.width, 20, Screen.BLACK);
        screen.text("LIVE BLACKJACK", 8, 4, 2, Screen.GOLD);
        VipRooms.Room room = room();
        String rl = (room == null ? "" : room.label().toUpperCase() + "   ") + "MIN " + Fmt.coins(minBet()) + "   BLACKJACK PAYS " + (room == null ? "6:5" : "3:2");
        screen.text(rl, screen.width - 8 - Screen.textWidth(rl, 1), 7, 1, Screen.MUTED);
        JsonObject r = round();
        String st = status();
        boolean live = "betting".equals(st) || "playing".equals(st) || showingResult();
        long age = System.currentTimeMillis() - stateAt;
        // dealer
        screen.textCentered(host == null ? "DEALER" : "DEALER  " + hostName.toUpperCase(), 320, 26, 1, Screen.MUTED);
        if (r != null && live && !"betting".equals(st)) {
            List<String> dc = strings(r.getAsJsonObject("dealer").getAsJsonArray("cards"));
            int v = visible("dealer", dc.size());
            List<String> show = new ArrayList<>();
            for (int i = 0; i < v; i++) show.add("?".equals(dc.get(i)) ? null : dc.get(i));
            cards(320 - (v * 34) / 2, 36, show, 34);
            boolean hidden = dc.contains("?") || v < dc.size();
            if (v > 0) screen.text(hidden ? "?" : String.valueOf(r.getAsJsonObject("dealer").get("total").getAsInt()), 320 + (v * 34) / 2 + 8, 50, 2, Screen.WHITE);
        }
        // status line
        String line; byte lc = Screen.WHITE;
        if ((r == null || !live) && host == null) { line = "TABLE CLOSED: WAITING FOR A DEALER"; lc = Screen.RED; }
        else if (r == null || !live) { line = "PLACE YOUR BETS: CLICK A GREEN SPOT"; lc = Screen.GOLD; }
        else if ("betting".equals(st)) { line = "BETS CLOSE IN " + secs(Math.max(0, r.get("closesInMs").getAsLong() - age)) + "   CLICK A GREEN SPOT TO JOIN"; lc = Screen.GOLD; }
        else if ("playing".equals(st)) {
            JsonObject t = r.getAsJsonObject("turn"); JsonObject s = seatOf(t.get("seat").getAsInt());
            line = "SEAT " + t.get("seat").getAsInt() + "  " + (s == null ? "" : s.get("name").getAsString().toUpperCase()) + "  TO ACT  " + secs(Math.max(0, t.get("msLeft").getAsLong() - age));
        } else {
            int d = r.getAsJsonObject("dealer").get("total").getAsInt();
            line = d > 21 ? "DEALER BUSTS" : "DEALER HAS " + d;
        }
        screen.textCentered(line, 320, 82, Screen.textWidth(line, 2) <= 620 ? 2 : 1, lc);
        // seats
        for (int n = 1; n <= SEATS; n++) {
            int x0 = (n - 1) * 128 + 2, y0 = 100;
            JsonObject s = live ? seatOf(n) : null;
            boolean turnHere = "playing".equals(st) && r.getAsJsonObject("turn").get("seat").getAsInt() == n;
            screen.fill(x0, y0, 124, 154, turnHere ? Screen.GOLD : FELT_DARK);
            screen.fill(x0 + 2, y0 + 2, 120, 150, FELT_DARK);
            screen.text("SEAT " + n, x0 + 6, y0 + 5, 1, Screen.MUTED);
            if (s == null) { screen.textCentered("OPEN", x0 + 62, y0 + 60, 2, rgb(60, 130, 80)); continue; }
            String name = s.get("name").getAsString();
            screen.text(name.length() > 14 ? name.substring(0, 14) : name, x0 + 6, y0 + 17, 1, Screen.WHITE);
            screen.text(Fmt.coins(s.get("wager").getAsLong()), x0 + 6, y0 + 29, 1, Screen.GOLD);
            JsonArray hands = s.getAsJsonArray("hands");
            for (int h = 0; h < hands.size(); h++) {
                JsonObject hand = hands.get(h).getAsJsonObject();
                List<String> cs = strings(hand.getAsJsonArray("cards"));
                int v = visible(n + ":" + h, cs.size());
                int y = y0 + 36 + h * 56;
                cards(x0 + 6, y, cs.subList(0, v), Math.min(22, cs.size() > 1 ? 84 / (cs.size() - 1) : 22));
                if (v == cs.size() && v > 0) {
                    String tot = String.valueOf(hand.get("total").getAsInt());
                    byte tc = hand.get("total").getAsInt() > 21 ? Screen.RED : Screen.WHITE;
                    int ts = hands.size() > 1 ? 1 : 2;
                    screen.text(tot, x0 + 6, y + CH + 3, ts, tc);
                    if (turnHere && h == s.get("active").getAsInt() && hands.size() > 1) screen.text("<", x0 + 26, y + CH + 3, 1, Screen.GOLD);
                }
            }
            if ("done".equals(st)) {
                long w = s.get("wager").getAsLong(), pay = s.get("payout").getAsLong();
                String res = pay > w ? "+" + Fmt.coins(pay - w) : pay == w ? "PUSH" : "LOSE";
                boolean bj = false;
                for (JsonElement h : hands) bj |= "blackjack".equals(h.getAsJsonObject().get("result").getAsString());
                if (bj) res = "BLACKJACK";
                screen.fill(x0 + 2, y0 + 130, 120, 22, pay > w ? rgb(30, 120, 60) : pay == w ? Screen.PANEL : rgb(120, 30, 40));
                boolean big = Screen.textWidth(res, 2) <= 116;
                screen.textCentered(res, x0 + 62, y0 + (big ? 134 : 138), big ? 2 : 1, Screen.WHITE);
            } else if (turnHere) {
                long left = Math.max(0, r.getAsJsonObject("turn").get("msLeft").getAsLong() - age);
                long full = plugin.getConfig().getLong("live-blackjack.turn-sec", 20) * 1000;
                screen.fill(x0 + 4, y0 + 146, (int) (116 * Math.min(1.0, left / (double) full)), 4, left < 5000 ? Screen.RED : Screen.GOLD);
            }
        }
        screen.show();
    }

    @Override public void removeHolos() {
        screen.remove();
        if (dealer != null) { dealer.remove(); dealer = null; }
        if (sign != null) { sign.remove(); sign = null; }
    }
}
