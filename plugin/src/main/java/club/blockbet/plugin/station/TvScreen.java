package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * The big TV in the main hall: a 12 x 6 map screen hung on an existing wall (no blocks of its own).
 * While a horse race is on (last 30 s of betting, the race, the winner) it shows the race live,
 * with the same horse positions as the real track. Otherwise it shows the weekly wager race top 10.
 *
 *   /bbstation placeat tv tv-1 286 44 161 north   ->  frames at z 159, x 286..297, y 46..51
 */
public final class TvScreen extends Station {
    private static final String[] NAMES = HorseBooth.NAMES;
    private final Screen screen;
    private JsonObject horses, race;
    private long horsesAt, raceAt, horsePoll, racePoll, lastDraw, lastSeen = -1, winnerUntil;
    private int winner = -1;
    private boolean horsesBusy, raceBusy;

    public TvScreen(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "tv", origin, facing);
        screen = new Screen(this, 0, 7, 2, 12, 6);
    }

    @Override protected void layout() { }   // hangs on the map's own wall: removing the TV leaves the wall alone

    @Override public Location center() { return loc(6, 4, 2); }

    @Override public void click(Player p, Block b, boolean left) { }

    private HorseBooth booth() {
        for (Station s : plugin.stations().all()) if (s instanceof HorseBooth h) return h;
        return null;
    }

    private JsonObject round() { return horses == null || horses.get("round").isJsonNull() ? null : horses.getAsJsonObject("round"); }
    private boolean running() { JsonObject r = round(); return r != null && "running".equals(r.get("status").getAsString()); }

    @Override public void tick(long now) {
        screen.ensure();
        Player asker = nearest(64);
        HorseBooth b = booth();
        if (asker != null && b != null && !horsesBusy && now - horsePoll >= (running() ? 500 : 1000)) {
            horsesBusy = true; horsePoll = now;
            plugin.api().then(plugin.api().get(asker, "/table/state", "station", b.id, "game", "horses"),
                    r -> { horsesBusy = false; onHorses(r); }, e -> horsesBusy = false);
        }
        if (asker != null && !raceBusy && now - racePoll >= 15_000) {
            raceBusy = true; racePoll = now;
            plugin.api().then(plugin.api().get(asker, "/race"), r -> { raceBusy = false; race = r; raceAt = System.currentTimeMillis(); }, e -> raceBusy = false);
        }
        if (now - lastDraw >= (running() ? 150 : 500)) draw(now);
    }

    private void onHorses(JsonObject s) {
        horses = s; horsesAt = System.currentTimeMillis();
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long rid = last.get("id").getAsLong();
        if (lastSeen < 0) { lastSeen = rid; return; }
        if (rid == lastSeen) return;
        lastSeen = rid;
        winner = Integer.parseInt(last.get("result").getAsString().split(",")[0]);
        winnerUntil = horsesAt + 8000;
    }

    private long closesIn(long now) {
        JsonObject r = round();
        if (r == null || !"betting".equals(r.get("status").getAsString()) || r.get("closesInMs").isJsonNull()) return -1;
        return Math.max(0, r.get("closesInMs").getAsLong() - (now - horsesAt));
    }

    private void draw(long now) {
        lastDraw = now;
        long closes = closesIn(now);
        if (running() || now < winnerUntil || (closes >= 0 && closes <= 30_000)) drawRace(now, closes);
        else drawBoard(now);
        screen.show();
    }

    // ------------------------------------------------------------ horse race
    private void drawRace(long now, long closes) {
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 88, Screen.NAVY);
        s.text("HORSE RACING", 32, 20, 6, Screen.GOLD);
        String status = now < winnerUntil && winner >= 0 ? "#" + (winner + 1) + " " + NAMES[winner] + " WINS!"
                : running() ? "LIVE" : "STARTS IN " + secs(closes);
        s.text(status, s.width - 32 - Screen.textWidth(status, 5), 26, 5, now < winnerUntil ? Screen.GREEN : running() ? Screen.RED : Screen.WHITE);

        int left = 260, right = s.width - 60, top = 112, lane = 112;
        JsonObject r = round();
        double[] pos = new double[5];
        if (now < winnerUntil && winner >= 0) { java.util.Arrays.fill(pos, 0.92); pos[winner] = 1; }
        if (running() && r.has("order")) {
            long t = r.get("elapsedMs").getAsLong() + (now - horsesAt);
            long raceMs = r.get("raceMs").getAsLong();
            JsonArray order = r.getAsJsonArray("order");
            for (int rank = 0; rank < 5; rank++) { int ln = order.get(rank).getAsInt(); pos[ln] = HorseBooth.progress(ln, rank, t, raceMs); }
        }
        JsonArray odds = r != null && r.has("horses") ? r.getAsJsonArray("horses") : null;
        for (int i = 0; i < 5; i++) {
            int y = top + i * lane;
            s.fill(0, y, s.width, lane - 8, i % 2 == 0 ? Screen.PANEL : Screen.NAVY);
            s.fill(0, y, 14, lane - 8, HorseBooth.LANE_COL[i]);
            s.text("#" + (i + 1), 28, y + 20, 4, Screen.WHITE);
            s.text(NAMES[i], 28, y + 64, 2, Screen.MUTED);
            if (odds != null) s.text(Fmt.mult(odds.get(i).getAsJsonObject().get("multiplier").getAsDouble()), 120, y + 64, 2, Screen.GOLD);
            for (int x = left; x < right; x += 48) s.fill(x, y + (lane - 8) / 2 - 1, 20, 3, Screen.GRID);   // lane dashes
            int hx = left + (int) ((right - left) * pos[i]);
            int cy = y + (lane - 8) / 2;
            if (pos[i] > 0.02 && pos[i] < 1) for (int k = 1; k <= 3; k++) s.dot(hx - k * 26, cy, 10 - 2 * k, HorseBooth.LANE_COL[i]);   // dust trail
            boolean won = now < winnerUntil && i == winner;
            s.dot(hx, cy, 38, won ? Screen.GOLD : Screen.WHITE);
            s.dot(hx, cy, 32, HorseBooth.LANE_COL[i]);
            s.textCentered(String.valueOf(i + 1), hx, cy - 10, 3, Screen.BLACK);
        }
        // checkered finish line
        for (int y = top; y < top + 5 * lane - 8; y += 16) for (int k = 0; k < 2; k++)
            s.fill(right + 40 + k * 8, y + ((y / 16 + k) % 2) * 8, 8, 8, Screen.WHITE);
        s.fill(left - 4, top, 4, 5 * lane - 8, Screen.GOLD);   // start line

        // bets on the race so far
        if (r != null) {
            long n = 0, total = 0;
            for (JsonElement e : r.getAsJsonArray("bets")) { n++; total += e.getAsJsonObject().get("wager").getAsLong(); }
            String line = n == 0 ? "Bet at the horse booth by the track" : n + " bet" + (n == 1 ? "" : "s") + " on this race   " + Fmt.coins(total) + " coins";
            s.textCentered(line, s.width / 2, s.height - 44, 3, Screen.MUTED);
        }
    }

    // ------------------------------------------------------------ weekly wager race
    private void drawBoard(long now) {
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 120, Screen.NAVY);
        s.textCentered("WEEKLY WAGER RACE", s.width / 2, 22, 7, Screen.GOLD);
        if (race == null) { s.textCentered("loading...", s.width / 2, 360, 4, Screen.MUTED); return; }
        long ends = Math.max(0, race.get("endsInMs").getAsLong() - (now - raceAt));
        long h = ends / 3_600_000, d = h / 24;
        String sub = "Prize pool " + Fmt.coins(race.get("pool").getAsLong()) + " coins   ends in " + (d > 0 ? d + "d " + (h % 24) + "h" : h + "h " + (ends / 60_000 % 60) + "m");
        s.textCentered(sub, s.width / 2, 86, 3, Screen.WHITE);

        int y0 = 140, rowH = 60;
        s.text("RANK", 60, y0, 2, Screen.MUTED); s.text("PLAYER", 220, y0, 2, Screen.MUTED);
        s.text("WAGERED", 900, y0, 2, Screen.MUTED); s.text("PRIZE", 1260, y0, 2, Screen.MUTED);
        JsonArray top = race.getAsJsonArray("top");
        for (int i = 0; i < 10; i++) {
            int y = y0 + 26 + i * rowH;
            s.fill(32, y, s.width - 64, rowH - 6, i % 2 == 0 ? Screen.PANEL : Screen.NAVY);
            byte rankCol = i == 0 ? Screen.GOLD : i < 3 ? Screen.WHITE : Screen.MUTED;
            s.text("#" + (i + 1), 60, y + 14, 4, rankCol);
            if (i >= top.size()) { s.text("-", 220, y + 14, 4, Screen.GRID); continue; }
            JsonObject e = top.get(i).getAsJsonObject();
            String name = e.get("name").isJsonNull() ? "Hidden" : e.get("name").getAsString();
            s.text(name, 220, y + 14, 4, e.get("name").isJsonNull() ? Screen.MUTED : Screen.WHITE);
            s.text(Fmt.coins(e.get("wagered").getAsLong()), 900, y + 14, 4, Screen.WHITE);
            s.text(Fmt.coins(e.get("prize").getAsLong()), 1260, y + 14, 4, Screen.GREEN);
        }
        if (top.isEmpty()) s.textCentered("No bets yet this week. Be the first!", s.width / 2, y0 + 26 + 4 * rowH + 14, 3, Screen.WHITE);
    }

    @Override public void removeHolos() { screen.remove(); }
}
