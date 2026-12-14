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
 *   front view (z=1):   [gold]  [coin]  [iron]     coin = gold/iron block on an obsidian stand
 *                       [quartz][obsid.][quartz]
 */
public final class CoinflipTable extends Station {
    private final Holo holo;
    private JsonObject state;
    private long lastSeen = -1;
    private int spin = -1;
    private String spinResult;
    private long showResultUntil;
    private List<Component> resultLines = List.of();

    public CoinflipTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "coinflip", origin, facing);
        holo = new Holo(loc(0, 3.3, 1));
    }

    @Override protected void layout() {
        for (int x = -2; x <= 2; x++) set(x, 0, 1, x == 0 ? Material.OBSIDIAN : Material.QUARTZ_BLOCK);
        set(-1, 1, 1, Material.GOLD_BLOCK);
        set(1, 1, 1, Material.IRON_BLOCK);
        set(0, 1, 1, Material.GOLD_BLOCK); // the coin
        set(-2, 1, 1, Material.SEA_LANTERN);
        set(2, 1, 1, Material.SEA_LANTERN);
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
        String pre = b.equals(at(-1, 1, 1)) ? "heads" : b.equals(at(1, 1, 1)) ? "tails" : null;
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
            Block coin = at(0, 1, 1);
            paint(0, 1, 1, coin.getType() == Material.GOLD_BLOCK ? Material.IRON_BLOCK : Material.GOLD_BLOCK);
            world.playSound(loc(0, 1.5, 1), Sound.BLOCK_ANVIL_LAND, 0.25f, 1.6f + spin * 0.01f);
        }
        holo.set(List.of(title("COINFLIP"), line(Theme.TEXT, "Flipping...")));
        if (spin < 46) return;
        paint(0, 1, 1, spinResult.equals("heads") ? Material.GOLD_BLOCK : Material.IRON_BLOCK);
        world.spawnParticle(Particle.FIREWORK, loc(0, 1.6, 1), 30, 0.3, 0.3, 0.3, 0.05);
        world.playSound(loc(0, 1.5, 1), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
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
            holo.set(List.of(title("COINFLIP"), line(Theme.MUTED, "Player vs player  ·  win 1.92x"), line(Theme.WIN, "Click to open a challenge")));
            return;
        }
        JsonObject first = round.getAsJsonArray("bets").get(0).getAsJsonObject();
        String side = first.get("choice").getAsString();
        holo.set(List.of(title("COINFLIP"),
                line(Theme.TEXT, name(first) + " bets " + Fmt.coins(first.get("wager").getAsLong()) + " on " + face(side)),
                line(Theme.WIN, "Click to take " + face(side.equals("heads") ? "tails" : "heads"))));
        paint(0, 1, 1, side.equals("heads") ? Material.GOLD_BLOCK : Material.IRON_BLOCK);
    }

    @Override public void removeHolos() { holo.remove(); }
}
