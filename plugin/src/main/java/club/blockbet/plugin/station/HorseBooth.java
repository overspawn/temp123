package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

/**
 * Horse racing booth. Bets go on one of five horses; one shared race for everyone at the track.
 * Real horses run down the five lanes of the race track in the map (positions in config.yml,
 * horse-track), and the booth's screen shows the odds, the countdown and the result.
 *
 *   z=0: emerald button at x=0;  z=1: screen 3 x 2 maps;  z=2: backing wall
 *
 * config.yml:
 *   horse-track:
 *     lanes-x: [213.5, 216.5, 219.5, 222.5, 225.5]   # lane centres, horse 1 to 5
 *     y: 41
 *     start-z: 153.5
 *     finish-z: 199.5
 */
public final class HorseBooth extends Station {
    static final String[] NAMES = {"Thunder", "Biscuit", "Comet", "Pickles", "Rocket"};
    static final Horse.Color[] COLOURS = {Horse.Color.BLACK, Horse.Color.CHESTNUT, Horse.Color.WHITE, Horse.Color.CREAMY, Horse.Color.DARK_BROWN};
    private static final byte[] LANE_COL = {Screen.RED, Screen.BLUE, Screen.GREEN, Screen.GOLD, Screen.ORANGE};

    private final Screen screen;
    private final Horse[] horses = new Horse[5];
    private JsonObject state;
    private long stateAt, lastDraw, lastSeen = -1, showWinnerUntil;
    private int lastWinner = -1;
    private BukkitTask runner;

