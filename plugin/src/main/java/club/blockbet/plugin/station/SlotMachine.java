package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Slot machine: the 5 x 5 tumble slots played on the machine's own screen. Click the emerald, pick
 * SPIN or BONUS BUY and a wager; the menu closes and the spin plays out on the screen in front of you
 * (anyone walking past can watch). Sounds play to the player alone. Others wait their turn in a queue.
 *
 * The screen: the 5 x 5 grid on the left, and on the right who is playing, free spins left, the bonus
 * multiplier, this spin's win and the total.
 */
public final class SlotMachine extends Station {
    private static final int BUY_COST = 100;
    private static final String[] LETTER = {"C", "R", "L", "I", "G", "E", "D", "A", "*"};
    private static final byte[] COL = {Screen.GRID, Screen.RED, Screen.BLUE, Screen.WHITE, Screen.GOLD, Screen.GREEN, Screen.CYAN, Screen.PINK, Screen.PURPLE};
    private static final int CELL = 44, GX = 8, GY = 28;

    /** One picture on the screen, from `at` ms into the play. */
    private record Shot(long at, JsonArray grid, Set<Integer> lit, boolean popped, int spinsLeft, int mult, long spinWin, long total, String banner, Sound sound, float pitch) {}
    private static final class Play { UUID player; String name; long wager, bet, payout; JsonObject r; long start; List<Shot> shots; int shown = -1; boolean finished; }

    private final Screen screen;
    private final Deque<Play> queue = new ArrayDeque<>();
    private Play current;
    private long lastIdle;

