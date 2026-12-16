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
 * Shared roulette: a ring of 37 pocket blocks on the floor that players stand in and around. The
 * first bet starts a short betting window; then a glowing ball travels around the ring, slows
 * down and stops on the result. Click any pocket to bet its colour (or the floor for all three).
 *
 *   ring of radius 7 centred at local (0, 0, 8); the three pockets nearest the player are left
 *   open as the entrance. Checkered floor inside (y=-1), sea lantern centre, numbers over pockets.
 */
public final class RouletteTable extends Station {
    static final int[] WHEEL = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
    private static final Set<Integer> RED = Set.of(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36);
    private static final int C = 8;                       // ring centre (local z)
    /** 37 pockets clockwise (seen from above) from the far side: {x, z} relative to the centre. */
    static final int[][] RING;
    static {
        List<int[]> cells = new ArrayList<>();
        for (int x = -8; x <= 8; x++) for (int y = -8; y <= 8; y++)
            if (Math.abs(Math.hypot(x, y) - 7.0) < 0.5 && !(y == -7 && Math.abs(x) <= 1)) cells.add(new int[]{x, y});
        cells.sort(java.util.Comparator.comparingDouble(c -> Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(c[0], c[1])) * 1000), 360_000)));
        if (cells.size() != 37) throw new IllegalStateException("roulette ring has " + cells.size() + " pockets");
        RING = cells.toArray(new int[0][]);
    }

    private final Holo main;
    private final Holo[] numbers = new Holo[37];
    private JsonObject state;
    private long lastSeen = -1;
    private int ball = 0;
    private int stepsLeft = -1;
    private long nextStepAt, showUntil;
    private int targetNumber;
    private JsonObject pendingLast;
    private List<Component> resultLines = List.of();
    private boolean drawn;

    public RouletteTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "roulette", origin, facing);
        main = new Holo(loc(0, 3.6, C));
        for (int i = 0; i < 37; i++) numbers[i] = new Holo(loc(RING[i][0], 1.35, C + RING[i][1]));
    }

    static String colorOf(int n) { return n == 0 ? "green" : RED.contains(n) ? "red" : "black"; }
    static Material block(String c) { return c.equals("green") ? Material.EMERALD_BLOCK : c.equals("red") ? Material.RED_WOOL : Material.BLACK_WOOL; }
    static Theme theme(String c) { return c.equals("green") ? Theme.WIN : c.equals("red") ? Theme.LOSS : Theme.TEXT; }
    static String label(String c) { return c.equals("green") ? "Green" : c.equals("red") ? "Red" : "Black"; }

    @Override public Location seatFocus() { return loc(0, 0, C); }

    @Override protected void layout() {
        for (int x = -8; x <= 8; x++) for (int y = -8; y <= 8; y++) {
            double d = Math.hypot(x, y);
            if (d < 6.5) set(x, -1, C + y, (x == 0 && y == 0) ? Material.SEA_LANTERN
                    : (Math.abs(x) <= 1 && Math.abs(y) <= 1) ? Material.GOLD_BLOCK
                    : Math.floorMod(x + y, 2) == 0 ? Material.POLISHED_ANDESITE : Material.STONE_BRICKS);
            else if (d < 7.5) set(x, -1, C + y, Material.QUARTZ_BLOCK);
        }
        for (int i = 0; i < 37; i++) {
            set(RING[i][0], 0, C + RING[i][1], block(colorOf(WHEEL[i])));
            set(RING[i][0], 1, C + RING[i][1], Material.AIR);      // the ball travels on top of the pockets
        }
        for (int x = -1; x <= 1; x++) set(x, -1, C - 7, Material.GOLD_BLOCK);   // entrance
        // chairs all the way round, just outside the wheel, every third cell, leaving the entrance open
        List<int[]> ring = new ArrayList<>();
        for (int x = -10; x <= 10; x++) for (int y = -10; y <= 10; y++)
            if (Math.abs(Math.hypot(x, y) - 9.0) < 0.5 && !(y < -6 && Math.abs(x) <= 2)) ring.add(new int[]{x, y});
        ring.sort(java.util.Comparator.comparingDouble(c -> Math.atan2(c[0], c[1])));
        for (int i = 0; i < ring.size(); i += 3) seat(ring.get(i)[0], 0, C + ring.get(i)[1]);
    }

    private void moveBall(int to) {
        paint(RING[ball][0], 1, C + RING[ball][1], Material.AIR);
        ball = Math.floorMod(to, 37);
        paint(RING[ball][0], 1, C + RING[ball][1], Material.SEA_LANTERN);
    }

    private void drawNumbers() {
        for (int i = 0; i < 37; i++) {
            int n = WHEEL[i];
            numbers[i].set(List.of(theme(colorOf(n)).text(null, String.valueOf(n)).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, i == ball)));
        }
    }

    @Override public void click(Player p, Block b, boolean left) {
        String color = null;
        for (int i = 0; i < 37; i++) if (b.equals(at(RING[i][0], 0, C + RING[i][1]))) color = colorOf(WHEEL[i]);
        JsonObject round = round();
        if (stepsLeft >= 0 || (round != null && round.get("status").getAsString().equals("running"))) {
            Theme.send(p, Theme.MUTED.text(p, "The ball is rolling. Bet on the next round."));
            return;
        }
        new BetMenu(plugin, p, "Roulette", List.of(
                new BetMenu.Option("red", Material.RED_WOOL, Theme.LOSS, "Red 2x"),
                new BetMenu.Option("green", Material.EMERALD_BLOCK, Theme.WIN, "Green 36x"),
                new BetMenu.Option("black", Material.BLACK_WOOL, Theme.TEXT, "Black 2x")), color, null, "PLACE BET", (pl, c, s, wager) -> {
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
        if (now % 600 < 100) world.spawnParticle(Particle.END_ROD, loc(RING[ball][0], 1.6, C + RING[ball][1]), 1, 0.2, 0.2, 0.2, 0.01);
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
            for (int i = 0; i < 37; i++) if (WHEEL[i] == n) { moveBall(i); drawn = false; }   // clears the starting ball too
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
            Location at = loc(RING[ball][0], 1.5, C + RING[ball][1]);
            world.playSound(at, Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 1.6f);
            world.spawnParticle(Particle.END_ROD, at, 2, 0.15, 0.15, 0.15, 0.01);
            double f = Math.max(0, 1 - stepsLeft / 40.0); // slow down over the last 40 pockets
            nextStepAt = now + 50 + (long) (450 * f * f * f);
            main.set(List.of(title("ROULETTE"), line(Theme.WIN, "Good luck everyone!"), line(Theme.TEXT, "Rolling...")));
            return;
        }
        stepsLeft = -1;
        drawNumbers();
        String c = colorOf(targetNumber);
        Location at = loc(RING[ball][0], 1.5, C + RING[ball][1]);
        world.spawnParticle(Particle.FIREWORK, at, 40, 0.3, 0.6, 0.3, 0.08);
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
        settlePlayers(pendingLast, "Roulette", (p, t) -> Theme.MUTED.text(p, "Roulette: " + targetNumber + " " + label(c) + ". ").append(result(p, t[0], t[1])));
    }

    private void render(long now) {
        if (now < showUntil) { main.set(resultLines); return; }
        JsonObject round = round();
        List<Component> lines = new ArrayList<>(List.of(title("ROULETTE")));
        if (round == null) {
            lines.add(line(Theme.MUTED, "Click a pocket to bet its colour"));
            lines.add(line(Theme.TEXT, "Red / Black 2x  ·  Green 36x"));
        } else {
            long[] totals = new long[3];
            var bets = round.getAsJsonArray("bets");
            for (JsonElement e : bets) {
                JsonObject b = e.getAsJsonObject();
                String ch = b.get("choice").getAsString();
                totals[ch.equals("red") ? 0 : ch.equals("green") ? 1 : 2] += b.get("wager").getAsLong();
            }
            long closes = round.get("closesInMs").isJsonNull() ? 0 : round.get("closesInMs").getAsLong();
            lines.add(line(Theme.WIN, "Good luck everyone!"));
            lines.add(line(Theme.GOLD, "Bets close in " + secs(closes)));
            lines.add(Theme.LOSS.text(null, "Red " + Fmt.coins(totals[0])).append(line(Theme.MUTED, "  ·  "))
                    .append(Theme.WIN.text(null, "Green " + Fmt.coins(totals[1]))).append(line(Theme.MUTED, "  ·  "))
                    .append(Theme.TEXT.text(null, "Black " + Fmt.coins(totals[2]))));
        }
        if (state != null && state.getAsJsonArray("history").size() > 0) {
            StringBuilder h = new StringBuilder("Last: ");
            int k = 0; for (JsonElement e : state.getAsJsonArray("history")) { if (k++ >= 6) break; h.append(e.getAsString()).append(' '); }
            lines.add(line(Theme.MUTED, h.toString().trim()));
        }
        main.set(lines);
    }

    @Override public void removeHolos() { main.remove(); for (Holo h : numbers) h.remove(); drawn = false; }
}
