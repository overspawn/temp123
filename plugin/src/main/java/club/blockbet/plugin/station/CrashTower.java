package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Shared crash tower. The first bet starts a short betting window, then one rocket flies for
 * everyone: a light climbs the glass column as the multiplier grows. Click the launch pad to
 * cash out before it pops. The tower turns red when it does.
 *
 *   z=2: quartz pillars at x=-1 and x=1, glass column at x=0 (y=1..H), lantern cap on top
 *   z=0: emerald launch pad at x=0
 */
public final class CrashTower extends Station {
    private static final int H = 12;          // glass height
    private static final double TOP = 10.0;   // multiplier shown at the top of the column
    private static final double[] AUTO = {0, 1.5, 2, 3, 5, 10};
    private final Holo main, pad;
    private JsonObject state;
    private long stateAt;
    private long lastSeen = -1;
    private long poppedUntil;
    private List<Component> resultLines = List.of();
    private int litHeight = -1;

    public CrashTower(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "crash", origin, facing);
        main = new Holo(loc(0, H + 3.4, 2));
        pad = new Holo(loc(0, 1.55, 0));
    }

    @Override protected void layout() {
        for (int y = 0; y <= H + 1; y++) { set(-1, y, 2, Material.QUARTZ_BLOCK); set(1, y, 2, Material.QUARTZ_BLOCK); }
        set(0, 0, 2, Material.QUARTZ_BLOCK);
        for (int y = 1; y <= H; y++) set(0, y, 2, Material.LIGHT_BLUE_STAINED_GLASS);
        set(0, H + 1, 2, Material.SEA_LANTERN);
        set(0, 0, 0, Material.EMERALD_BLOCK);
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
        new BetMenu(plugin, p, "Crash tower", List.of(), null, new BetMenu.Setting("Auto cash-out", vals, labels, 0), "JOIN ROUND", (pl, c, auto, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("station", id); body.addProperty("wager", wager);
            double a = Double.parseDouble(auto);
            if (a > 0) body.addProperty("autoCashout", a);
            plugin.api().then(plugin.api().post(pl, "/table/crash/bet", body), r -> {
                Theme.send(pl, Theme.MUTED.text(pl, "You're in: " + Fmt.coins(wager) + " coins" + (a > 0 ? ", auto cash-out at " + Fmt.mult(a) : "") + ". Click the pad to cash out once it launches."));
                pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.3f);
                state = r; stateAt = System.currentTimeMillis(); lastPollMs = 0;
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    @Override public void tick(long now) {
        JsonObject round = round();
        boolean running = round != null && round.get("status").getAsString().equals("running");
        poll(now, running ? 250 : 500, "/table/state", s -> onState(s, now), "station", id, "game", "crash");
        if (now < poppedUntil) { main.set(resultLines); return; }
        if (running) { fly(round, now); return; }
        light(0, false);
        List<Component> lines = new ArrayList<>(List.of(title("CRASH")));
        if (round == null) {
            lines.add(line(Theme.MUTED, "Shared rocket  ·  cash out before it pops"));
            lines.add(line(Theme.WIN, "Click the pad to join"));
        } else {
            long closes = round.get("closesInMs").isJsonNull() ? 0 : round.get("closesInMs").getAsLong() - (now - stateAt);
            lines.add(line(Theme.GOLD, "Launching in " + secs(Math.max(0, closes))));
            for (JsonElement e : round.getAsJsonArray("bets")) {
                JsonObject b = e.getAsJsonObject();
                if (lines.size() >= 8) break;
                lines.add(line(Theme.TEXT, name(b) + "  " + Fmt.coins(b.get("wager").getAsLong())));
            }
        }
        if (state != null && state.getAsJsonArray("history").size() > 0) {
            StringBuilder h = new StringBuilder("Last: ");
            int k = 0; for (JsonElement e : state.getAsJsonArray("history")) { if (k++ >= 5) break; h.append(Fmt.mult(Double.parseDouble(e.getAsString()))).append(' '); }
            lines.add(line(Theme.MUTED, h.toString().trim()));
        }
        main.set(lines);
        pad.set(List.of(line(Theme.WIN, "Launch pad"), line(Theme.MUTED, "click to join")));
    }

    private void onState(JsonObject s, long now) {
        state = s; stateAt = System.currentTimeMillis();
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long rid = last.get("id").getAsLong();
        if (lastSeen < 0) { lastSeen = rid; return; }
        if (rid == lastSeen) return;
        lastSeen = rid;
        double crash = Double.parseDouble(last.get("result").getAsString());
        // pop
        for (int y = 1; y <= H; y++) paint(0, y, 2, Material.RED_STAINED_GLASS);
        litHeight = -1;
        Location top = loc(0, Math.max(2, height(crash)) + 0.5, 2);
        world.spawnParticle(Particle.EXPLOSION, top, 3, 0.2, 0.2, 0.2, 0);
        world.playSound(top, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1f, 1f);
        List<Component> lines = new ArrayList<>(List.of(title("CRASH"), Theme.LOSS.text(null, "POPPED at " + Fmt.mult(crash)).decoration(TextDecoration.BOLD, true)));
        for (JsonElement e : last.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            if (lines.size() >= 8) break;
            boolean cashed = !b.get("cashout").isJsonNull();
            lines.add(cashed ? line(Theme.WIN, name(b) + "  " + Fmt.mult(b.get("cashout").getAsDouble()) + "  +" + Fmt.coins(b.get("payout").getAsLong()))
                    : line(Theme.LOSS, name(b) + "  -" + Fmt.coins(b.get("wager").getAsLong())));
        }
        resultLines = lines;
        poppedUntil = System.currentTimeMillis() + 5000;
        settlePlayers(last, "Crash", (p, t) -> Theme.MUTED.text(p, "Crash tower popped at " + Fmt.mult(crash) + ". ").append(result(p, t[0], t[1])));
    }

    private static int height(double m) { return (int) Math.max(0, Math.min(H, Math.round(H * Math.log(m) / Math.log(TOP)))); }

    private void light(int h, boolean flying) {
        if (h == litHeight) return;
        litHeight = h;
        for (int y = 1; y <= H; y++)
            paint(0, y, 2, y == h ? Material.SEA_LANTERN : y < h ? Material.YELLOW_STAINED_GLASS : Material.LIGHT_BLUE_STAINED_GLASS);
    }

    private void fly(JsonObject round, long now) {
        double growth = round.get("growthPerSec").getAsDouble();
        long elapsed = round.get("elapsedMs").getAsLong() + (now - stateAt);
        double m = Math.floor(100 * Math.exp(growth * elapsed / 1000.0)) / 100;
        int h = Math.max(1, height(m));
        if (h != litHeight) world.playSound(loc(0, h, 2), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.4f, (float) Math.min(2, 0.6 + h * 0.12));
        light(h, true);
        if (m >= TOP && (now / 300) % 2 == 0) paint(0, H, 2, Material.GLOWSTONE);
        if (now % 500 < 100) world.spawnParticle(Particle.FIREWORK, loc(0, h + 0.5, 2), 2, 0.15, 0.1, 0.15, 0.01);
        List<Component> lines = new ArrayList<>(List.of(title("CRASH"), Theme.WIN.text(null, Fmt.mult(m)).decoration(TextDecoration.BOLD, true)));
        for (JsonElement e : round.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            if (lines.size() >= 8) break;
            boolean cashed = !b.get("cashout").isJsonNull();
            lines.add(cashed ? line(Theme.WIN, name(b) + " cashed " + Fmt.mult(b.get("cashout").getAsDouble()))
                    : line(Theme.TEXT, name(b) + "  " + Fmt.coins(b.get("wager").getAsLong())));
        }
        main.set(lines);
        pad.set(List.of(line(Theme.GOLD, "CASH OUT"), line(Theme.MUTED, "click the pad")));
    }

    @Override public void removeHolos() { main.remove(); pad.remove(); }
}
