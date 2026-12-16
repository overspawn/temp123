package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.Deque;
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
 * A one-click game against the house with a 3 x 2 screen (dice, limbo, slots). Click the emerald, pick a
 * bet, and the result plays out on the screen. Results from several players queue up and play in turn.
 *
 *   z=0: emerald button at x=0, blackstone either side
 *   z=1: screen, 3 x 2 maps (x -1..1, y 1..2); z=2: backing wall; quartz frame around it
 */
public abstract class InstantStation extends Station {
    protected final Screen screen;
    protected static final class Play { UUID player; String name; long wager, payout; JsonObject r; long start; }
    private final Deque<Play> queue = new ArrayDeque<>();
    protected Play current;
    protected long lastDraw;
    private final String game, label;

    protected InstantStation(BlockBet plugin, String id, String type, String game, String label, Location origin, BlockFace facing) {
        super(plugin, id, type, origin, facing);
        this.game = game; this.label = label;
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

    /** The bet choices shown in the bet menu (may be empty). */
    protected abstract List<BetMenu.Option> options();
    /** Request body for a choice (wager added later). */
    protected abstract JsonObject body(String choice);
    /** How long a result plays on the screen. */
    protected abstract long playMs();
    /** Draw the screen: current play (may be null) at time t ms into it. */
    protected abstract void draw(Play p, long t);
    protected abstract String summary(JsonObject r);

    @Override public void click(Player p, Block b, boolean left) {
        for (Play q : queue) if (q.player.equals(p.getUniqueId())) { Theme.send(p, Theme.MUTED.text(p, "Your " + game + " is up next on the screen.")); return; }
        if (current != null && current.player.equals(p.getUniqueId()) && System.currentTimeMillis() - current.start < playMs()) return;
        List<BetMenu.Option> opts = options();
        new BetMenu(plugin, p, label, opts, null, null, game.equals("Slots") ? "SPIN" : "PLAY", (pl, choice, s, w) -> {
            JsonObject body = body(choice);
            body.addProperty("wager", w);
            plugin.api().then(plugin.api().post(pl, "/table/" + type, body), r -> {
                Play q = new Play();
                q.player = pl.getUniqueId(); q.name = pl.getName(); q.wager = w; q.payout = r.get("payout").getAsLong(); q.r = r;
                queue.add(q);
                world.playSound(loc(0, 1, 1), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.5f);
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    /** A result made elsewhere (e.g. the keno picker menu) plays out on this screen. */
    public void enqueue(Player pl, long wager, JsonObject r) {
        Play q = new Play();
        q.player = pl.getUniqueId(); q.name = pl.getName(); q.wager = wager; q.payout = r.get("payout").getAsLong(); q.r = r;
        queue.add(q);
        world.playSound(loc(0, 1, 1), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.5f);
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (current != null && now - current.start >= playMs() + 1500) current = null;
        if ((current == null || now - current.start >= playMs() + 1500) && !queue.isEmpty()) { current = queue.poll(); current.start = now; }
        if (current != null && now - current.start >= playMs() && current.r != null && !current.r.has("_done")) finish(current);
        if (current != null || now - lastDraw > 2000) { lastDraw = now; draw(current, current == null ? 0 : now - current.start); screen.show(); }
    }

    private void finish(Play q) {
        q.r.addProperty("_done", true);
        boolean won = q.payout > q.wager;
        Location at = loc(0, 1.5, 0.5);
        if (won) world.spawnParticle(Particle.TOTEM_OF_UNDYING, at, 25, 0.6, 0.4, 0.2, 0.25);
        world.playSound(at, won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, won ? 1.2f : 0.8f);
        Player p = Bukkit.getPlayer(q.player);
        if (p != null) {
            Theme.send(p, Theme.MUTED.text(p, label + ": " + summary(q.r) + ". ").append(q.payout > 0
                    ? (won ? Theme.WIN : Theme.GOLD).text(p, "You got " + Fmt.coins(q.payout) + " coins back on " + Fmt.coins(q.wager) + ".")
                    : Theme.LOSS.text(p, "You lost " + Fmt.coins(q.wager) + " coins.")));
            plugin.afterBet(p, game, q.wager, q.payout);
        }
    }

    /** Header bar with the game name, and who is playing. */
    protected void header(String title, Play p) {
        screen.fill(0, 0, screen.width, screen.height, Screen.BLACK);
        screen.fill(0, 0, screen.width, 24, Screen.NAVY);
        screen.text(title, 8, 4, 2, Screen.GOLD);
        String who = p == null ? (queue.isEmpty() ? "click the emerald" : queue.size() + " waiting") : p.name + "  " + Fmt.coins(p.wager);
        screen.text(who, screen.width - 8 - Screen.textWidth(who, 1), 9, 1, p == null ? Screen.MUTED : Screen.WHITE);
    }

    /** Result banner along the bottom once the play is over. */
    protected void banner(Play p) {
        long w = p.wager, pay = p.payout;
        String msg = pay > w ? "WIN +" + Fmt.coins(pay - w) : pay == w ? "PUSH" : pay > 0 ? "BACK " + Fmt.coins(pay) : "LOSE -" + Fmt.coins(w);
        screen.fill(0, 216, screen.width, 40, Screen.NAVY);
        screen.textCentered(msg, screen.width / 2, 224, 3, pay > w ? Screen.GREEN : pay > 0 ? Screen.YELLOW : Screen.RED);
    }

    @Override public void removeHolos() { screen.remove(); }
}