    public HorseBooth(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "horses", origin, facing);
        screen = new Screen(this, -1, 2, 1, 3, 2);
    }

    @Override protected void layout() {
        set(0, 0, 0, Material.EMERALD_BLOCK);
        set(-1, 0, 0, Material.POLISHED_BLACKSTONE_BRICKS); set(1, 0, 0, Material.POLISHED_BLACKSTONE_BRICKS);
        for (int x = -2; x <= 2; x++) { set(x, 0, 1, Material.POLISHED_BLACKSTONE_BRICKS); set(x, 0, 2, Material.POLISHED_BLACKSTONE_BRICKS); }
        screen.layoutWall(Material.BLACK_CONCRETE);
        for (int x = -1; x <= 1; x++) for (int y = 1; y <= 2; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 3; y++) { set(-2, y, 1, Material.DARK_OAK_LOG); set(2, y, 1, Material.DARK_OAK_LOG); }
        for (int x = -1; x <= 1; x++) set(x, 3, 1, x == 0 ? Material.GOLD_BLOCK : Material.SPRUCE_PLANKS);
        set(-2, 4, 1, Material.LANTERN); set(2, 4, 1, Material.LANTERN);
    }

    // ------------------------------------------------------------ track
    private ConfigurationSection track() { return plugin.getConfig().getConfigurationSection("horse-track"); }
    private double laneX(int i) {
        List<Double> xs = track() == null ? List.of() : track().getDoubleList("lanes-x");
        return xs.size() == 5 ? xs.get(i) : 213.5 + 3 * i;
    }
    private double y() { return track() == null ? 41 : track().getDouble("y", 41); }
    private double startZ() { return track() == null ? 153.5 : track().getDouble("start-z", 153.5); }
    private double finishZ() { return track() == null ? 199.5 : track().getDouble("finish-z", 199.5); }
    private Location at(int lane, double z) {
        Location l = new Location(world, laneX(lane), y(), z);
        l.setYaw(finishZ() > startZ() ? 0 : 180);
        return l;
    }

    private void ensureHorses() {
        for (int i = 0; i < 5; i++) {
            if (horses[i] != null && horses[i].isValid()) continue;
            Location l = at(i, startZ());
            if (!l.isChunkLoaded()) continue;
            final int lane = i;
            horses[i] = world.spawn(l, Horse.class, h -> {
                h.setAI(false); h.setInvulnerable(true); h.setSilent(true); h.setPersistent(false);
                h.setTamed(true); h.setAdult(); h.setColor(COLOURS[lane]); h.setStyle(Horse.Style.NONE);
                h.getInventory().setSaddle(new org.bukkit.inventory.ItemStack(Material.SADDLE));
                h.customName(Theme.TEXT.text(null, "#" + (lane + 1) + " " + NAMES[lane]));
                h.setCustomNameVisible(true);
                h.addScoreboardTag("blockbet-holo");
            });
        }
    }

    private void removeHorses() {
        for (int i = 0; i < 5; i++) { if (horses[i] != null) horses[i].remove(); horses[i] = null; }
        if (runner != null) { runner.cancel(); runner = null; }
    }

    // ------------------------------------------------------------ betting
    private JsonObject round() { return state == null || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round"); }
    private JsonArray odds() {
        JsonObject r = round();
        if (r != null && r.has("horses")) return r.getAsJsonArray("horses");
        if (state != null && state.has("next") && !state.get("next").isJsonNull()) return state.getAsJsonObject("next").getAsJsonArray("horses");
        return null;
    }

    @Override public void click(Player p, Block b, boolean left) {
        JsonObject r = round();
        if (r != null && "running".equals(r.get("status").getAsString())) { Theme.send(p, Theme.MUTED.text(p, "This race is running. Bet on the next one.")); return; }
        JsonArray o = odds();
        if (o == null) { Theme.send(p, Theme.MUTED.text(p, "Loading the odds, try again in a second.")); lastPollMs = 0; return; }
        Material[] icons = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL, Material.ORANGE_WOOL};
        List<BetMenu.Option> opts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            double m = o.get(i).getAsJsonObject().get("multiplier").getAsDouble();
            opts.add(new BetMenu.Option(String.valueOf(i), icons[i], i == 0 ? Theme.LOSS : i == 1 ? Theme.ACCENT : i == 2 ? Theme.WIN : Theme.GOLD,
                    "#" + (i + 1) + " " + NAMES[i] + "  pays " + Fmt.mult(m)));
        }
        new BetMenu(plugin, p, "Horse racing", opts, null, null, "BET", (pl, lane, s, w) -> {
            JsonObject body = new JsonObject();
            body.addProperty("station", id); body.addProperty("lane", Integer.parseInt(lane)); body.addProperty("wager", w);
            plugin.api().then(plugin.api().post(pl, "/table/horses", body), res -> {
                Theme.send(pl, Theme.MUTED.text(pl, "You backed #" + (Integer.parseInt(lane) + 1) + " " + NAMES[Integer.parseInt(lane)] + " with " + Fmt.coins(w) + " coins. Watch the track!"));
                pl.playSound(pl.getLocation(), Sound.ENTITY_HORSE_AMBIENT, 0.7f, 1.2f);
                state = res; stateAt = System.currentTimeMillis(); lastPollMs = 0;
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    // ------------------------------------------------------------ race
    @Override public void tick(long now) {
        screen.ensure();
        ensureHorses();
        JsonObject r = round();
        boolean running = r != null && "running".equals(r.get("status").getAsString());
        poll(now, running ? 500 : 1000, "/table/state", this::onState, "station", id, "game", "horses");
        if (running && runner == null) startRunner();
        if (!running && runner == null && now > showWinnerUntil) for (int i = 0; i < 5; i++) if (horses[i] != null) horses[i].teleport(at(i, startZ()));
        if (now - lastDraw > 500) draw(now);
    }

    /** Where horse `lane` is, as a share of the track, t ms into the race (the finishing order decides who arrives first). */
    double progress(int lane, int rank, long t, long raceMs) {
        double T = raceMs * (0.80 + 0.035 * rank);
        double f = Math.min(1, t / T);
        double wobble = 0.05 * Math.sin(t / 700.0 + lane * 1.7) * (1 - f);
        return Math.max(0, Math.min(1, f * f * (3 - 2 * f) * 0.9 + f * 0.1 + wobble));
    }

    private void startRunner() {
        runner = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            JsonObject r = round();
            if (r == null || !"running".equals(r.get("status").getAsString()) || !r.has("order")) { if (runner != null) { runner.cancel(); runner = null; } return; }
            long t = r.get("elapsedMs").getAsLong() + (System.currentTimeMillis() - stateAt);
            long race = r.get("raceMs").getAsLong();
            JsonArray order = r.getAsJsonArray("order");
            for (int rank = 0; rank < 5; rank++) {
                int lane = order.get(rank).getAsInt();
                if (horses[lane] == null || !horses[lane].isValid()) continue;
                double z = startZ() + (finishZ() - startZ()) * progress(lane, rank, t, race);
                horses[lane].teleport(at(lane, z));
            }
            if (t % 1000 < 60) world.playSound(at(2, startZ() + (finishZ() - startZ()) * Math.min(1, t / (double) race)), Sound.ENTITY_HORSE_GALLOP, 0.9f, 1f);
        }, 1L, 1L);
        world.playSound(at(2, startZ()), Sound.ENTITY_HORSE_ANGRY, 1f, 1f);
    }

    private void onState(JsonObject s) {
        state = s; stateAt = System.currentTimeMillis();
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long rid = last.get("id").getAsLong();
        if (lastSeen < 0) { lastSeen = rid; return; }
        if (rid == lastSeen) return;
        lastSeen = rid;
        lastWinner = Integer.parseInt(last.get("result").getAsString().split(",")[0]);
        showWinnerUntil = System.currentTimeMillis() + 6000;
        if (runner != null) { runner.cancel(); runner = null; }
        if (horses[lastWinner] != null) {
            Location l = horses[lastWinner].getLocation().add(0, 2, 0);
            world.spawnParticle(Particle.FIREWORK, l, 40, 0.6, 0.6, 0.6, 0.1);
            world.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        }
        final int w = lastWinner;
        settlePlayers(last, "Horses", (p, t) -> Theme.MUTED.text(p, "#" + (w + 1) + " " + NAMES[w] + " won the race. ").append(result(p, t[0], t[1])));
    }

    // ------------------------------------------------------------ screen
    private void draw(long now) {
        lastDraw = now;
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 24, Screen.NAVY);
        s.text("HORSE RACING", 8, 5, 2, Screen.GOLD);
        JsonObject r = round();
        String status;
        if (now < showWinnerUntil && lastWinner >= 0) status = "#" + (lastWinner + 1) + " " + NAMES[lastWinner] + " WINS!";
        else if (r == null) status = "click the emerald to bet";
        else if ("running".equals(r.get("status").getAsString())) status = "THEY'RE OFF!";
        else {
            long closes = r.get("closesInMs").isJsonNull() ? 0 : r.get("closesInMs").getAsLong() - (now - stateAt);
            status = "race starts in " + secs(Math.max(0, closes));
        }
        s.text(status, 384 - 8 - Screen.textWidth(status, 1), 9, 1, Screen.WHITE);
        JsonArray o = odds();
        for (int i = 0; i < 5; i++) {
            int y = 32 + i * 36;
            boolean win = now < showWinnerUntil && i == lastWinner;
            s.fill(8, y, 368, 32, win ? Screen.GREEN : Screen.PANEL);
            s.fill(8, y, 10, 32, LANE_COL[i]);
            s.text("#" + (i + 1) + " " + NAMES[i], 26, y + 9, 2, win ? Screen.BLACK : Screen.WHITE);
            if (o != null) {
                String m = Fmt.mult(o.get(i).getAsJsonObject().get("multiplier").getAsDouble());
                s.text(m, 368 - Screen.textWidth(m, 2), y + 9, 2, win ? Screen.BLACK : Screen.GOLD);
            }
            if (r != null) {
                long n = 0, total = 0;
                for (JsonElement e : r.getAsJsonArray("bets")) {
                    JsonObject b = e.getAsJsonObject();
                    if (b.get("choice").getAsString().equals(String.valueOf(i))) { n++; total += b.get("wager").getAsLong(); }
                }
                if (n > 0) s.text(n + " bet" + (n == 1 ? "" : "s") + "  " + Fmt.coins(total), 200, y + 12, 1, Screen.MUTED);
            }
        }
        s.show();
    }

    @Override public void removeHolos() { screen.remove(); removeHorses(); }
}
