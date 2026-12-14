package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Shared roulette board. Everyone nearby bets on the same spin: the first bet starts a short
 * betting window, then the ball rolls around the big wheel and stops on the result.
 *
 *   z=7: a standing wheel, 37 pockets in a ring of radius 6 around a wooden disc with gold spokes;
 *        the ball (a quartz block) rolls around in front of the pockets. Bet pads at z=0.
 *   floor (z=0):      [redstone pad]   [emerald pad]   [coal pad]     click a pad to bet that color
 */
public final class RouletteTable extends Station {
    static final int[] WHEEL = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
    private static final Set<Integer> RED = Set.of(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36);
    private static final String[] COLORS = {"red", "green", "black"};
    private static final int[] PAD_X = {-3, 0, 3};

    private static final int W = 7;   // wheel plane (local z)
    private static final int C = 7;   // wheel centre height
    /** 37 pockets, clockwise from the top as seen by players: {x, y} relative to the wheel centre. */
    static final int[][] RING;
    static {
        List<int[]> cells = new ArrayList<>();
        for (int x = -7; x <= 7; x++) for (int y = -7; y <= 7; y++)
            if (Math.abs(Math.hypot(x, y) - 6.0) < 0.5 && !(y == -6 && Math.abs(x) <= 1)) cells.add(new int[]{x, y});
        cells.sort(java.util.Comparator.comparingDouble(c -> Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(c[0], c[1])) * 1000), 360_000)));
        if (cells.size() != 37) throw new IllegalStateException("roulette ring has " + cells.size() + " pockets");
        RING = cells.toArray(new int[0][]);
    }

    private final Holo main;
    private final Holo[] pads = new Holo[3];
    private final Holo[] numbers = new Holo[37];
    private JsonObject state;
    private long lastSeen = -1;
    private int ball = 0;          // pocket index the ball is in front of
    private int stepsLeft = -1, spokeFrame;
    private long nextStepAt, showUntil;
    private int targetNumber;
    private JsonObject pendingLast;
    private List<Component> resultLines = List.of();
    private boolean drawn;

    public RouletteTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "roulette", origin, facing);
        main = new Holo(loc(0, C + 3.3, W - 1.6));
        for (int i = 0; i < 3; i++) pads[i] = new Holo(loc(PAD_X[i], 1.55, 0));
        for (int i = 0; i < 37; i++) {
            double a = Math.atan2(RING[i][0], RING[i][1]);
            numbers[i] = new Holo(loc(Math.sin(a) * 7.3, C + Math.cos(a) * 7.3 - 0.35, W - 0.9));
        }
    }

    static String colorOf(int n) { return n == 0 ? "green" : RED.contains(n) ? "red" : "black"; }
    static Material block(String c) { return c.equals("green") ? Material.EMERALD_BLOCK : c.equals("red") ? Material.REDSTONE_BLOCK : Material.COAL_BLOCK; }
    static Theme theme(String c) { return c.equals("green") ? Theme.WIN : c.equals("red") ? Theme.LOSS : Theme.TEXT; }
    static String label(String c) { return c.equals("green") ? "Emerald" : c.equals("red") ? "Redstone" : "Coal"; }
    static int payout(String c) { return c.equals("green") ? 36 : 2; }

    private static boolean spoke(int x, int y, int frame) {
        if (x == 0 && y == 0) return false;
        return frame % 2 == 0 ? (x == 0 || y == 0) : Math.abs(x) == Math.abs(y);
    }

    @Override protected void layout() {
        // wheel: backing disc, rim, wooden inner disc with gold spokes, 37 pockets, a stand underneath
        for (int x = -8; x <= 8; x++) for (int y = -8; y <= 8; y++) {
            double d = Math.hypot(x, y);
            if (d <= 7.4) set(x, C + y, W + 1, Material.BLACK_CONCRETE);
            if (d >= 6.5 && d < 7.5) set(x, C + y, W, (x == 0 || y == 0 || Math.abs(x) == Math.abs(y)) ? Material.GOLD_BLOCK : Material.POLISHED_BLACKSTONE_BRICKS);
            if (d < 5.5) set(x, C + y, W, x == 0 && y == 0 ? Material.GOLD_BLOCK : spoke(x, y, 0) && d < 4.6 ? Material.GOLD_BLOCK : Material.DARK_OAK_PLANKS);
        }
        for (int x = -1; x <= 1; x++) { set(x, C - 6, W, Material.POLISHED_BLACKSTONE_BRICKS); for (int y = 0; y < C - 6; y++) set(x, y, W, x == 0 ? Material.GOLD_BLOCK : Material.POLISHED_BLACKSTONE_BRICKS); }
        for (int i = 0; i < 37; i++) {
            set(RING[i][0], C + RING[i][1], W, block(colorOf(WHEEL[i])));
            set(RING[i][0], C + RING[i][1], W - 1, Material.AIR);   // where the ball rolls
        }
        set(-8, 0, W, Material.SEA_LANTERN); set(8, 0, W, Material.SEA_LANTERN);
        for (int i = 0; i < 3; i++) set(PAD_X[i], 0, 0, block(COLORS[i]));
    }

    private void moveBall(int to) {
        paint(RING[ball][0], C + RING[ball][1], W - 1, Material.AIR);
        ball = Math.floorMod(to, 37);
        paint(RING[ball][0], C + RING[ball][1], W - 1, Material.QUARTZ_BLOCK);
    }

    private void spokes(int frame) {
        for (int x = -4; x <= 4; x++) for (int y = -4; y <= 4; y++) {
            if (Math.hypot(x, y) >= 4.6 || (x == 0 && y == 0)) continue;
            paint(x, C + y, W, spoke(x, y, frame) ? Material.GOLD_BLOCK : Material.DARK_OAK_PLANKS);
        }
    }

    private void drawNumbers() {
        for (int i = 0; i < 37; i++) {
            int n = WHEEL[i];
            numbers[i].set(List.of(theme(colorOf(n)).text(null, String.valueOf(n)).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, i == ball)));
        }
    }

    @Override public void click(Player p, Block b, boolean left) {
        String color = null;
        for (int i = 0; i < 3; i++) if (b.equals(at(PAD_X[i], 0, 0))) color = COLORS[i];
        JsonObject round = round();
        if (stepsLeft >= 0 || (round != null && round.get("status").getAsString().equals("running"))) {
            Theme.send(p, Theme.MUTED.text(p, "The wheel is spinning. Bet on the next round."));
            return;
        }
        new BetMenu(plugin, p, "Roulette board", List.of(
                new BetMenu.Option("red", Material.REDSTONE_BLOCK, Theme.LOSS, "Redstone 2x"),
                new BetMenu.Option("green", Material.EMERALD_BLOCK, Theme.WIN, "Emerald 36x"),
                new BetMenu.Option("black", Material.COAL_BLOCK, Theme.TEXT, "Coal 2x")), color, null, "PLACE BET", (pl, c, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("station", id); body.addProperty("color", c); body.addProperty("wager", wager);
            plugin.api().then(plugin.api().post(pl, "/table/roulette/bet", body), r -> {
                Theme.send(pl, Theme.MUTED.text(pl, "Bet placed: " + Fmt.coins(wager) + " on " + label(c) + "."));
                pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.3f);
                state = r; lastPollMs = 0;
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    private JsonObject round() { return state == null || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round"); }

    @Override public void tick(long now) {
        poll(now, stepsLeft >= 0 ? 2000 : 500, "/table/state", this::onState, "station", id, "game", "roulette");
        if (stepsLeft >= 0) { animate(now); return; }
        if (!drawn) { drawn = true; moveBall(ball); drawNumbers(); }
        render(now);
    }

    private void onState(JsonObject s) {
        state = s;
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long rid = last.get("id").getAsLong();
        if (lastSeen < 0) {
            lastSeen = rid;
            int n = Integer.parseInt(last.get("result").getAsString());
            for (int i = 0; i < 37; i++) if (WHEEL[i] == n) { drawn = false; ball = i; }
            return;
        }
        if (rid != lastSeen && stepsLeft < 0) {
            lastSeen = rid;
            pendingLast = last;
            targetNumber = Integer.parseInt(last.get("result").getAsString());
            int target = 0; for (int i = 0; i < 37; i++) if (WHEEL[i] == targetNumber) target = i;
            stepsLeft = 74 + Math.floorMod(target - ball, 37);
            nextStepAt = System.currentTimeMillis();
        }
    }

    private void animate(long now) {
        if (now < nextStepAt) return;
        if (stepsLeft > 0) {
            moveBall(ball + 1);
            stepsLeft--;
            if (stepsLeft % 3 == 0) spokes(++spokeFrame);
            world.playSound(loc(RING[ball][0], C + RING[ball][1], W - 1), Sound.BLOCK_NOTE_BLOCK_HAT, 0.45f, 1.6f);
            double f = Math.max(0, 1 - stepsLeft / 40.0); // slow down over the last 40 steps
            nextStepAt = now + 50 + (long) (450 * f * f * f);
            main.set(List.of(title("ROULETTE"), line(Theme.TEXT, "Spinning...")));
            return;
        }
        stepsLeft = -1;
        spokeFrame = 0; spokes(0); drawNumbers();
        String c = colorOf(targetNumber);
        Location at = loc(RING[ball][0], C + RING[ball][1] + 0.5, W - 1.5);
        world.spawnParticle(Particle.FIREWORK, at, 40, 0.4, 0.4, 0.2, 0.08);
        world.playSound(at, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.1f);
        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1f, 1f);
        List<Component> lines = new ArrayList<>(List.of(title("ROULETTE"), theme(c).text(null, targetNumber + " " + label(c)).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true)));
        int shown = 0;
        for (JsonElement e : pendingLast.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            long pay = b.get("payout").isJsonNull() ? 0 : b.get("payout").getAsLong();
            if (pay > 0 && shown++ < 5) lines.add(line(Theme.WIN, name(b) + " +" + Fmt.coins(pay)));
        }
        if (shown == 0) lines.add(line(Theme.MUTED, "No winners this spin"));
        resultLines = lines;
        showUntil = now + 6000;
        settlePlayers(pendingLast, "Roulette", (p, t) -> Theme.MUTED.text(p, "Roulette board: " + targetNumber + " " + label(c) + ". ").append(result(p, t[0], t[1])));
    }

    private void render(long now) {
        if (now < showUntil) { main.set(resultLines); return; }
        JsonObject round = round();
        long[] totals = new long[3];
        List<Component> lines = new ArrayList<>(List.of(title("ROULETTE")));
        if (round == null) {
            lines.add(line(Theme.MUTED, "Shared wheel  ·  everyone bets on one spin"));
            lines.add(line(Theme.WIN, "Click a pad to bet"));
        } else {
            var bets = round.getAsJsonArray("bets");
            for (JsonElement e : bets) {
                JsonObject b = e.getAsJsonObject();
                for (int i = 0; i < 3; i++) if (COLORS[i].equals(b.get("choice").getAsString())) totals[i] += b.get("wager").getAsLong();
            }
            long closes = round.get("closesInMs").isJsonNull() ? 0 : round.get("closesInMs").getAsLong();
            lines.add(line(Theme.GOLD, "Bets close in " + secs(closes)));
            lines.add(line(Theme.MUTED, bets.size() + " bet(s)  ·  " + Fmt.coins(totals[0] + totals[1] + totals[2]) + " coins"));
        }
        if (state != null && state.getAsJsonArray("history").size() > 0) {
            StringBuilder h = new StringBuilder("Last: ");
            int k = 0; for (JsonElement e : state.getAsJsonArray("history")) { if (k++ >= 6) break; h.append(e.getAsString()).append(' '); }
            lines.add(line(Theme.MUTED, h.toString().trim()));
        }
        main.set(lines);
        for (int i = 0; i < 3; i++)
            pads[i].set(List.of(theme(COLORS[i]).text(null, label(COLORS[i]) + "  " + payout(COLORS[i]) + "x").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true),
                    line(Theme.MUTED, totals[i] > 0 ? Fmt.coins(totals[i]) + " bet" : "click to bet")));
    }

    @Override public void removeHolos() { main.remove(); for (Holo h : pads) h.remove(); for (Holo h : numbers) h.remove(); drawn = false; }
}
