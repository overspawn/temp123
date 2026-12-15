package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.ui.LeaderboardMenu;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Leaderboard wall for the lobby: a 5 x 3 screen that cycles through the top players.
 * Not a game: it never takes bets. Click it to open the full /leaderboard menu on that board.
 * Players who made a stat private show as "hidden", exactly like the menu.
 *
 *   z=0: screen, 5 x 3 maps (x -2..2, y 1..3); z=1: backing wall; quartz frame around it
 */
public final class LeaderboardWall extends Station {
    private static final String[][] PAGES = {
            {"race", "week", "WAGER RACE", "weekly prizes"},
            {"wagered", "week", "TOP WAGERED", "this week"},
            {"winners", "week", "BIGGEST WINNERS", "this week"},
            {"wins", "all", "BIGGEST WINS", "all time"},
            {"luckiest", "all", "LUCKIEST WINS", "all time"}};
    private static final long PAGE_MS = 8000;

    private final Screen screen;
    private final Map<String, JsonObject> data = new HashMap<>();
    private int page;
    private long pageSince, lastDraw;

    public LeaderboardWall(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "leaderboard", origin, facing);
        screen = new Screen(this, -2, 3, 0, 5, 3);
        page = Math.floorMod(id.hashCode(), PAGES.length);   // walls side by side show different boards
    }

    @Override protected void layout() {
        for (int x = -3; x <= 3; x++) { set(x, 0, 0, Material.POLISHED_BLACKSTONE_BRICKS); set(x, 0, 1, Material.POLISHED_BLACKSTONE_BRICKS); }
        screen.layoutWall(Material.BLACK_CONCRETE);
        for (int x = -2; x <= 2; x++) for (int y = 1; y <= 3; y++) set(x, y, 0, Material.AIR);
        for (int y = 1; y <= 4; y++) { set(-3, y, 0, Material.QUARTZ_PILLAR); set(3, y, 0, Material.QUARTZ_PILLAR); }
        for (int x = -2; x <= 2; x++) set(x, 4, 0, x == 0 ? Material.GOLD_BLOCK : Material.QUARTZ_BLOCK);
        set(-3, 5, 0, Material.SEA_LANTERN); set(3, 5, 0, Material.SEA_LANTERN);
    }

    @Override public Location center() { return loc(0, 1, -1); }

    @Override public void click(Player p, Block b, boolean left) {
        if (PAGES[page][0].equals("race")) { p.performCommand("race"); return; }
        new LeaderboardMenu(plugin, p, PAGES[page][0], PAGES[page][1], 0).open();
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (pageSince == 0) pageSince = now;
        if (now - pageSince > PAGE_MS) { page = (page + 1) % PAGES.length; pageSince = now; lastDraw = 0; }
        String[] pg = PAGES[page];
        String[] want = PAGES[(int) ((now / (15_000 / PAGES.length)) % PAGES.length)];
        if (want[0].equals("race")) poll(now, 15_000 / PAGES.length, "/race", r -> data.put("race:week", r));
        else poll(now, 15_000 / PAGES.length, "/leaderboard", r -> data.put(r.get("board").getAsString() + ":" + r.get("period").getAsString(), r),
                "board", want[0], "period", want[1]);
        if (now - lastDraw > 1000) draw(now, pg);
    }

    private void draw(long now, String[] pg) {
        lastDraw = now;
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 50, Screen.NAVY);
        s.text(pg[2], 16, 10, 3, Screen.GOLD);
        s.text(pg[3], 16 + Screen.textWidth(pg[2], 3) + 14, 24, 1, Screen.MUTED);
        // page dots
        for (int i = 0; i < PAGES.length; i++) s.fill(560 + i * 16, 22, 8, 8, i == page ? Screen.GOLD : Screen.GRID);
        JsonObject d = data.get(pg[0] + ":" + pg[1]);
        if (d != null && pg[0].equals("race")) { drawRace(d); return; }
        if (d == null) { s.textCentered("loading...", 320, 180, 2, Screen.MUTED); s.show(); return; }
        boolean mult = d.get("multiplier").getAsBoolean();
        int y = 62, n = 0;
        byte[] medal = {Screen.GOLD, Screen.WHITE, Screen.ORANGE};
        for (JsonElement e : d.getAsJsonArray("rows")) {
            JsonObject r = e.getAsJsonObject();
            int rank = r.get("rank").getAsInt();
            byte col = rank <= 3 ? medal[rank - 1] : Screen.MUTED;
            if (n % 2 == 0) s.fill(10, y - 4, 620, 27, Screen.NAVY);
            s.text("#" + rank, 22, y + 2, 2, col);
            String name = r.get("hidden").getAsBoolean() ? "hidden" : r.get("name").isJsonNull() ? "?" : r.get("name").getAsString();
            s.text(name, 90, y + 2, 2, r.get("hidden").getAsBoolean() ? Screen.MUTED : Screen.WHITE);
            double v = r.get("value").getAsDouble();
            String val = mult ? Fmt.mult(Math.floor(v * 100) / 100) : Fmt.coins((long) v);
            s.text(val, 620 - Screen.textWidth(val, 2), y + 2, 2, mult ? Screen.GREEN : Screen.GOLD);
            y += 29; n++;
        }
        if (n == 0) s.textCentered("No bets yet. Be the first!", 320, 180, 2, Screen.MUTED);
        s.text("Click for every leaderboard", 16, 370, 1, Screen.MUTED);
        s.show();
    }

    private void drawRace(JsonObject d) {
        Screen s = screen;
        String pool = "pool " + Fmt.coins(d.get("pool").getAsLong());
        s.text(pool, 620 - Screen.textWidth(pool, 2), 34, 2, Screen.GREEN);
        long ends = d.get("endsInMs").getAsLong();
        s.text("ends in " + (ends / 86_400_000) + "d " + (ends / 3_600_000 % 24) + "h", 16, 36, 1, Screen.MUTED);
        int y = 62, n = 0;
        byte[] medal = {Screen.GOLD, Screen.WHITE, Screen.ORANGE};
        for (var e : d.getAsJsonArray("top")) {
            JsonObject r = e.getAsJsonObject();
            int rank = r.get("rank").getAsInt();
            if (n % 2 == 0) s.fill(10, y - 4, 620, 27, Screen.NAVY);
            s.text("#" + rank, 22, y + 2, 2, rank <= 3 ? medal[rank - 1] : Screen.MUTED);
            String name = r.get("hidden").getAsBoolean() ? "hidden" : r.get("name").getAsString();
            s.text(name, 90, y + 2, 2, Screen.WHITE);
            String w = Fmt.compact(r.get("wagered").getAsLong());
            s.text(w, 400 - Screen.textWidth(w, 1), y + 6, 1, Screen.MUTED);
            String prize = "+" + Fmt.coins(r.get("prize").getAsLong());
            s.text(prize, 620 - Screen.textWidth(prize, 2), y + 2, 2, Screen.GOLD);
            y += 29; n++;
        }
        if (n == 0) s.textCentered("No paid bets yet this week. Be first!", 320, 180, 2, Screen.MUTED);
        s.text("Top 10 share 0.5% of the week's bets  -  /race", 16, 370, 1, Screen.MUTED);
        s.show();
    }

    @Override public void removeHolos() { screen.remove(); }
}
