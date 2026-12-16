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
    static final byte[] LANE_COL = {Screen.RED, Screen.BLUE, Screen.GREEN, Screen.YELLOW, Screen.ORANGE};
    static final net.kyori.adventure.text.format.NamedTextColor[] NAME_COL = {net.kyori.adventure.text.format.NamedTextColor.RED, net.kyori.adventure.text.format.NamedTextColor.BLUE,
            net.kyori.adventure.text.format.NamedTextColor.GREEN, net.kyori.adventure.text.format.NamedTextColor.YELLOW, net.kyori.adventure.text.format.NamedTextColor.GOLD};
    static final org.bukkit.Color[] DYE = {org.bukkit.Color.RED, org.bukkit.Color.BLUE, org.bukkit.Color.LIME, org.bukkit.Color.YELLOW, org.bukkit.Color.ORANGE};
    private int leader = -1, musicTick;
    private long lastTickSound;
    private Holo countdown;   // floats over the start line while bets are open; gone once they're off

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
        set(-1, 0, 0, Material.POLISHED_ANDESITE); set(1, 0, 0, Material.POLISHED_ANDESITE);
        for (int x = -2; x <= 2; x++) { set(x, 0, 1, Material.POLISHED_ANDESITE); set(x, 0, 2, Material.POLISHED_ANDESITE); }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -1; x <= 1; x++) for (int y = 1; y <= 2; y++) set(x, y, 1, Material.AIR);
        for (int y = 1; y <= 3; y++) { set(-2, y, 1, Material.QUARTZ_PILLAR); set(2, y, 1, Material.QUARTZ_PILLAR); }
        for (int x = -1; x <= 1; x++) set(x, 3, 1, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-2, 4, 1, Material.SEA_LANTERN); set(2, 4, 1, Material.SEA_LANTERN);
        seat(0, 0, -1);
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
                org.bukkit.inventory.ItemStack armour = new org.bukkit.inventory.ItemStack(Material.LEATHER_HORSE_ARMOR);
                org.bukkit.inventory.meta.LeatherArmorMeta am = (org.bukkit.inventory.meta.LeatherArmorMeta) armour.getItemMeta();
                am.setColor(DYE[lane]); armour.setItemMeta(am);
                h.getInventory().setArmor(armour);
                h.customName(Component.text("#" + (lane + 1) + " " + NAMES[lane], NAME_COL[lane]).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true));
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
        Material[] icons = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL, Material.ORANGE_WOOL};   // same colours as the horses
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
                int ln = Integer.parseInt(lane);
                Theme.send(pl, Theme.MUTED.text(pl, "You backed ").append(Component.text("#" + (ln + 1) + " " + NAMES[ln], NAME_COL[ln]))
                        .append(Theme.MUTED.text(pl, " with " + Fmt.coins(w) + " coins. Click the booth again to back another horse.")));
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
        JsonArray o = odds();
        if (o != null && !running) for (int i = 0; i < 5; i++) if (horses[i] != null)
            horses[i].customName(Component.text("#" + (i + 1) + " " + NAMES[i] + " ", NAME_COL[i]).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true)
                    .append(Component.text(Fmt.mult(o.get(i).getAsJsonObject().get("multiplier").getAsDouble()), net.kyori.adventure.text.format.NamedTextColor.WHITE)));
        if (r != null && "betting".equals(r.get("status").getAsString()) && !r.get("closesInMs").isJsonNull()) {
            long left = r.get("closesInMs").getAsLong() - (now - stateAt);
            if (left <= 10_000 && left > 0 && now - lastTickSound >= 1000) {
                lastTickSound = now;
                world.playSound(loc(0, 1, 1), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, left <= 3000 ? 2f : 1.4f);
                announce(Component.text("Race starts in " + secs(left) + "!  ", net.kyori.adventure.text.format.NamedTextColor.GOLD)
                        .append(Component.text("Click the booth to bet", net.kyori.adventure.text.format.NamedTextColor.GRAY)));
            }
        }
        trackCountdown(r, now);
        if (!running && runner == null && now > showWinnerUntil) for (int i = 0; i < 5; i++) if (horses[i] != null) horses[i].teleport(at(i, startZ()));
        if (now - lastDraw > 500) draw(now);
    }

    /** "NEXT RACE / starts in 23s" floating over the horses at the start line, for everyone at the track. */
    private void trackCountdown(JsonObject r, long now) {
        boolean show = r != null && "betting".equals(r.get("status").getAsString()) && !r.get("closesInMs").isJsonNull();
        long left = show ? r.get("closesInMs").getAsLong() - (now - stateAt) : 0;
        if (!show || left <= 0) { if (countdown != null) { countdown.remove(); countdown = null; } return; }
        if (countdown == null) {
            double dz = finishZ() > startZ() ? 2 : -2;
            countdown = new Holo(new Location(world, laneX(2), y() + 4.2, startZ() + dz));
        }
        var gold = net.kyori.adventure.text.format.NamedTextColor.GOLD;
        countdown.set(List.of(
                Component.text("NEXT RACE", gold).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true),
                Component.text("starts in " + secs(left), left <= 10_000 ? net.kyori.adventure.text.format.NamedTextColor.RED : net.kyori.adventure.text.format.NamedTextColor.WHITE)
                        .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true),
                Component.text("bet at the booth", net.kyori.adventure.text.format.NamedTextColor.GRAY)));
    }

    /** Where horse `lane` is, as a share of the track, t ms into the race (the finishing order decides who arrives first). */
    static double progress(int lane, int rank, long t, long raceMs) {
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
            if (musicTick++ % 3 == 0) music(musicTick / 3);
            JsonArray order = r.getAsJsonArray("order");
            int lead = -1; double best = -1;
            for (int rank = 0; rank < 5; rank++) {
                int lane = order.get(rank).getAsInt();
                if (horses[lane] == null || !horses[lane].isValid()) continue;
                double pr = progress(lane, rank, t, race);
                if (pr > best) { best = pr; lead = lane; }
                double z = startZ() + (finishZ() - startZ()) * pr;
                horses[lane].teleport(at(lane, z));
                if (pr < 1) world.spawnParticle(Particle.DUST, at(lane, z - 0.8).add(0, 0.3, 0), 3, 0.2, 0.1, 0.2, 0,
                        new Particle.DustOptions(DYE[lane], 1.3f));
            }
            if (t % 400 < 60) world.playSound(at(2, startZ() + (finishZ() - startZ()) * Math.min(1, best)), Sound.ENTITY_HORSE_GALLOP, 1f, 0.9f + (float) Math.random() * 0.3f);
            if (lead >= 0 && lead != leader && best < 0.97) {
                leader = lead;
                announce(Component.text("#" + (lead + 1) + " " + NAMES[lead], NAME_COL[lead]).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true)
                        .append(Component.text(best < 0.15 ? " breaks out in front!" : best > 0.75 ? " leads down the stretch!" : " takes the lead!", net.kyori.adventure.text.format.NamedTextColor.WHITE)));
                world.playSound(horses[lead].getLocation(), Sound.ENTITY_HORSE_ANGRY, 0.8f, 1.2f);
            }
        }, 1L, 1L);
        leader = -1; musicTick = 0;
        world.playSound(at(2, startZ()), Sound.BLOCK_BELL_USE, 2f, 1f);
        world.playSound(at(2, startZ()), Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 2f, 1f);
        announce(Component.text("And they're off!", net.kyori.adventure.text.format.NamedTextColor.GOLD).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true));
    }

    /** A line above the hotbar for everyone near the track or the booth (works on every client version). */
    private void announce(Component c) {
        Location mid = at(2, (startZ() + finishZ()) / 2);
        for (Player p : world.getPlayers())
            if (p.getLocation().distanceSquared(mid) < 70 * 70 || p.getLocation().distanceSquared(loc(0, 1, 1)) < 30 * 30) p.sendActionBar(c);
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
            world.spawnParticle(Particle.FIREWORK, l, 60, 0.8, 0.8, 0.8, 0.15);
            world.spawnParticle(Particle.DUST, l, 40, 0.8, 0.8, 0.8, 0, new Particle.DustOptions(DYE[lastWinner], 2f));
            world.playSound(l, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 2f, 1f);
            world.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.5f, 1f);
        }
        fanfare();
        final int w = lastWinner;
        announce(Component.text("#" + (w + 1) + " " + NAMES[w], NAME_COL[w]).decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true)
                .append(Component.text(" wins the race!", net.kyori.adventure.text.format.NamedTextColor.WHITE)));
        settlePlayers(last, "Horses", (p, t) -> Theme.MUTED.text(p, "#" + (w + 1) + " " + NAMES[w] + " won the race. ").append(result(p, t[0], t[1])));
    }

    // ------------------------------------------------------------ music
    // An original galloping tune on note blocks for everyone near the track while a race runs (note-block
    // sounds exist on every client from 1.8 up). One step = 3 ticks; 32 steps loop. Numbers are note-block
    // semitones (0 = F#3, 6 = C4, 18 = C5), -1 = rest. Turn off with horse-track.music: false.
    private static final int[] MELODY = {
            6, -1, 10, -1, 13, -1, 18, -1, 13, -1, 10, -1, 13, 15, 17, -1,
            11, -1, 15, -1, 18, -1, 15, -1, 13, -1, 12, 10, 8, -1, 13, -1,
            6, -1, 10, -1, 13, -1, 18, -1, 20, -1, 18, -1, 17, 15, 13, -1,
            11, 13, 15, -1, 17, -1, 18, -1, 13, -1, 15, -1, 18, -1, -1, -1};
    private static final int[] BASS = {6, 6, 11, 13, 6, 6, 11, 13};   // one per 8 steps

    private static float pitch(int note) { return (float) Math.pow(2, (note - 12) / 12.0); }

    /** Players near the track (or the booth) hear the music at their own position, quietly. */
    private List<Player> listeners() {
        Location mid = at(2, (startZ() + finishZ()) / 2);
        List<Player> out = new ArrayList<>();
        for (Player p : world.getPlayers()) if (p.getLocation().distanceSquared(mid) < 60 * 60) out.add(p);
        return out;
    }

    private boolean musicOn() { return track() == null || track().getBoolean("music", true); }

    private void music(int step) {
        if (!musicOn()) return;
        int i = step % MELODY.length;
        for (Player p : listeners()) {
            Location l = p.getLocation();
            if (MELODY[i] >= 0) p.playSound(l, Sound.BLOCK_NOTE_BLOCK_HARP, 0.45f, pitch(MELODY[i]));
            if (i % 8 == 0) { p.playSound(l, Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, pitch(BASS[(i / 8) % BASS.length])); p.playSound(l, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.5f, 1f); }
            if (i % 8 == 4) p.playSound(l, Sound.BLOCK_NOTE_BLOCK_SNARE, 0.35f, 1f);
            if (i % 2 == 1) p.playSound(l, Sound.BLOCK_NOTE_BLOCK_HAT, 0.2f, 1.2f);
        }
    }

    /** A short rising fanfare when the winner crosses the line. */
    private void fanfare() {
        if (!musicOn()) return;
        int[] notes = {6, 10, 13, 18, 13, 18, 22};
        int[] at = {0, 3, 6, 9, 15, 18, 21};
        for (int k = 0; k < notes.length; k++) {
            final int n = notes[k];
            Bukkit.getScheduler().runTaskLater(plugin, () -> { for (Player p : listeners()) {
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, pitch(n));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HARP, 0.4f, pitch(n));
            } }, at[k]);
        }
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

    @Override public void removeHolos() { screen.remove(); removeHorses(); if (countdown != null) { countdown.remove(); countdown = null; } }
}