    public SlotMachine(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "slots", origin, facing);
        screen = new Screen(this, -1, 2, 1, 3, 2);
    }

    @Override protected void layout() {
        set(0, 0, 0, Material.EMERALD_BLOCK);
        set(-1, 0, 0, Material.POLISHED_ANDESITE); set(1, 0, 0, Material.POLISHED_ANDESITE);
        for (int x = -2; x <= 2; x++) { set(x, 0, 1, Material.POLISHED_ANDESITE); set(x, 0, 2, Material.POLISHED_ANDESITE); }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -1; x <= 1; x++) for (int y = 1; y <= 2; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 3; y++) { set(-2, y, 1, Material.QUARTZ_PILLAR); set(2, y, 1, Material.QUARTZ_PILLAR); }
        for (int x = -1; x <= 1; x++) set(x, 3, 1, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-2, 4, 1, Material.SEA_LANTERN); set(2, 4, 1, Material.SEA_LANTERN);
        seat(0, 0, -1);
    }

    // ------------------------------------------------------------ play
    @Override public void click(Player p, Block b, boolean left) {
        for (Play q : queue) if (q.player.equals(p.getUniqueId())) { Theme.send(p, Theme.MUTED.text(p, "Your spin is up next on the screen.")); return; }
        if (current != null && current.player.equals(p.getUniqueId()) && !current.finished) { Theme.send(p, Theme.MUTED.text(p, "Your spin is still playing on the screen.")); return; }
        new BetMenu(plugin, p, "Slot machine", List.of(
                new BetMenu.Option("spin", Material.EMERALD, Theme.WIN, "Spin"),
                new BetMenu.Option("buy", Material.NETHER_STAR, Theme.GOLD, "Bonus buy (" + BUY_COST + "x bet, 10 free spins)")),
                null, null, "PLAY", (pl, choice, s, w) -> {
            boolean buy = "buy".equals(choice);
            JsonObject body = new JsonObject();
            if (buy) body.addProperty("bet", w); else body.addProperty("wager", w);
            plugin.api().then(plugin.api().post(pl, buy ? "/table/tumble/buy" : "/table/tumble", body), r -> {
                Play q = new Play();
                q.player = pl.getUniqueId(); q.name = pl.getName(); q.bet = w; q.wager = buy ? w * BUY_COST : w;
                q.payout = r.get("payout").getAsLong(); q.r = r; q.shots = shots(r, w);
                queue.add(q);
                pl.playSound(pl.getLocation(), Sound.BLOCK_DISPENSER_DISPENSE, 0.6f, 1.4f);
                if (current != null) Theme.send(pl, Theme.MUTED.text(pl, "You're in line: your spin plays on the screen next."));
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    private static long units(long bet, long hundredths) { return (long) Math.floor(bet * hundredths / 100.0); }

    /** Turn a result into timed pictures, like the menu's playback but in milliseconds. */
    private static List<Shot> shots(JsonObject r, long bet) {
        List<Shot> out = new ArrayList<>();
        long[] t = {0};
        long[] total = {0};
        int[] left = {0}, mult = {0};
        java.util.function.BiConsumer<JsonObject, Boolean> spin = (s, free) -> {
            JsonArray frames = s.getAsJsonArray("frames");
            JsonArray first = frames.get(0).getAsJsonObject().getAsJsonArray("grid");
            out.add(new Shot(t[0], first, Set.of(), false, left[0], mult[0], 0, total[0], null, Sound.BLOCK_NOTE_BLOCK_HAT, 1.2f));
            t[0] += 500;
            long win = 0;
            for (int i = 0; i < frames.size(); i++) {
                JsonObject f = frames.get(i).getAsJsonObject();
                JsonArray wins = f.getAsJsonArray("wins");
                if (wins.isEmpty()) break;
                Set<Integer> lit = new HashSet<>();
                for (JsonElement w : wins) { lit.add(index(w.getAsJsonObject().get("symbol").getAsString())); win += w.getAsJsonObject().get("pay").getAsLong(); }
                JsonArray grid = f.getAsJsonArray("grid");
                out.add(new Shot(t[0], grid, lit, false, left[0], mult[0], units(bet, win), total[0], null, Sound.BLOCK_NOTE_BLOCK_PLING, Math.min(2f, 1f + i * 0.15f)));
                t[0] += 450;
                out.add(new Shot(t[0], grid, lit, true, left[0], mult[0], units(bet, win), total[0], null, Sound.ENTITY_ITEM_PICKUP, 1.3f));
                t[0] += 300;
                out.add(new Shot(t[0], frames.get(i + 1).getAsJsonObject().getAsJsonArray("grid"), Set.of(), false, left[0], mult[0], units(bet, win), total[0], null, Sound.BLOCK_NOTE_BLOCK_HAT, 1.6f));
                t[0] += 350;
            }
            JsonArray last = frames.get(frames.size() - 1).getAsJsonObject().getAsJsonArray("grid");
            long sTotal = s.get("total").getAsLong();
            if (free && s.has("multiplier")) mult[0] = s.get("multiplier").getAsInt();
            total[0] += units(bet, sTotal);
            String banner = sTotal > s.get("win").getAsLong() ? "x" + mult[0] + "  " + Fmt.coins(units(bet, sTotal)) : null;
            out.add(new Shot(t[0], last, Set.of(), false, left[0], mult[0], units(bet, sTotal), total[0], banner,
                    banner != null ? Sound.ENTITY_PLAYER_LEVELUP : null, 1.4f));
            t[0] += banner != null ? 1000 : 400;
        };
        spin.accept(r.getAsJsonObject("base"), false);
        int fs = r.get("freeSpins").getAsInt();
        if (fs > 0) {
            left[0] = fs;
            JsonArray g = r.getAsJsonObject("base").getAsJsonArray("frames").get(0).getAsJsonObject().getAsJsonArray("grid");
            out.add(new Shot(t[0], g, Set.of(8), false, left[0], 0, 0, total[0], fs + " FREE SPINS", Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f));
            t[0] += 1800;
            for (JsonElement e : r.getAsJsonArray("free")) {
                JsonObject s = e.getAsJsonObject();
                left[0]--;
                spin.accept(s, true);
                if (s.has("retrigger")) {
                    left[0] += s.get("retrigger").getAsInt();
                    out.add(new Shot(t[0], null, Set.of(), false, left[0], mult[0], 0, total[0], "+" + s.get("retrigger").getAsInt() + " FREE SPINS", Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.3f));
                    t[0] += 1200;
                }
            }
        }
        long payout = r.get("payout").getAsLong();
        double x = (double) payout / bet;
        String end = x >= 20 ? (x >= 500 ? "MAX WIN" : x >= 100 ? "EPIC WIN" : x >= 50 ? "MEGA WIN" : "BIG WIN") : payout > 0 ? "WIN " + Fmt.coins(payout) : "NO WIN";
        out.add(new Shot(t[0], null, Set.of(), false, 0, mult[0], 0, payout, end, null, 1f));
        out.add(new Shot(t[0] + 2500, null, Set.of(), false, 0, mult[0], 0, payout, end, null, 1f));   // keeps the result up a moment
        return out;
    }

    static int index(String sym) {
        String[] names = {"coal", "redstone", "lapis", "iron", "gold", "emerald", "diamond", "apple", "star"};
        for (int i = 0; i < names.length; i++) if (names[i].equals(sym)) return i;
        return 0;
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (current == null || current.finished && now - current.start > current.shots.get(current.shots.size() - 1).at()) {
            current = queue.poll();
            if (current != null) current.start = now;
        }
        if (current == null) { if (now - lastIdle > 2000) { lastIdle = now; idle(now); } return; }
        Play q = current;
        long t = now - q.start;
        int k = q.shown;
        while (k + 1 < q.shots.size() && q.shots.get(k + 1).at() <= t) k++;
        if (k != q.shown) {
            JsonArray grid = null;
            for (int i = k; i >= 0 && grid == null; i--) grid = q.shots.get(i).grid();
            Player p = Bukkit.getPlayer(q.player);
            for (int i = q.shown + 1; i <= k; i++) { Shot s = q.shots.get(i); if (p != null && s.sound() != null) p.playSound(p.getLocation(), s.sound(), 0.6f, s.pitch()); }
            q.shown = k;
            draw(q, q.shots.get(k), grid);
            if (k >= q.shots.size() - 2 && !q.finished) finish(q);
        }
    }

    private void finish(Play q) {
        q.finished = true;
        boolean big = q.payout >= 20 * q.bet;
        if (big) world.spawnParticle(Particle.TOTEM_OF_UNDYING, loc(0, 1.5, 0.5), 30, 0.6, 0.4, 0.2, 0.25);
        Player p = Bukkit.getPlayer(q.player);
        if (p == null) return;
        p.playSound(p.getLocation(), big ? Sound.UI_TOAST_CHALLENGE_COMPLETE : q.payout > q.wager ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 1.1f);
        int fs = q.r.get("freeSpins").getAsInt();
        Theme.send(p, Theme.MUTED.text(p, "Slot machine: " + (fs > 0 ? fs + " free spins, " : "") + Fmt.mult((double) q.payout / q.bet) + ". ").append(q.payout > 0
                ? (q.payout > q.wager ? Theme.WIN : Theme.GOLD).text(p, "You got " + Fmt.coins(q.payout) + " coins on " + Fmt.coins(q.wager) + ".")
                : Theme.LOSS.text(p, "You lost " + Fmt.coins(q.wager) + " coins.")));
        plugin.afterBet(p, "Slots", q.wager, q.payout);
    }

    // ------------------------------------------------------------ drawing
    private void cell(int c, int r, JsonElement e, boolean lit, boolean popped) {
        int x = GX + c * CELL, y = GY + r * CELL;
        screen.fill(x, y, CELL - 4, CELL - 4, lit ? Screen.WHITE : Screen.PANEL);
        if (popped && lit) return;
        if (e.isJsonObject()) {
            screen.dot(x + 20, y + 20, 16, Screen.ORANGE);
            screen.textCentered("x" + e.getAsJsonObject().get("orb").getAsInt(), x + 20, y + 15, 1, Screen.BLACK);
            return;
        }
        int i = e.getAsInt();
        screen.fill(x + 5, y + 5, CELL - 14, CELL - 14, COL[i]);
        screen.textCentered(LETTER[i], x + 20, y + 13, 2, i == 0 || i == 2 || i == 8 ? Screen.WHITE : Screen.BLACK);
    }

    private void frame(String who) {
        screen.fill(0, 0, screen.width, screen.height, Screen.BLACK);
        screen.fill(0, 0, screen.width, 22, Screen.NAVY);
        screen.text("SLOTS", 8, 4, 2, Screen.GOLD);
        screen.text(who, screen.width - 8 - Screen.textWidth(who, 1), 8, 1, Screen.WHITE);
    }

    private void draw(Play q, Shot s, JsonArray grid) {
        frame(q.name + "  bet " + Fmt.coins(q.bet));
        if (grid != null) for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
            JsonElement e = grid.get(c).getAsJsonArray().get(r);
            cell(c, r, e, !e.isJsonObject() && s.lit().contains(e.getAsInt()), s.popped());
        }
        int x = 236;
        if (s.spinsLeft() > 0 || s.mult() > 0) {
            screen.text("FREE SPINS", x, 32, 1, Screen.PURPLE);
            screen.text(String.valueOf(s.spinsLeft()), x, 44, 3, Screen.WHITE);
            screen.text("MULTIPLIER", x, 76, 1, Screen.ORANGE);
            screen.text(s.mult() > 0 ? "x" + s.mult() : "-", x, 88, 3, Screen.ORANGE);
        } else {
            screen.text("6+ ANYWHERE", x, 32, 1, Screen.MUTED);
            screen.text("PAYS", x, 44, 1, Screen.MUTED);
        }
        screen.text("THIS SPIN", x, 124, 1, Screen.MUTED);
        screen.text(Fmt.coins(s.spinWin()), x, 136, 2, s.spinWin() > 0 ? Screen.GREEN : Screen.WHITE);
        screen.text("TOTAL WIN", x, 166, 1, Screen.MUTED);
        screen.text(Fmt.coins(s.total()), x, 178, 2, Screen.GOLD);
        if (s.banner() != null) {
            int w = Screen.textWidth(s.banner(), 3) + 24;
            screen.fill(GX + 110 - w / 2, 108, w, 40, Screen.NAVY);
            screen.fill(GX + 110 - w / 2, 108, w, 3, Screen.GOLD);
            screen.fill(GX + 110 - w / 2, 145, w, 3, Screen.GOLD);
            screen.textCentered(s.banner(), GX + 110, 118, 3, Screen.GOLD);
        }
        screen.show();
    }

    private void idle(long now) {
        frame(queue.isEmpty() ? "click the emerald" : queue.size() + " waiting");
        for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
            int i = (int) ((c * 7 + r * 3 + now / 2000) % 8);
            cell(c, r, new com.google.gson.JsonPrimitive(i), false, false);
        }
        screen.text("5 x 5 TUMBLE", 236, 40, 1, Screen.WHITE);
        screen.text("6+ of a symbol", 236, 60, 1, Screen.MUTED);
        screen.text("anywhere pays", 236, 72, 1, Screen.MUTED);
        screen.text("4 stars:", 236, 100, 1, Screen.PURPLE);
        screen.text("free spins", 236, 112, 1, Screen.PURPLE);
        screen.text("bonus buy", 236, 140, 1, Screen.GOLD);
        screen.text("max win 1000x", 236, 152, 1, Screen.GOLD);
        screen.show();
    }

    @Override public void removeHolos() { screen.remove(); }
}
