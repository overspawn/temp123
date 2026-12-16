package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.map.MapPalette;

/**
 * Slot machine: the 5 x 5 tumble slots played on the machine's own screen. Click the emerald, pick
 * SPIN or BONUS BUY and a wager; the menu closes and the spin plays out on the screen in front of you
 * (anyone walking past can watch). Sounds play to the player alone; particles are for everyone.
 *
 * Symbols are drawn as pixel-art Minecraft items. Wins get louder and brighter with their size: a 2x
 * dings, a 10x counts up with fireworks, a 100x shakes the room.
 */
public final class SlotMachine extends Station {
    private static final int BUY_COST = 100;
    private static final int CELL = 44, GX = 8, GY = 28, SCALE = 3;

    // ------------------------------------------------------------ item pictures (12 x 12, drawn 3x)
    private record Sprite(String[] rows, Map<Character, Byte> pal) {}

    @SuppressWarnings("deprecation")
    private static byte rgb(int r, int g, int b) { return MapPalette.matchColor(r, g, b); }

    private static Map<Character, Byte> pal(Object... kv) {
        Map<Character, Byte> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 4) m.put((Character) kv[i], rgb((Integer) kv[i + 1], (Integer) kv[i + 2], (Integer) kv[i + 3]));
        return m;
    }

    private static final String[] INGOT = {
            "............", "............", "............", "....kkkkkk..", "...kWWWWWSk.", "..kWWWWWSSk.",
            ".kWWWWWSSSk.", ".kSSSSSSSdk.", ".kSSSSSSdk..", ".kdddddddk..", "..kkkkkkk...", "............"};

    private static final Sprite[] SPRITES = {
            new Sprite(new String[]{   // coal
                    "............", "....kkkk....", "..kkgggDkk..", ".kggDggggDk.", ".kgggghgggk.", "kggDgggggDgk",
                    "kgggggDggggk", "kgDggggggDgk", ".kgggDggggk.", ".kgggggDgk..", "..kkgggkk...", "....kkk....."},
                    pal('k', 20, 20, 24, 'g', 55, 55, 62, 'D', 100, 100, 110, 'h', 150, 150, 160)),
            new Sprite(new String[]{   // redstone
                    "............", "....r.......", "...rRr...r..", "....r...rRr.", ".r.......r..", "rRr..rr.....",
                    ".r..rRhr....", ".....rr..r..", "..r.....rRr.", ".rRr..r..r..", "..r..rRr....", "......r....."},
                    pal('r', 140, 10, 10, 'R', 235, 30, 30, 'h', 255, 130, 130)),
            new Sprite(new String[]{   // lapis
                    "............", "....bbbb....", "...bBBLBb...", "..bBBBBBBb..", ".bBLBBBBLBb.", ".bBBBBLBBBb.",
                    ".bBBBBBBBBb.", ".bBLBBBBLBb.", "..bBBBBBBb..", "...bBBLBb...", "....bbbb....", "............"},
                    pal('b', 20, 40, 120, 'B', 40, 85, 205, 'L', 130, 175, 255)),
            new Sprite(INGOT, pal('k', 60, 60, 66, 'W', 240, 240, 240, 'S', 190, 190, 196, 'd', 145, 145, 152)),   // iron
            new Sprite(INGOT, pal('k', 120, 80, 10, 'W', 255, 250, 150, 'S', 250, 205, 40, 'd', 205, 140, 20)),    // gold
            new Sprite(new String[]{   // emerald
                    ".....kk.....", "....kEEk....", "...keEEEk...", "..keEEEEEk..", "..kEEEEEEk..", "..kEEEEEDk..",
                    "..kEEEEEDk..", "..kEEEEDDk..", "..kEEEEDDk..", "...kEEDDk...", "....kDDk....", ".....kk....."},
                    pal('k', 10, 80, 30, 'E', 30, 195, 80, 'e', 170, 255, 190, 'D', 20, 130, 55)),
            new Sprite(new String[]{   // diamond
                    "............", "............", "...kkkkkk...", "..kwwCCCCk..", ".kwCCCCCCDk.", "kCCCCCCCCDDk",
                    ".kCCCCCCDDk.", "..kCCCCDDk..", "...kCCDDk...", "....kCDk....", ".....kk.....", "............"},
                    pal('k', 20, 90, 100, 'C', 80, 232, 232, 'w', 225, 255, 255, 'D', 40, 170, 180)),
            new Sprite(new String[]{   // golden-red apple
                    "......s.....", "......s.ll..", ".....sll....", "..kkkskkk...", ".kRRRRRRRk..", "kRwRRRRRRRk.",
                    "kRwRRRRRRRk.", "kRRRRRRRRRk.", "kRRRRRRRRdk.", ".kRRRRRRdk..", "..kRRkRRk...", "...kk.kk...."},
                    pal('k', 70, 10, 10, 'R', 225, 30, 30, 'w', 255, 175, 175, 'd', 150, 15, 15, 'l', 60, 175, 50, 's', 95, 60, 30)),
            new Sprite(new String[]{   // nether star (scatter)
                    ".....kk.....", "....kwwk....", "....kwYk....", "kkkkwYYwkkkk", "kwwYYYYYYwwk", ".kwYYYYYYwk.",
                    "..kwYYYYwk..", "..kwYwwYwk..", ".kwYk..kYwk.", ".kwk....kwk.", "kwk......kwk", "kk........kk"},
                    pal('k', 110, 110, 135, 'w', 252, 252, 252, 'Y', 255, 248, 190)),
    };

    private void sprite(int i, int x, int y) {
        Sprite s = SPRITES[i];
        for (int r = 0; r < s.rows().length; r++) {
            String row = s.rows()[r];
            for (int c = 0; c < row.length(); c++) {
                Byte col = s.pal().get(row.charAt(c));
                if (col != null) screen.fill(x + c * SCALE, y + r * SCALE, SCALE, SCALE, col);
            }
        }
    }

    // ------------------------------------------------------------ timeline
    private record Cue(Sound sound, float pitch, float volume) {}
    private static Cue cue(Sound s, float pitch) { return new Cue(s, pitch, 0.7f); }
    private static Cue cue(Sound s, float pitch, float volume) { return new Cue(s, pitch, volume); }

    /**
     * One picture on the screen, from `at` ms into the play. counter: the number in the banner (count-up);
     * fx: particles at the machine (0 none .. 4 epic); flash: the frame lights up.
     */
    private record Shot(long at, JsonArray grid, Set<Integer> lit, boolean popped, int spinsLeft, int mult, long spinWin, long total,
                        String banner, long counter, int fx, boolean flash, List<Cue> cues) {}

    private static final class Play { UUID player; String name; long wager, bet, payout; JsonObject r; long start; List<Shot> shots; int shown = -1; boolean finished; }

    private final Screen screen;
    private final Deque<Play> queue = new ArrayDeque<>();
    private Play current;
    private long lastIdle;

    public SlotMachine(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "slots", origin, facing);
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

    // ------------------------------------------------------------ play
    @Override public void click(Player p, Block b, boolean left) {
        for (Play q : queue) if (q.player.equals(p.getUniqueId())) { Theme.send(p, Theme.MUTED.text(p, "Your spin is up next on the screen.")); return; }
        if (current != null && current.player.equals(p.getUniqueId()) && !current.finished) { Theme.send(p, Theme.MUTED.text(p, "Your spin is still playing on the screen.")); return; }
        new BetMenu(plugin, p, "Slot machine", List.of(
                new BetMenu.Option("spin", Material.EMERALD, Theme.WIN, "Spin"),
                new BetMenu.Option("buy", Material.NETHER_STAR, Theme.GOLD, "Bonus buy (" + BUY_COST + "x bet, 10 free spins)")),
                null, null, "PLAY", (pl, choice, s, w) -> {
            boolean buy = "buy".equals(choice);
            JsonObject body = new JsonObject();
            if (buy) body.addProperty("bet", w); else body.addProperty("wager", w);
            plugin.api().then(plugin.api().post(pl, buy ? "/table/tumble/buy" : "/table/tumble", body), r -> {
                Play q = new Play();
                q.player = pl.getUniqueId(); q.name = pl.getName(); q.bet = w; q.wager = buy ? w * BUY_COST : w;
                q.payout = r.get("payout").getAsLong(); q.r = r; q.shots = shots(r, w);
                queue.add(q);
                pl.playSound(pl.getLocation(), Sound.BLOCK_DISPENSER_DISPENSE, 0.6f, 1.4f);
                if (current != null) Theme.send(pl, Theme.MUTED.text(pl, "You're in line: your spin plays on the screen next."));
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    private static long units(long bet, long hundredths) { return (long) Math.floor(bet * hundredths / 100.0); }

    /** 0 small, 1 nice (5x), 2 big (10x), 3 mega (25x), 4 epic (100x). */
    private static int tier(double x) { return x >= 100 ? 4 : x >= 25 ? 3 : x >= 10 ? 2 : x >= 5 ? 1 : 0; }
    private static final String[] TIER_NAME = {"WIN", "NICE WIN", "BIG WIN", "MEGA WIN", "EPIC WIN"};

    private static List<Cue> bigCues(int tier) {
        List<Cue> c = new ArrayList<>();
        c.add(cue(Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.8f));
        c.add(cue(Sound.BLOCK_NOTE_BLOCK_BELL, 1.5f, 0.9f));
        if (tier >= 1) { c.add(cue(Sound.ENTITY_FIREWORK_ROCKET_BLAST, 1f, 0.9f)); c.add(cue(Sound.BLOCK_NOTE_BLOCK_CHIME, 2f, 0.9f)); }
        if (tier >= 2) { c.add(cue(Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 1f, 1f)); c.add(cue(Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1f, 1f)); }
        if (tier >= 3) { c.add(cue(Sound.ITEM_TOTEM_USE, 1f, 0.8f)); c.add(cue(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.9f)); }
        if (tier >= 4) { c.add(cue(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.4f, 0.5f)); c.add(cue(Sound.ENTITY_ENDER_DRAGON_GROWL, 1.6f, 0.35f)); }
        return c;
    }

    /** Turn a result into timed pictures and sounds. */
    private static List<Shot> shots(JsonObject r, long bet) {
        List<Shot> out = new ArrayList<>();
        long[] t = {0};
        long[] total = {0};
        int[] left = {0}, mult = {0};
        java.util.function.BiConsumer<JsonObject, Boolean> spin = (s, free) -> {
            JsonArray frames = s.getAsJsonArray("frames");
            JsonArray first = frames.get(0).getAsJsonObject().getAsJsonArray("grid");
            int stars = s.has("stars") ? s.get("stars").getAsInt() : 0;
            List<Cue> land = new ArrayList<>(List.of(cue(Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 1f), cue(Sound.BLOCK_NOTE_BLOCK_HAT, 1.3f)));
            for (int k = 0; k < Math.min(stars, 6); k++) land.add(cue(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f + k * 0.2f, 0.9f));
            out.add(new Shot(t[0], first, Set.of(), false, left[0], mult[0], 0, total[0], null, 0, 0, false, land));
            t[0] += 550;
            long win = 0;
            for (int i = 0; i < frames.size(); i++) {
                JsonObject f = frames.get(i).getAsJsonObject();
                JsonArray wins = f.getAsJsonArray("wins");
                if (wins.isEmpty()) break;
                Set<Integer> lit = new HashSet<>();
                for (JsonElement w : wins) { lit.add(index(w.getAsJsonObject().get("symbol").getAsString())); win += w.getAsJsonObject().get("pay").getAsLong(); }
                double sx = win / 100.0;   // this spin so far, in bets
                JsonArray grid = f.getAsJsonArray("grid");
                List<Cue> hit = new ArrayList<>(List.of(cue(Sound.BLOCK_NOTE_BLOCK_PLING, Math.min(2f, 0.9f + i * 0.15f), 0.8f),
                        cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, Math.min(2f, 0.8f + i * 0.15f), 0.6f)));
                if (sx >= 2) hit.add(cue(Sound.BLOCK_NOTE_BLOCK_CHIME, Math.min(2f, 1f + i * 0.15f), 0.8f));
                if (sx >= 5) hit.add(cue(Sound.BLOCK_NOTE_BLOCK_BELL, Math.min(2f, 1.2f + i * 0.1f), 0.8f));
                out.add(new Shot(t[0], grid, lit, false, left[0], mult[0], units(bet, win), total[0], null, 0, sx >= 5 ? 1 : 0, sx >= 2, hit));
                t[0] += 500;
                out.add(new Shot(t[0], grid, lit, true, left[0], mult[0], units(bet, win), total[0], null, 0, 0, false,
                        List.of(cue(Sound.ENTITY_ITEM_PICKUP, 1.2f), cue(Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.4f, 0.6f))));
                t[0] += 300;
                out.add(new Shot(t[0], frames.get(i + 1).getAsJsonObject().getAsJsonArray("grid"), Set.of(), false, left[0], mult[0], units(bet, win), total[0],
                        null, 0, 0, false, List.of(cue(Sound.BLOCK_NOTE_BLOCK_HAT, 1.6f))));
                t[0] += 380;
            }
            JsonArray last = frames.get(frames.size() - 1).getAsJsonObject().getAsJsonArray("grid");
            long sTotal = s.get("total").getAsLong();
            if (free && s.has("multiplier")) mult[0] = s.get("multiplier").getAsInt();
            total[0] += units(bet, sTotal);
            boolean multiplied = sTotal > s.get("win").getAsLong();
            if (multiplied) {
                int tr = tier(sTotal / 100.0);
                List<Cue> c = new ArrayList<>(List.of(cue(Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.8f), cue(Sound.BLOCK_NOTE_BLOCK_BELL, 1.8f)));
                if (tr >= 2) c.addAll(bigCues(tr - 1));
                out.add(new Shot(t[0], last, Set.of(), false, left[0], mult[0], units(bet, sTotal), total[0], "x" + mult[0], units(bet, sTotal),
                        Math.max(1, tr - 1), true, c));
                t[0] += 1200 + tr * 250L;
            } else {
                out.add(new Shot(t[0], last, Set.of(), false, left[0], mult[0], units(bet, sTotal), total[0], null, 0, 0, false, List.of()));
                t[0] += 400;
            }
        };
        spin.accept(r.getAsJsonObject("base"), false);
        int fs = r.get("freeSpins").getAsInt();
        if (fs > 0) {
            left[0] = fs;
            JsonArray g = r.getAsJsonObject("base").getAsJsonArray("frames").get(0).getAsJsonObject().getAsJsonArray("grid");
            // the stars light up one after another, then the bonus opens
            for (int k = 0; k < 4; k++) {
                out.add(new Shot(t[0], g, Set.of(8), false, 0, 0, 0, total[0], null, 0, 0, k % 2 == 0,
                        List.of(cue(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f + k * 0.25f, 1f), cue(Sound.BLOCK_NOTE_BLOCK_CHIME, 1f + k * 0.25f))));
                t[0] += 260;
            }
            out.add(new Shot(t[0], g, Set.of(8), false, left[0], 0, 0, total[0], fs + " FREE SPINS", 0, 2, true,
                    List.of(cue(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f), cue(Sound.BLOCK_BEACON_ACTIVATE, 1.3f, 0.9f), cue(Sound.ENTITY_PLAYER_LEVELUP, 1.2f))));
            t[0] += 2200;
            for (JsonElement e : r.getAsJsonArray("free")) {
                JsonObject s = e.getAsJsonObject();
                left[0]--;
                spin.accept(s, true);
                if (s.has("retrigger")) {
                    left[0] += s.get("retrigger").getAsInt();
                    out.add(new Shot(t[0], null, Set.of(), false, left[0], mult[0], 0, total[0], "+" + s.get("retrigger").getAsInt() + " SPINS", 0, 1, true,
                            List.of(cue(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.3f), cue(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.5f, 1f))));
                    t[0] += 1400;
                }
            }
        }
        // the result: small wins show at once, bigger ones count up while the sounds climb
        long payout = r.get("payout").getAsLong();
        double x = (double) payout / bet;
        int tr = tier(x);
        if (payout <= 0) {
            out.add(new Shot(t[0], null, Set.of(), false, 0, mult[0], 0, 0, "NO WIN", 0, 0, false, List.of(cue(Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.5f))));
            out.add(new Shot(t[0] + 1500, null, Set.of(), false, 0, mult[0], 0, 0, "NO WIN", 0, 0, false, List.of()));
            return out;
        }
        String name = x >= 1000 ? "MAX WIN" : TIER_NAME[tr];
        if (x >= 2) {
            int steps = 6 + tr * 7;
            long gap = 70 + tr * 15L;
            for (int i = 1; i < steps; i++) {
                double f = 1 - Math.pow(1 - (double) i / steps, 2);   // eases out
                out.add(new Shot(t[0], null, Set.of(), false, 0, mult[0], 0, payout, name, (long) (payout * f), 0, i % 2 == 0,
                        List.of(cue(Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f + 1.2f * i / steps, 0.6f), cue(Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f + 1.4f * i / steps, 0.5f))));
                t[0] += gap;
            }
        }
        out.add(new Shot(t[0], null, Set.of(), false, 0, mult[0], 0, payout, name, payout, tr, true, x >= 2 ? bigCues(tr) : List.of(cue(Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.2f))));
        out.add(new Shot(t[0] + 2500 + tr * 900L, null, Set.of(), false, 0, mult[0], 0, payout, name, payout, 0, false, List.of()));   // keeps the result up
        return out;
    }

    static int index(String sym) {
        String[] names = {"coal", "redstone", "lapis", "iron", "gold", "emerald", "diamond", "apple", "star"};
        for (int i = 0; i < names.length; i++) if (names[i].equals(sym)) return i;
        return 0;
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (current == null || current.finished && now - current.start > current.shots.get(current.shots.size() - 1).at()) {
            current = queue.poll();
            if (current != null) current.start = now;
        }
        if (current == null) { if (now - lastIdle > 2000) { lastIdle = now; idle(now); } return; }
        Play q = current;
        long t = now - q.start;
        int k = q.shown;
        while (k + 1 < q.shots.size() && q.shots.get(k + 1).at() <= t) k++;
        if (k != q.shown) {
            JsonArray grid = null;
            for (int i = k; i >= 0 && grid == null; i--) grid = q.shots.get(i).grid();
            Player p = Bukkit.getPlayer(q.player);
            for (int i = q.shown + 1; i <= k; i++) {
                Shot s = q.shots.get(i);
                if (p != null) for (Cue c : s.cues()) p.playSound(p.getLocation(), c.sound(), c.volume(), c.pitch());
                effects(s.fx());
            }
            q.shown = k;
            draw(q, q.shots.get(k), grid, now);
            if (k >= q.shots.size() - 2 && !q.finished) finish(q);
        }
    }

    /** Particles in front of the screen, bigger for bigger wins. Everyone nearby sees them. */
    private void effects(int fx) {
        if (fx <= 0) return;
        Location c = loc(0, 2, 0.6);
        world.spawnParticle(Particle.HAPPY_VILLAGER, c, 12 * fx, 0.9, 0.5, 0.2, 0);
        if (fx >= 2) world.spawnParticle(Particle.FIREWORK, c, 40 * fx, 0.6, 0.6, 0.3, 0.12);
        if (fx >= 3) world.spawnParticle(Particle.TOTEM_OF_UNDYING, c, 60, 0.8, 0.6, 0.3, 0.35);
        if (fx >= 4) for (int i = 1; i <= 4; i++) {
            final int k = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                world.spawnParticle(Particle.FIREWORK, loc(k % 2 == 0 ? -1.5 : 1.5, 3.5, 0.6), 80, 0.3, 0.3, 0.3, 0.2);
                world.spawnParticle(Particle.TOTEM_OF_UNDYING, c, 50, 1, 0.8, 0.3, 0.4);
            }, k * 8L);
        }
    }

    private void finish(Play q) {
        q.finished = true;
        double x = (double) q.payout / q.bet;
        Player p = Bukkit.getPlayer(q.player);
        if (p == null) return;
        int fs = q.r.get("freeSpins").getAsInt();
        Theme.send(p, Theme.MUTED.text(p, "Slot machine: " + (fs > 0 ? fs + " free spins, " : "") + Fmt.mult(x) + ". ").append(q.payout > 0
                ? (q.payout > q.wager ? Theme.WIN : Theme.GOLD).text(p, "You got " + Fmt.coins(q.payout) + " coins on " + Fmt.coins(q.wager) + ".")
                : Theme.LOSS.text(p, "You lost " + Fmt.coins(q.wager) + " coins.")));
        if (x >= 25) for (Player o : world.getPlayers())
            if (!o.equals(p) && o.getLocation().distanceSquared(loc(0, 0, 0)) < 30 * 30)
                Theme.send(o, Theme.GOLD.text(o, q.name + " just hit " + Fmt.mult(x) + " on the slot machine!"));
        plugin.afterBet(p, "Slots", q.wager, q.payout);
    }

    // ------------------------------------------------------------ drawing
    private void cell(int c, int r, JsonElement e, boolean lit, boolean popped) {
        int x = GX + c * CELL, y = GY + r * CELL;
        screen.fill(x, y, CELL - 4, CELL - 4, lit ? Screen.GOLD : Screen.PANEL);
        if (popped && lit) {   // a burst where the symbol was
            screen.fill(x + 4, y + 4, CELL - 12, CELL - 12, Screen.YELLOW);
            screen.fill(x + 12, y + 12, CELL - 28, CELL - 28, Screen.WHITE);
            return;
        }
        if (e.isJsonObject()) {
            screen.dot(x + 20, y + 20, 17, Screen.PURPLE);
            screen.dot(x + 20, y + 20, 13, Screen.ORANGE);
            screen.textCentered("x" + e.getAsJsonObject().get("orb").getAsInt(), x + 20, y + 15, 1, Screen.BLACK);
            return;
        }
        if (lit) screen.fill(x + 2, y + 2, CELL - 8, CELL - 8, Screen.YELLOW);
        sprite(e.getAsInt(), x + 2, y + 2);
    }

    private void frame(String who, boolean flash, long now) {
        screen.fill(0, 0, screen.width, screen.height, flash ? Screen.GOLD : Screen.BLACK);
        screen.fill(3, 3, screen.width - 6, screen.height - 6, Screen.BLACK);
        screen.fill(0, 0, screen.width, 22, Screen.NAVY);
        screen.text("SLOTS", 8, 4, 2, Screen.GOLD);
        screen.text(who, screen.width - 8 - Screen.textWidth(who, 1), 8, 1, Screen.WHITE);
    }

    private void draw(Play q, Shot s, JsonArray grid, long now) {
        frame(q.name + "  bet " + Fmt.coins(q.bet), s.flash(), now);
        if (grid != null) for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
            JsonElement e = grid.get(c).getAsJsonArray().get(r);
            cell(c, r, e, !e.isJsonObject() && s.lit().contains(e.getAsInt()), s.popped());
        }
        int x = 236;
        if (s.spinsLeft() > 0 || s.mult() > 0) {
            screen.text("FREE SPINS", x, 32, 1, Screen.PURPLE);
            screen.text(String.valueOf(s.spinsLeft()), x, 44, 3, Screen.WHITE);
            screen.text("MULTIPLIER", x, 76, 1, Screen.ORANGE);
            screen.text(s.mult() > 0 ? "x" + s.mult() : "-", x, 88, 3, Screen.ORANGE);
        } else {
            sprite(8, x, 30);
            screen.text("4+ STARS", x + 40, 36, 1, Screen.PURPLE);
            screen.text("BONUS", x + 40, 48, 1, Screen.PURPLE);
            screen.text("6+ ANYWHERE", x, 78, 1, Screen.MUTED);
            screen.text("PAYS", x, 90, 1, Screen.MUTED);
        }
        screen.text("THIS SPIN", x, 124, 1, Screen.MUTED);
        screen.text(Fmt.coins(s.spinWin()), x, 136, 2, s.spinWin() > 0 ? Screen.GREEN : Screen.WHITE);
        screen.text("TOTAL WIN", x, 166, 1, Screen.MUTED);
        screen.text(Fmt.coins(s.total()), x, 178, 2, Screen.GOLD);
        if (s.banner() != null) banner(s);
        screen.show();
    }

    private void banner(Shot s) {
        boolean money = s.counter() > 0 || s.banner().endsWith("WIN");
        String amount = money && s.counter() > 0 ? Fmt.coins(s.counter()) : null;
        int ts = Screen.textWidth(s.banner(), 3) > 196 ? 2 : 3, as = amount != null && Screen.textWidth(amount, 4) > 196 ? 3 : 4;
        int w = Math.max(Screen.textWidth(s.banner(), ts), amount == null ? 0 : Screen.textWidth(amount, as)) + 28;
        int h = amount == null ? 44 : 84, cx = GX + 108, y = GY + 108 - h / 2;
        byte edge = s.flash() ? Screen.WHITE : Screen.GOLD;
        screen.fill(cx - w / 2 - 3, y - 3, w + 6, h + 6, edge);
        screen.fill(cx - w / 2, y, w, h, Screen.NAVY);
        screen.textCentered(s.banner(), cx, y + 10, ts, s.banner().equals("NO WIN") ? Screen.MUTED : Screen.GOLD);
        if (amount != null) screen.textCentered(amount, cx, y + 44, as, Screen.WHITE);
    }

    private void idle(long now) {
        frame(queue.isEmpty() ? "click the emerald" : queue.size() + " waiting", false, now);
        for (int c = 0; c < 5; c++) for (int r = 0; r < 5; r++) {
            int i = (int) ((c * 7 + r * 3 + now / 2000) % 9);
            cell(c, r, new JsonPrimitive(i), false, false);
        }
        screen.text("5 x 5 TUMBLE", 236, 40, 1, Screen.WHITE);
        screen.text("6+ of a symbol", 236, 60, 1, Screen.MUTED);
        screen.text("anywhere pays", 236, 72, 1, Screen.MUTED);
        sprite(8, 236, 92);
        screen.text("4+ for", 276, 98, 1, Screen.PURPLE);
        screen.text("free spins", 276, 110, 1, Screen.PURPLE);
        screen.text("bonus buy", 236, 146, 1, Screen.GOLD);
        screen.text("max win 1000x", 236, 158, 1, Screen.GOLD);
        screen.show();
    }

    @Override public void removeHolos() { screen.remove(); }
}
