package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.game.PlinkoMenu;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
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
 * Plinko board: a 16-row board drawn on a screen of map frames (works on every client version),
 * with three pedestals in front: green = low risk, yellow = medium, red = high. Pick a wager and a
 * gold ball drops down the real, provably-fair path into its risk's row of multipliers.
 * Anyone can drop at the same time.
 *
 *   z=0: pedestals at x = -2 (low), 0 (medium), 2 (high)
 *   z=1: screen, 5 x 4 maps (x -2..2, y 1..4); z=2: backing wall; quartz frame around it
 */
public final class PlinkoBoard extends Station {
    private static final int[] PED_X = {-2, 0, 2};
    private static final Material[] PED = {Material.LIME_WOOL, Material.YELLOW_WOOL, Material.RED_WOOL};
    private static final long STEP_MS = 140;
    // screen geometry (pixels)
    private static final int CX = 320, TOP = 64, DY = 21, DX = 36, ROWS = 16, BIN_Y = 418, BIN_H = 26;

    private final Screen screen;
    private byte[] background;
    private final List<Ball> balls = new ArrayList<>();
    private final List<String> recent = new ArrayList<>();
    private final long[][] flash = new long[3][17];
    private boolean dirty = true;
    private long lastDraw;

    private static final class Ball {
        UUID player; String name; long bet, payout; int risk, bin; double mult; int[] path; long start;
    }

