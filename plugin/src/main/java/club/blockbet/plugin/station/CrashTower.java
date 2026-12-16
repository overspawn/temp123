package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Shared crash screen. The first bet starts a short betting window, then one rocket flies for
 * everyone: the curve climbs on the screen as the multiplier grows. Click the green pad (or the
 * screen) to cash out before it pops. The screen is a grid of map frames, so every client sees it.
 *
 *   z=0: emerald launch pad at x=0
 *   z=1: screen, 5 x 3 maps (x -2..2, y 1..3); z=2: backing wall; quartz frame around it
 */
public final class CrashTower extends Station {
    private static final double[] AUTO = {0, 1.5, 2, 3, 5, 10};
    // graph area on the screen (pixels)
    private static final int GX = 34, GY = 56, GW = 400, GH = 290;

    private final Screen screen;
    private JsonObject state;
    private long stateAt;
    private long lastSeen = -1;
    private long poppedUntil;
    private double poppedAt, poppedSecs;
    private double poppedGrowth = 0.06;
    private JsonArray poppedBets = new JsonArray();
    private long lastDraw;
    private double lastSoundMult;

    public CrashTower(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "crash", origin, facing);
        screen = new Screen(this, -2, 3, 1, 5, 3);
    }

    @Override protected void layout() {
        for (int x = -3; x <= 3; x++) for (int z = 0; z <= 2; z++) if (z > 0 || Math.abs(x) >= 2) set(x, 0, z, Material.POLISHED_ANDESITE);
        set(-1, 0, 0, Material.GOLD_BLOCK); set(1, 0, 0, Material.GOLD_BLOCK);
        set(0, 0, 0, Material.EMERALD_BLOCK);
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -2; x <= 2; x++) for (int y = 1; y <= 3; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 4; y++) { set(-3, y, 1, Material.QUARTZ_PILLAR); set(3, y, 1, Material.QUARTZ_PILLAR); }
        for (int x = -2; x <= 2; x++) set(x, 4, 1, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-3, 5, 1, Material.SEA_LANTERN); set(3, 5, 1, Material.SEA_LANTERN);
        seat(-1, 0, -1); seat(1, 0, -1);
    }

    private JsonObject round() { return state == null || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round"); }

    private JsonObject myBet(JsonObject round, Player p) {
        if (round == null) return null;
        for (JsonElement e : round.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            if (b.get("uuid").getAsString().equals(p.getUniqueId().toString())) return b;
        }
        return null;
    }

    @Override public void click(Player p, Block b, boolean left) {
        JsonObject round = round();
        boolean running = round != null && round.get("status").getAsString().equals("running");
        JsonObject mine = myBet(round, p);
        if (running) {
            if (mine == null || !"open".equals(mine.get("status").getAsString())) { Theme.send(p, Theme.MUTED.text(p, "This rocket is already flying. Bet on the next one.")); return; }
            JsonObject body = new JsonObject(); body.addProperty("station", id);
            plugin.api().then(plugin.api().post(p, "/table/crash/cashout", body), r -> {
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
                Theme.send(p, Theme.WIN.text(p, "Cashed out at " + Fmt.mult(r.get("multiplier").getAsDouble()) + " for " + Fmt.coins(r.get("payout").getAsLong()) + " coins!"));
                lastPollMs = 0;
            }, err -> Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))));
            return;
        }
        if (mine != null) { Theme.send(p, Theme.MUTED.text(p, "You're in this round. Click the pad again once it launches to cash out.")); return; }
        List<String> vals = new ArrayList<>(), labels = new ArrayList<>();
        for (double a : AUTO) { vals.add(String.valueOf(a)); labels.add(a == 0 ? "off" : Fmt.mult(a)); }
        new BetMenu(plugin, p, "Crash", List.of(), null, new BetMenu.Setting("Auto cash-out", vals, labels, 0), "JOIN ROUND", (pl, c, auto, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("station", id); body.addProperty("wager", wager);
            double a = Double.parseDouble(auto);
            if (a > 0) body.addProperty("autoCashout", a);
            plugin.api().then(plugin.api().post(pl, "/table/crash/bet", body), r -> {
                Theme.send(pl, Theme.MUTED.text(pl, "You're in: " + Fmt.coins(wager) + " coins" + (a > 0 ? ", auto cash-out at " + Fmt.mult(a) : "") + ". Click the pad to cash out once it launches."));
                pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.3f);
                club.blockbet.plugin.HouseLimit.tell(pl, r);
                state = r; stateAt = System.currentTimeMillis(); lastPollMs = 0;
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    @Override public void tick(long now) {
        screen.ensure();
        JsonObject round = round();
        boolean running = round != null && round.get("status").getAsString().equals("running");
        poll(now, running ? 250 : 500, "/table/state", s -> onState(s), "station", id, "game", "crash");
        if (now < poppedUntil) { if (now - lastDraw > 400) drawPopped(now); return; }
        if (running) { fly(round, now); return; }
        if (now - lastDraw > 400) drawIdle(round, now);
    }

    private void onState(JsonObject s) {
        state = s; stateAt = System.currentTimeMillis();
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long rid = last.get("id").getAsLong();
        if (lastSeen < 0) { lastSeen = rid; return; }
        if (rid == lastSeen) return;
        lastSeen = rid;
        double crash = Double.parseDouble(last.get("result").getAsString());
        poppedAt = crash;
        poppedSecs = Math.log(Math.max(1, crash)) / poppedGrowth;
        poppedBets = last.getAsJsonArray("bets");
        poppedUntil = System.currentTimeMillis() + 5000;
        Location at = loc(0, 2.5, 0.5);
        world.spawnParticle(Particle.EXPLOSION, at, 3, 0.8, 0.4, 0.2, 0);
        world.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1f, 1f);
        lastDraw = 0;
        settlePlayers(last, "Crash", (p, t) -> Theme.MUTED.text(p, "Crash popped at " + Fmt.mult(crash) + ". ").append(result(p, t[0], t[1])));
    }

    private void fly(JsonObject round, long now) {
        double growth = round.get("growthPerSec").getAsDouble();
        poppedGrowth = growth;
        double secs = (round.get("elapsedMs").getAsLong() + (now - stateAt)) / 1000.0;
        double m = Math.floor(100 * Math.exp(growth * secs)) / 100;
        if (m - lastSoundMult >= 0.25 || m < lastSoundMult) {
            lastSoundMult = m;
            world.playSound(loc(0, 2, 1), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.35f, (float) Math.min(2, 0.6 + (m - 1) * 0.15));
        }
        if (now % 600 < 100) world.spawnParticle(Particle.FIREWORK, loc(0, 3.5, 0.6), 2, 0.8, 0.2, 0.1, 0.02);
        lastDraw = now;
        frame("FLYING", Screen.GREEN);
        graph(secs, growth, m, Screen.GREEN);
        String big = Fmt.mult(m);
        screen.textCentered(big, GX + GW / 2, GY + GH / 2 - 24, 6, Screen.WHITE);
        screen.textCentered("click the green pad to cash out", GX + GW / 2, GY + GH / 2 + 30, 1, Screen.MUTED);
        players(round.getAsJsonArray("bets"), false);
        history();
        screen.show();
    }

    private void drawPopped(long now) {
        lastDraw = now;
        frame("POPPED", Screen.RED);
        graph(poppedSecs, poppedGrowth, poppedAt, Screen.RED);
        screen.textCentered(Fmt.mult(poppedAt), GX + GW / 2, GY + GH / 2 - 24, 6, Screen.RED);
        screen.textCentered("popped", GX + GW / 2, GY + GH / 2 + 30, 2, Screen.MUTED);
        players(poppedBets, true);
        history();
        screen.show();
    }

    private void drawIdle(JsonObject round, long now) {
        lastDraw = now;
        lastSoundMult = 0;
        if (round == null) {
            frame("WAITING", Screen.MUTED);
            screen.textCentered("Click the green pad to join", GX + GW / 2, GY + GH / 2 - 20, 2, Screen.WHITE);
            screen.textCentered("one shared rocket  -  cash out before it pops", GX + GW / 2, GY + GH / 2 + 8, 1, Screen.MUTED);
            players(new JsonArray(), false);
        } else {
            long closes = round.get("closesInMs").isJsonNull() ? 0 : round.get("closesInMs").getAsLong() - (now - stateAt);
            frame("BETTING", Screen.GOLD);
            screen.textCentered("Launching in " + secs(Math.max(0, closes)), GX + GW / 2, GY + GH / 2 - 20, 3, Screen.GOLD);
            screen.textCentered("click the green pad to join", GX + GW / 2, GY + GH / 2 + 16, 1, Screen.MUTED);
            players(round.getAsJsonArray("bets"), false);
        }
        history();
        screen.show();
    }

    // ------------------------------------------------------------ drawing
    private void frame(String status, byte statusCol) {
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 44, Screen.NAVY);
        s.text("CRASH", 14, 8, 3, Screen.GOLD);
        s.text(status, 640 - 14 - Screen.textWidth(status, 2), 14, 2, statusCol);
        s.fill(GX, GY, GW, GH, Screen.NAVY);
        s.fill(GX, GY + GH, GW, 2, Screen.GRID);
        s.fill(GX - 2, GY, 2, GH + 2, Screen.GRID);
    }

    /** Curve m(t) = e^(growth t) from 0 to secs, scaled to fit the graph. */
    private void graph(double secs, double growth, double m, byte col) {
        double tMax = Math.max(8, secs * 1.1), mMax = Math.max(2, m * 1.15);
        for (double mark : new double[]{1.5, 2, 3, 5, 10, 20, 50, 100}) {
            if (mark >= mMax) break;
            int y = GY + GH - (int) ((mark - 1) / (mMax - 1) * GH);
            for (int x = GX; x < GX + GW; x += 6) screen.fill(x, y, 3, 1, Screen.GRID);
            screen.text(Fmt.mult(mark), 2, y - 4, 1, Screen.MUTED);
        }
        int px = GX, py = GY + GH;
        int steps = 80;
        for (int i = 1; i <= steps; i++) {
            double t = secs * i / steps, v = Math.exp(growth * t);
            int x = GX + (int) (t / tMax * GW), y = GY + GH - (int) ((v - 1) / (mMax - 1) * GH);
            screen.line(px, py, x, y, 4, col);
            px = x; py = y;
        }
        screen.dot(px, py, 6, Screen.GOLD);
    }

    private void players(JsonArray bets, boolean done) {
        int x = 450, y = 56;
        screen.text("PLAYERS", x, y, 1, Screen.MUTED);
        y += 14;
        int n = 0;
        for (JsonElement e : bets) {
            if (n++ >= 20) break;
            JsonObject b = e.getAsJsonObject();
            boolean cashed = b.has("cashout") && !b.get("cashout").isJsonNull();
            String nm = name(b);
            if (nm.length() > 12) nm = nm.substring(0, 12);
            screen.text(nm, x, y, 1, cashed ? Screen.GREEN : done ? Screen.RED : Screen.WHITE);
            String right = cashed ? Fmt.mult(b.get("cashout").getAsDouble()) : Fmt.coins(b.get("wager").getAsLong());
            screen.text(right, 630 - Screen.textWidth(right, 1), y, 1, cashed ? Screen.GREEN : Screen.MUTED);
            y += 12;
        }
        if (n == 0) screen.text("nobody yet", x, y, 1, Screen.MUTED);
    }

    private void history() {
        if (state == null || state.getAsJsonArray("history").size() == 0) return;
        int x = GX, y = 362;
        x = screen.text("Last:", x, y, 1, Screen.MUTED) + 8;
        int k = 0;
        for (JsonElement e : state.getAsJsonArray("history")) {
            if (k++ >= 8) break;
            double v = Double.parseDouble(e.getAsString());
            x = screen.text(Fmt.mult(v), x, y, 1, v >= 2 ? Screen.GREEN : v >= 1.2 ? Screen.YELLOW : Screen.RED) + 10;
        }
    }

    @Override public void removeHolos() { screen.remove(); }
}
