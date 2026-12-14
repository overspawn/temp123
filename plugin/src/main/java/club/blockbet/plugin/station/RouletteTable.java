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
import org.bukkit.block.data.type.Hopper;
import org.bukkit.entity.Player;

/**
 * Shared roulette board. Everyone nearby bets on the same spin: the first bet starts a short
 * betting window, then the strip of wheel numbers scrolls and stops on the result.
 *
 *   back wall (z=2):  quartz frame, 9-number strip at y=2, hopper pointer above the middle
 *   floor (z=0):      [redstone pad]   [emerald pad]   [coal pad]     click a pad to bet that color
 */
public final class RouletteTable extends Station {
    static final int[] WHEEL = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
    private static final Set<Integer> RED = Set.of(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36);
    private static final String[] COLORS = {"red", "green", "black"};
    private static final int[] PAD_X = {-2, 0, 2};

    private final Holo main;
    private final Holo[] pads = new Holo[3];
    private final Holo[] numbers = new Holo[9];
    private JsonObject state;
    private long lastSeen = -1;
    private int center = 0;
    private int stepsLeft = -1;
    private long nextStepAt, showUntil;
    private int targetNumber;
    private JsonObject pendingLast;
    private List<Component> resultLines = List.of();

    public RouletteTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "roulette", origin, facing);
        main = new Holo(loc(0, 5.2, 2));
        for (int i = 0; i < 3; i++) pads[i] = new Holo(loc(PAD_X[i], 1.55, 0));
        for (int i = 0; i < 9; i++) numbers[i] = new Holo(loc(i - 4, 2.35, 1.3));
    }

    static String colorOf(int n) { return n == 0 ? "green" : RED.contains(n) ? "red" : "black"; }
    static Material block(String c) { return c.equals("green") ? Material.EMERALD_BLOCK : c.equals("red") ? Material.REDSTONE_BLOCK : Material.COAL_BLOCK; }
    static Theme theme(String c) { return c.equals("green") ? Theme.WIN : c.equals("red") ? Theme.LOSS : Theme.TEXT; }
    static String label(String c) { return c.equals("green") ? "Emerald" : c.equals("red") ? "Redstone" : "Coal"; }
    static int payout(String c) { return c.equals("green") ? 36 : 2; }

    @Override protected void layout() {
        // strip sits at y=2 so its number labels clear the pad labels at eye level
        for (int x = -5; x <= 5; x++) { set(x, 0, 2, Material.QUARTZ_BLOCK); set(x, 1, 2, Material.QUARTZ_BLOCK); set(x, 3, 2, x == 0 ? Material.AIR : Material.QUARTZ_BLOCK); }
        set(-5, 2, 2, Material.QUARTZ_BLOCK); set(5, 2, 2, Material.QUARTZ_BLOCK);
        for (int x = -4; x <= 4; x++) set(x, 2, 2, block(colorOf(WHEEL[Math.floorMod(x, 37)])));
        Hopper h = (Hopper) Material.HOPPER.createBlockData(); h.setFacing(BlockFace.DOWN);
        set(0, 3, 2, h);
        set(-5, 4, 2, Material.SEA_LANTERN); set(5, 4, 2, Material.SEA_LANTERN);
        for (int i = 0; i < 3; i++) set(PAD_X[i], 0, 0, block(COLORS[i]));
    }

    private void drawStrip() {
        for (int i = 0; i < 9; i++) {
            int n = WHEEL[Math.floorMod(center - 4 + i, 37)];
            paint(i - 4, 2, 2, block(colorOf(n)));
            numbers[i].set(List.of(theme(colorOf(n)).text(null, String.valueOf(n)).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, i == 4)));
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
        drawStrip();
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
            for (int i = 0; i < 37; i++) if (WHEEL[i] == n) center = i;
            return;
        }
        if (rid != lastSeen && stepsLeft < 0) {
            lastSeen = rid;
            pendingLast = last;
            targetNumber = Integer.parseInt(last.get("result").getAsString());
            int target = 0; for (int i = 0; i < 37; i++) if (WHEEL[i] == targetNumber) target = i;
            stepsLeft = 74 + Math.floorMod(target - center, 37);
            nextStepAt = System.currentTimeMillis();
        }
    }

    private void animate(long now) {
        if (now < nextStepAt) return;
        if (stepsLeft > 0) {
            center = Math.floorMod(center + 1, 37);
            stepsLeft--;
            drawStrip();
            world.playSound(loc(0, 2.5, 2), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35f, 1.6f);
            double f = Math.max(0, 1 - stepsLeft / 40.0); // slow down over the last 40 steps
            nextStepAt = now + 50 + (long) (450 * f * f * f);
            main.set(List.of(title("ROULETTE"), line(Theme.TEXT, "Spinning...")));
            return;
        }
        stepsLeft = -1;
        String c = colorOf(targetNumber);
        world.spawnParticle(Particle.FIREWORK, loc(0, 2.5, 1.4), 25, 0.3, 0.3, 0.2, 0.05);
        world.playSound(loc(0, 2.5, 2), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.1f);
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

    @Override public void removeHolos() { main.remove(); for (Holo h : pads) h.remove(); for (Holo h : numbers) h.remove(); }
}