    public PlinkoBoard(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "plinko", origin, facing);
        screen = new Screen(this, -2, 4, 1, 5, 4);
    }

    @Override protected void layout() {
        for (int x = -3; x <= 3; x++) for (int z = 0; z <= 2; z++) if (z > 0 || Math.abs(x) == 3) set(x, 0, z, Material.POLISHED_ANDESITE);
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -2; x <= 2; x++) for (int y = 1; y <= 4; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 5; y++) { set(-3, y, 1, Material.QUARTZ_PILLAR); set(3, y, 1, Material.QUARTZ_PILLAR); }
        for (int x = -2; x <= 2; x++) set(x, 5, 1, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-3, 6, 1, Material.SEA_LANTERN); set(3, 6, 1, Material.SEA_LANTERN);
        seat(0, 0, -1);
        for (int i = 0; i < 3; i++) set(PED_X[i], 0, 0, PED[i]);
        set(-1, 0, 0, Material.POLISHED_ANDESITE); set(1, 0, 0, Material.POLISHED_ANDESITE);
    }

    // ------------------------------------------------------------ play
    @Override public void click(Player p, Block b, boolean left) {
        String pre = null;
        for (int i = 0; i < 3; i++) if (b != null && b.equals(at(PED_X[i], 0, 0))) pre = PlinkoMenu.RISKS.get(i);
        new BetMenu(plugin, p, "Plinko board", List.of(
                new BetMenu.Option("low", Material.LIME_WOOL, Theme.WIN, "Low risk (up to " + PlinkoMenu.fmtMult(PlinkoMenu.TABLES[0][0]) + ")"),
                new BetMenu.Option("medium", Material.YELLOW_WOOL, Theme.GOLD, "Medium risk (up to " + PlinkoMenu.fmtMult(PlinkoMenu.TABLES[1][0]) + ")"),
                new BetMenu.Option("high", Material.RED_WOOL, Theme.LOSS, "High risk (up to " + PlinkoMenu.fmtMult(PlinkoMenu.TABLES[2][0]) + ")")),
                pre, new BetMenu.Setting("Balls", List.of("1", "2", "3", "5", "10"), List.of("1 ball", "2 balls", "3 balls", "5 balls", "10 balls"), 0),
                "DROP", (pl, risk, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("risk", risk); body.addProperty("wager", wager); body.addProperty("count", Integer.parseInt(s));
            plugin.api().then(plugin.api().post(pl, "/table/plinko/multi", body), res -> {
              JsonArray all = res.getAsJsonArray("balls");
              if (!res.get("error").isJsonNull()) Theme.send(pl, Theme.LOSS.text(pl, "Dropped " + all.size() + " of " + s + ": " + res.get("error").getAsString()));
              for (int n = 0; n < all.size(); n++) {
                JsonObject r = all.get(n).getAsJsonObject();
                Ball ball = new Ball();
                ball.player = pl.getUniqueId(); ball.name = pl.getName(); ball.bet = wager;
                ball.payout = r.get("payout").getAsLong(); ball.mult = r.get("multiplier").getAsDouble();
                ball.bin = r.get("bin").getAsInt(); ball.risk = PlinkoMenu.RISKS.indexOf(risk);
                var path = r.getAsJsonArray("path"); ball.path = new int[path.size()];
                for (int i = 0; i < ball.path.length; i++) ball.path[i] = path.get(i).getAsInt();
                ball.start = System.currentTimeMillis() + n * 180L;   // one after another
                balls.add(ball);
              }
              world.playSound(loc(0, 4, 1), Sound.BLOCK_DISPENSER_DISPENSE, 0.8f, 1.2f);
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).stayOpen().open();
    }

    @Override public void tick(long now) {
        screen.ensure();
        for (Iterator<Ball> it = balls.iterator(); it.hasNext(); ) {
            Ball b = it.next();
            int k = (int) ((now - b.start) / STEP_MS);
            if (k <= ROWS) {
                if (k >= 1 && (now - b.start) % STEP_MS < 100) world.playSound(loc(0, 3, 1), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35f, 0.9f + k * 0.05f);
                continue;
            }
            land(b, now);
            it.remove();
        }
        if (!balls.isEmpty() || dirty || now - lastDraw > 1500) draw(now);
    }

    private void land(Ball b, long now) {
        flash[b.risk][b.bin] = now + 1500;
        Location at = loc(0, 1.5, 0.6);
        boolean won = b.payout > b.bet;
        world.spawnParticle(won ? Particle.TOTEM_OF_UNDYING : Particle.SMOKE, at, won ? 30 : 8, 0.8, 0.4, 0.2, won ? 0.25 : 0.02);
        world.playSound(at, won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.9f, won ? 1.2f : 0.7f);
        recent.add(0, b.name + "  " + PlinkoMenu.fmtMult(b.mult) + "  " + (b.payout >= b.bet ? "+" : "-") + Fmt.coins(Math.abs(b.payout - b.bet)));
        if (recent.size() > 3) recent.remove(recent.size() - 1);
        dirty = true;
        Player p = Bukkit.getPlayer(b.player);
        if (p != null) {
            Theme.send(p, Theme.MUTED.text(p, "Plinko board: " + PlinkoMenu.fmtMult(b.mult) + ". ").append(b.payout > 0
                    ? (won ? Theme.WIN : Theme.GOLD).text(p, "You got " + Fmt.coins(b.payout) + " coins back on " + Fmt.coins(b.bet) + ".")
                    : Theme.LOSS.text(p, "You lost " + Fmt.coins(b.bet) + " coins.")));
            plugin.afterBet(p, "Plinko", b.bet, b.payout);
        }
    }

    // ------------------------------------------------------------ drawing
    static byte binColour(double m) {
        return m >= 10 ? Screen.GREEN : m >= 2 ? Screen.LIME : m >= 1 ? Screen.YELLOW : m >= 0.5 ? Screen.ORANGE : Screen.RED;
    }

    private static int pegX(int row, int j) { return CX + (2 * j - (row + 2)) * DX / 2; }
    private static int binX(int bin) { return CX + (bin - 8) * DX; }

    private void drawBackground() {
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 44, Screen.NAVY);
        s.text("PLINKO", 14, 8, 3, Screen.GOLD);
        s.text("16 rows", 16, 33, 1, Screen.MUTED);
        for (int r = 0; r < ROWS; r++) for (int j = 0; j <= r + 2; j++) s.dot(pegX(r, j), TOP + r * DY, 2, Screen.WHITE);
        byte[] riskCol = {Screen.GREEN, Screen.YELLOW, Screen.RED};
        for (int risk = 0; risk < 3; risk++) {
            int y = BIN_Y + risk * (BIN_H + 4);
            s.fill(2, y, 10, BIN_H, riskCol[risk]);
            for (int b = 0; b < 17; b++) {
                double m = PlinkoMenu.TABLES[risk][b];
                int x = binX(b) - DX / 2 + 1;
                s.fill(x, y, DX - 2, BIN_H, binColour(m));
                String t = PlinkoMenu.fmtMult(m);
                s.textCentered(t, binX(b), y + 9, 1, Screen.BLACK);
            }
        }
        s.text("Click a pedestal:  green = low   yellow = medium   red = high", 14, 504, 1, Screen.MUTED);
        background = s.snapshot();
    }

    private void draw(long now) {
        lastDraw = now; dirty = false;
        if (background == null) drawBackground();
        Screen s = screen;
        s.copyFrom(background);
        // recent drops, top right
        for (int i = 0; i < recent.size(); i++) s.text(recent.get(i), 300, 6 + i * 12, 1, i == 0 ? Screen.WHITE : Screen.MUTED);
        if (recent.isEmpty()) s.text("Drop a ball to play", 300, 18, 1, Screen.WHITE);
        // flashing bins
        for (int risk = 0; risk < 3; risk++) for (int b = 0; b < 17; b++) if (flash[risk][b] > now) {
            int y = BIN_Y + risk * (BIN_H + 4), x = binX(b) - DX / 2 + 1;
            boolean on = (now / 250) % 2 == 0;
            s.fill(x - 1, y - 1, DX, 2, on ? Screen.WHITE : Screen.GOLD); s.fill(x - 1, y + BIN_H - 1, DX, 2, on ? Screen.WHITE : Screen.GOLD);
            s.fill(x - 1, y - 1, 2, BIN_H + 2, on ? Screen.WHITE : Screen.GOLD); s.fill(x + DX - 3, y - 1, 2, BIN_H + 2, on ? Screen.WHITE : Screen.GOLD);
            dirty = true;
        }
        // balls
        for (Ball b : balls) {
            double t = (now - b.start) / (double) STEP_MS;
            if (t < 0) continue;                       // not dropped yet
            int k = Math.min(ROWS, (int) t);
            double f = Math.min(1, t - k);
            int rights = 0; for (int i = 0; i < k; i++) rights += b.path[i];
            double xa = CX + (2.0 * rights - k) * DX / 2, ya = TOP + k * DY - 9;
            double xb, yb;
            if (k < ROWS) { int r2 = rights + b.path[k]; xb = CX + (2.0 * r2 - (k + 1)) * DX / 2; yb = TOP + (k + 1) * DY - 9; }
            else { xb = binX(b.bin); yb = BIN_Y + b.risk * (BIN_H + 4) - 8; }
            int x = (int) Math.round(xa + (xb - xa) * f), y = (int) Math.round(ya + (yb - ya) * f - 7 * Math.sin(Math.PI * f));
            byte[] riskCol = {Screen.GREEN, Screen.YELLOW, Screen.RED};
            s.dot(x, y, 6, Screen.GOLD);
            s.dot(x, y, 2, riskCol[b.risk]);
        }
        s.show();
    }

    @Override public void removeHolos() { screen.remove(); }
}
