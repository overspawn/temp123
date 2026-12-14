package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.game.PlinkoMenu;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Hopper;
import org.bukkit.entity.Player;

/**
 * Plinko board: a big peg wall. Click a pedestal (low / medium / high risk), pick a wager, and a
 * gold ball drops from the hopper and bounces down the real, provably-fair path into a bin.
 * Anyone can drop at the same time.
 *
 *   z=5: board plane. Ball after k bounces sits at (2*rights - k, 10 - k); pegs below it.
 *        Bins on y=1 at even x (-8..8), quartz frame, hopper at the top. z=6: black backboard.
 *   z=0: three pedestals: low (x=-3), medium (x=0), high (x=3).
 */
public final class PlinkoBoard extends Station {
    private static final int B = 5;
    private static final int[] PED_X = {-3, 0, 3};
    private static final Material[] PED = {Material.LIME_CONCRETE, Material.YELLOW_CONCRETE, Material.RED_CONCRETE};
    private static final String[] PED_LABEL = {"Low risk", "Medium risk", "High risk"};
    private static final long STEP_MS = 170;

    private final Holo main;
    private final Holo[] bins = new Holo[9];
    private final Holo[] peds = new Holo[3];
    private final Map<Long, Integer> occupied = new HashMap<>();
    private final List<Ball> balls = new ArrayList<>();
    private final List<String> recent = new ArrayList<>();
    private int shownRisk = 1, flashBin = -1;
    private long flashUntil;

    private static final class Ball {
        UUID player; String name; long bet, payout; int risk, k, rights, bin; double mult; int[] path; long nextAt; int x, y;
    }

