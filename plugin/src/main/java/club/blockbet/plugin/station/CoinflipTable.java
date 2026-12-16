package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Player-vs-player coinflip table. One player opens a challenge (gold or iron + wager), another
 * takes the other side for the same amount. The coin block spins, the winner gets 1.92x.
 *
 *   floor: quartz checkerboard with a gold border; gold podium at x=-4, iron podium at x=4 (z=1)
 *   z=3:   a 3x3 coin in a quartz arch; flipping shows it edge-on between faces
 */
public final class CoinflipTable extends Station {
    private final Holo holo, sideL, sideR;
    private JsonObject state;
    private long lastSeen = -1;
    private int spin = -1;
    private String spinResult;
    private long showResultUntil;
    private List<Component> resultLines = List.of();

    public CoinflipTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "coinflip", origin, facing);
        holo = new Holo(loc(0, 8.6, Z));
        sideL = new Holo(loc(-4, 3.6, 1)); sideR = new Holo(loc(4, 3.6, 1));
    }

    private static final int Z = 3;         // coin plane
    private int phase;                      // 0 gold face, 1 edge, 2 iron face, 3 edge

    @Override protected void layout() {
        for (int x = -5; x <= 5; x++) for (int z = 1; z <= 4; z++)
            set(x, 0, z, (Math.abs(x) == 5 || z == 4) ? Material.GOLD_BLOCK : (x + z) % 2 == 0 ? Material.QUARTZ_BLOCK : Material.POLISHED_DIORITE);
        // podiums: gold side on the left, iron side on the right
        set(-4, 1, 1, Material.GOLD_BLOCK); set(-4, 2, 1, Material.GOLD_BLOCK);
        set(4, 1, 1, Material.IRON_BLOCK); set(4, 2, 1, Material.IRON_BLOCK);
        // arch around the coin
        for (int y = 1; y <= 5; y++) { set(-3, y, Z, Material.QUARTZ_PILLAR); set(3, y, Z, Material.QUARTZ_PILLAR); }
        for (int x = -3; x <= 3; x++) set(x, 6, Z, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-3, 7, Z, Material.SEA_LANTERN); set(3, 7, Z, Material.SEA_LANTERN);
        seat(-4, 0, 0); seat(4, 0, 0);
        set(0, 1, Z, Material.OBSIDIAN);
        for (int x = -1; x <= 1; x++) for (int y = 2; y <= 4; y++) set(x, y, Z, Material.GOLD_BLOCK);
    }

    /** Draw the coin: a 3x3 face, or edge-on (only the middle column) between faces. */
    private void coin(int ph) {
        phase = ph;
        for (int x = -1; x <= 1; x++) for (int y = 2; y <= 4; y++) {
            Material m = switch (ph) {
                case 0 -> Material.GOLD_BLOCK;
                case 2 -> Material.IRON_BLOCK;
                default -> x == 0 ? Material.STONE : Material.AIR;
            };
            paint(x, y, Z, m);
        }
    }

    private static String face(String side) { return side.equals("heads") ? "Gold" : "Iron"; }

    @Override public void click(Player p, Block b, boolean left) {
        if (spin >= 0) return;
        JsonObject round = state == null || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round");
        if (round == null) { openChallenge(p, b); return; }
        JsonObject first = round.getAsJsonArray("bets").get(0).getAsJsonObject();
        long wager = first.get("wager").getAsLong();
        String theirs = first.get("choice").getAsString(), mine = theirs.equals("heads") ? "tails" : "heads";
        if (first.get("uuid").getAsString().equals(p.getUniqueId().toString())) {
            BetMenu.confirm(p, "Your challenge", Theme.MUTED.text(p, "Get your " + Fmt.coins(wager) + " coins back"), "CANCEL CHALLENGE",
                    () -> post(p, "/table/coinflip/cancel", new JsonObject(), r -> Theme.send(p, Theme.MUTED.text(p, "Challenge cancelled. Your coins are back.")))).open();
            return;
        }
        BetMenu.confirm(p, "Take the challenge", Theme.MUTED.text(p, "Bet " + Fmt.coins(wager) + " on " + face(mine) + " vs " + name(first)),
                "FLIP " + Fmt.coins(wager), () -> post(p, "/table/coinflip/join", new JsonObject(), r -> { lastPollMs = 0; })).open();
    }

    private void openChallenge(Player p, Block b) {
        String pre = (b.equals(at(-4, 1, 1)) || b.equals(at(-4, 2, 1))) ? "heads" : (b.equals(at(4, 1, 1)) || b.equals(at(4, 2, 1))) ? "tails" : null;
        new BetMenu(plugin, p, "Coinflip table", List.of(
                new BetMenu.Option("heads", Material.GOLD_BLOCK, Theme.GOLD, "Gold"),
                new BetMenu.Option("tails", Material.IRON_BLOCK, Theme.TEXT, "Iron")), pre, null, "OPEN CHALLENGE", (pl, side, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("side", side); body.addProperty("wager", wager);
            post(pl, "/table/coinflip/open", body, r -> {
                Theme.send(pl, Theme.MUTED.text(pl, "Challenge open: " + Fmt.coins(wager) + " on " + face(side) + ". Waiting for someone to take it."));
                lastPollMs = 0;
            });
        }).open();
    }

    private void post(Player p, String path, JsonObject body, java.util.function.Consumer<JsonObject> ok) {
        body.addProperty("station", id);
        plugin.api().then(plugin.api().post(p, path, body), ok, err -> Theme.send(p, Theme.LOSS.text(p, cap(err))));
    }

    static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1) + (s.endsWith(".") ? "" : "."); }

    @Override public void tick(long now) {
        poll(now, 500, "/table/state", this::onState, "station", id, "game", "coinflip");
        if (spin >= 0) { animate(); return; }
        render(now);
    }

    private void onState(JsonObject s) {
        state = s;
        if (s.get("last").isJsonNull()) { if (lastSeen < 0) lastSeen = 0; return; }
        JsonObject last = s.getAsJsonObject("last");
        long id = last.get("id").getAsLong();
        if (lastSeen < 0) { lastSeen = id; return; }
        if (id != lastSeen && spin < 0) { lastSeen = id; spinResult = last.get("result").getAsString(); spin = 0; pendingLast = last; }
    }

    private JsonObject pendingLast;

    private void animate() {
        spin++;
        // fast at first, slowing down: flip on a shrinking set of ticks
        int[] flips = {1, 2, 3, 4, 5, 6, 8, 10, 12, 15, 18, 22, 27, 33, 40};
        boolean flip = false; for (int f : flips) if (f == spin) flip = true;
        if (flip) {
            coin((phase + 1) % 4);
            if (phase % 2 == 0) world.playSound(loc(0, 3, Z), Sound.BLOCK_ANVIL_LAND, 0.25f, 1.6f + spin * 0.01f);
            world.spawnParticle(Particle.END_ROD, loc(0, 3.5, Z - 0.6), 3, 0.6, 0.6, 0.1, 0.01);
        }
        holo.set(List.of(title("COINFLIP"), line(Theme.TEXT, "Flipping...")));
        if (spin < 46) return;
        coin(spinResult.equals("heads") ? 0 : 2);
        world.spawnParticle(Particle.FIREWORK, loc(0, 3.5, Z - 0.8), 50, 0.8, 0.8, 0.2, 0.08);
        world.playSound(loc(0, 3, Z), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
        world.playSound(loc(0, 3, Z), Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.9f, 1f);
        List<Component> lines = new ArrayList<>(List.of(title("COINFLIP"), line(Theme.GOLD, face(spinResult) + " wins!")));
        for (var e : pendingLast.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            long pay = b.get("payout").isJsonNull() ? 0 : b.get("payout").getAsLong();
            if (pay > 0) lines.add(line(Theme.WIN, name(b) + " +" + Fmt.coins(pay)));
        }
        resultLines = lines;
        showResultUntil = System.currentTimeMillis() + 5000;
        settlePlayers(pendingLast, "Coinflip", (p, t) -> Theme.MUTED.text(p, "Coinflip table: " + face(spinResult) + ". ").append(result(p, t[0], t[1])));
        spin = -1;
    }

    private void render(long now) {
        if (now < showResultUntil) { holo.set(resultLines); return; }
        JsonObject round = state == null || state.get("round").isJsonNull() ? null : state.getAsJsonObject("round");
        if (round == null) {
            holo.set(List.of(title("COINFLIP"), line(Theme.MUTED, "Player vs player  ·  win 1.92x"), line(Theme.WIN, "Click a podium to open a challenge")));
            sideL.set(List.of(Theme.GOLD.text(null, "GOLD").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true), line(Theme.MUTED, "click to bet gold")));
            sideR.set(List.of(Theme.TEXT.text(null, "IRON").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true), line(Theme.MUTED, "click to bet iron")));
            return;
        }
        JsonObject first = round.getAsJsonArray("bets").get(0).getAsJsonObject();
        String side = first.get("choice").getAsString();
        holo.set(List.of(title("COINFLIP"),
                line(Theme.TEXT, name(first) + " bets " + Fmt.coins(first.get("wager").getAsLong()) + " on " + face(side)),
                line(Theme.WIN, "Click to take " + face(side.equals("heads") ? "tails" : "heads"))));
        if (spin < 0 && phase != (side.equals("heads") ? 0 : 2)) coin(side.equals("heads") ? 0 : 2);
        sideL.set(List.of(Theme.GOLD.text(null, "GOLD").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true),
                line(side.equals("heads") ? Theme.TEXT : Theme.WIN, side.equals("heads") ? name(first) : "click to take")));
        sideR.set(List.of(Theme.TEXT.text(null, "IRON").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true),
                line(side.equals("tails") ? Theme.TEXT : Theme.WIN, side.equals("tails") ? name(first) : "click to take")));
    }

    @Override public void removeHolos() { holo.remove(); sideL.remove(); sideR.remove(); }
}