    public PlinkoBoard(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "plinko", origin, facing);
        main = new Holo(loc(0, 14.2, B));
        for (int b = 0; b < 9; b++) bins[b] = new Holo(loc(2 * b - 8, 0.45, B - 0.8));
        for (int i = 0; i < 3; i++) peds[i] = new Holo(loc(PED_X[i], 1.55, 0));
    }

    @Override protected void layout() {
        for (int x = -9; x <= 9; x++) for (int y = 0; y <= 12; y++) set(x, y, B + 1, Material.BLACK_CONCRETE);
        for (int x = -9; x <= 9; x++) {
            set(x, 0, B, Material.POLISHED_BLACKSTONE_BRICKS);
            set(x, 12, B, x == 0 ? Material.GOLD_BLOCK : Material.QUARTZ_BLOCK);
        }
        for (int y = 1; y <= 11; y++) { set(-9, y, B, Material.QUARTZ_BLOCK); set(9, y, B, Material.QUARTZ_BLOCK); }
        for (int x = -8; x <= 8; x++) for (int y = 1; y <= 11; y++) set(x, y, B, Material.AIR);
        for (int k = 0; k <= 7; k++) for (int x = -k; x <= k; x += 2) set(x, 9 - k, B, Material.QUARTZ_BLOCK);  // pegs
        for (int x = -8; x <= 8; x++) set(x, 1, B, x % 2 == 0 ? binBlock((x + 8) / 2, 1) : Material.QUARTZ_BLOCK);
        Hopper h = (Hopper) Material.HOPPER.createBlockData(); h.setFacing(BlockFace.DOWN);
        set(0, 11, B, h);
        set(-9, 13, B, Material.SEA_LANTERN); set(9, 13, B, Material.SEA_LANTERN);
        for (int i = 0; i < 3; i++) set(PED_X[i], 0, 0, PED[i]);
    }

    private static Material binBlock(int bin, int risk) { return PlinkoMenu.binBlock(PlinkoMenu.TABLES[risk][bin]); }

    private void paintBins(int risk) {
        shownRisk = risk;
        for (int b = 0; b < 9; b++) paint(2 * b - 8, 1, B, b == flashBin ? Material.GLOWSTONE : binBlock(b, risk));
    }

    @Override public void click(Player p, Block b, boolean left) {
        String pre = null;
        for (int i = 0; i < 3; i++) if (b.equals(at(PED_X[i], 0, 0))) pre = PlinkoMenu.RISKS.get(i);
        new BetMenu(plugin, p, "Plinko board", List.of(
                new BetMenu.Option("low", Material.LIME_WOOL, Theme.WIN, "Low risk (up to 5.43x)"),
                new BetMenu.Option("medium", Material.YELLOW_WOOL, Theme.GOLD, "Medium risk (up to 12.6x)"),
                new BetMenu.Option("high", Material.RED_WOOL, Theme.LOSS, "High risk (up to 28.1x)")), pre, null, "DROP BALL", (pl, risk, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("risk", risk); body.addProperty("wager", wager);
            plugin.api().then(plugin.api().post(pl, "/table/plinko", body), r -> {
                Ball ball = new Ball();
                ball.player = pl.getUniqueId(); ball.name = pl.getName(); ball.bet = wager;
                ball.payout = r.get("payout").getAsLong(); ball.mult = r.get("multiplier").getAsDouble();
                ball.bin = r.get("bin").getAsInt(); ball.risk = PlinkoMenu.RISKS.indexOf(risk);
                var path = r.getAsJsonArray("path"); ball.path = new int[path.size()];
                for (int i = 0; i < ball.path.length; i++) ball.path[i] = path.get(i).getAsInt();
                ball.x = 0; ball.y = 10; ball.nextAt = System.currentTimeMillis() + STEP_MS;
                enter(ball.x, ball.y);
                balls.add(ball);
                if (ball.risk != shownRisk) paintBins(ball.risk);
                world.playSound(loc(0, 11, B), Sound.BLOCK_DISPENSER_DISPENSE, 0.8f, 1.2f);
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    private void enter(int x, int y) {
        long key = at(x, y, B).getBlockKey();
        if (occupied.merge(key, 1, Integer::sum) == 1) paint(x, y, B, Material.GOLD_BLOCK);
    }

    private void leave(int x, int y) {
        long key = at(x, y, B).getBlockKey();
        int n = occupied.merge(key, -1, Integer::sum);
        if (n <= 0) { occupied.remove(key); paint(x, y, B, Material.AIR); }
    }

    @Override public void tick(long now) {
        for (Iterator<Ball> it = balls.iterator(); it.hasNext(); ) {
            Ball b = it.next();
            if (now < b.nextAt) continue;
            b.nextAt = now + STEP_MS;
            if (b.k < 8) {
                leave(b.x, b.y);
                b.rights += b.path[b.k];
                b.k++;
                b.x = 2 * b.rights - b.k; b.y = 10 - b.k;
                enter(b.x, b.y);
                world.playSound(loc(b.x, b.y, B - 0.5), Sound.BLOCK_NOTE_BLOCK_HAT, 0.5f, 0.9f + b.k * 0.08f);
                continue;
            }
            leave(b.x, b.y);
            land(b, now);
            it.remove();
        }
        if (flashBin >= 0 && now > flashUntil) { flashBin = -1; paintBins(shownRisk); }
        render();
    }

    private void land(Ball b, long now) {
        flashBin = b.bin; flashUntil = now + 900;
        paintBins(b.risk);
        Location at = loc(2 * b.bin - 8, 1.6, B - 0.6);
        boolean won = b.payout > b.bet;
        world.spawnParticle(won ? Particle.TOTEM_OF_UNDYING : Particle.SMOKE, at, won ? 40 : 10, 0.3, 0.3, 0.2, won ? 0.25 : 0.02);
        world.playSound(at, won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.9f, won ? 1.2f : 0.7f);
        recent.add(0, b.name + "  " + PlinkoMenu.fmtMult(b.mult) + "  " + (b.payout >= b.bet ? "+" : "-") + Fmt.coins(Math.abs(b.payout - b.bet)));
        if (recent.size() > 4) recent.remove(recent.size() - 1);
        Player p = Bukkit.getPlayer(b.player);
        if (p != null) {
            Theme.send(p, Theme.MUTED.text(p, "Plinko board: " + PlinkoMenu.fmtMult(b.mult) + ". ").append(b.payout > 0
                    ? (won ? Theme.WIN : Theme.GOLD).text(p, "You got " + Fmt.coins(b.payout) + " coins back on " + Fmt.coins(b.bet) + ".")
                    : Theme.LOSS.text(p, "You lost " + Fmt.coins(b.bet) + " coins.")));
            plugin.afterBet(p, "Plinko", b.bet, b.payout);
        }
    }

    private void render() {
        List<Component> lines = new ArrayList<>(List.of(title("PLINKO"), line(Theme.MUTED, "Drop a ball  ·  land on a multiplier")));
        if (recent.isEmpty()) lines.add(line(Theme.WIN, "Click a pedestal to play"));
        for (String r : recent) lines.add(line(Theme.TEXT, r));
        main.set(lines);
        for (int b = 0; b < 9; b++) {
            double m = PlinkoMenu.TABLES[shownRisk][b];
            bins[b].set(List.of(PlinkoMenu.binTheme(m).text(null, PlinkoMenu.fmtMult(m)).decoration(TextDecoration.BOLD, b == flashBin)));
        }
        for (int i = 0; i < 3; i++) peds[i].set(List.of(
                (i == 0 ? Theme.WIN : i == 1 ? Theme.GOLD : Theme.LOSS).text(null, PED_LABEL[i]).decoration(TextDecoration.BOLD, true),
                line(Theme.MUTED, "click to drop")));
    }

    @Override public void removeHolos() { main.remove(); for (Holo h : bins) h.remove(); for (Holo h : peds) h.remove(); }
}
