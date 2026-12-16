package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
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
 * Mines wall: a 5x5 board of stone, one player at a time while others watch. Click stone to mine
 * it: a diamond gem (the multiplier goes up) or TNT. When the round ends the whole board is shown. Click the control block under the board to start or cash out.
 * Leave mid-round and the board frees up; finish your round at any mines board.
 *
 *   z=2: quartz pillars x=±3, board x=-2..2, y=1..5, control block at (0,0); lanterns on top
 */
public final class MinesBoard extends Station {
    private static final List<String> COUNTS = List.of("1", "3", "5", "10", "24");
    private final Holo holo;
    private UUID occupant;
    private String occupantName;
    private Long roundId;
    private long wager;
    private int mines;
    private double mult = 1, next = 1;
    private final List<Integer> order = new ArrayList<>();
    private boolean busy;
    private long awaySince, resetAt;

    public MinesBoard(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "mines", origin, facing);
        holo = new Holo(loc(0, 8.9, 2));
    }

    @Override protected void layout() {
        // stone wall between quartz pillars, polished andesite base, the control block in the middle
        for (int x = -3; x <= 3; x++) for (int y = 0; y <= 6; y++) {
            boolean board = Math.abs(x) <= 2 && y >= 1 && y <= 5;
            Material m = board ? Material.STONE
                    : (x == 0 && y == 0) ? Material.EMERALD_BLOCK
                    : Math.abs(x) == 3 ? Material.QUARTZ_PILLAR
                    : y == 6 ? Material.QUARTZ_BLOCK : Material.POLISHED_ANDESITE;
            set(x, y, 2, m);
        }
        set(-3, 7, 2, Material.SEA_LANTERN); set(3, 7, 2, Material.SEA_LANTERN);
        seat(0, 0, -1);
        for (int x = -3; x <= 3; x++) set(x, -1, 1, x == 0 ? Material.SEA_LANTERN : Material.POLISHED_ANDESITE);
    }

    private int tileOf(Block b) {
        for (int t = 0; t < 25; t++) if (b.equals(at(t % 5 - 2, 5 - t / 5, 2))) return t;
        return -1;
    }
    private void paintTile(int t, Material m) { paint(t % 5 - 2, 5 - t / 5, 2, m); }

    private void resetBoard() {
        for (int t = 0; t < 25; t++) paintTile(t, Material.STONE);
        paint(0, 0, 2, Material.EMERALD_BLOCK);
        order.clear();
    }

    private void release() {
        occupant = null; occupantName = null; roundId = null; order.clear();
        resetBoard();
    }

    @Override public void click(Player p, Block b, boolean left) {
        if (busy || System.currentTimeMillis() < resetAt) return;
        boolean mine = occupant != null && occupant.equals(p.getUniqueId());
        if (occupant != null && !mine) { Theme.send(p, Theme.MUTED.text(p, occupantName + " is playing this board. Try another one or watch.")); return; }
        int tile = tileOf(b);
        if (mine && roundId != null) {
            if (tile >= 0) reveal(p, tile);
            else if (b.equals(at(0, 0, 2))) {
                if (order.isEmpty()) Theme.send(p, Theme.MUTED.text(p, "Mine at least one block first."));
                else cashOut(p);
            }
            return;
        }
        // free board: resume an unfinished physical round, or start a new one
        busy = true;
        plugin.api().then(plugin.api().get(p, "/table/mines/open"), r -> {
            busy = false;
            if (!r.get("round").isJsonNull()) { claim(p, r.getAsJsonObject("round")); Theme.send(p, Theme.MUTED.text(p, "Resumed your unfinished mines round.")); return; }
            new BetMenu(plugin, p, "Mines wall", List.of(), null, new BetMenu.Setting("Mines", COUNTS, COUNTS, 1), "START", (pl, c, count, w) -> {
                if (occupant != null) { Theme.send(pl, Theme.MUTED.text(pl, "Someone took this board first.")); return; }
                JsonObject body = new JsonObject();
                body.addProperty("wager", w); body.addProperty("mines", Integer.parseInt(count));
                busy = true;
                plugin.api().then(plugin.api().post(pl, "/table/mines/start", body), s -> {
                    busy = false;
                    claim(pl, s);
                    pl.playSound(pl.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.0f);
                    Theme.send(pl, Theme.MUTED.text(pl, "Mines: " + count + " TNT hidden in the wall. Click stone to mine it."));
                    club.blockbet.plugin.HouseLimit.tell(pl, s);
                }, err -> { busy = false; Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))); });
            }).open();
        }, err -> { busy = false; Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))); });
    }

    private void claim(Player p, JsonObject r) {
        occupant = p.getUniqueId(); occupantName = p.getName(); awaySince = 0;
        roundId = r.get("roundId").getAsLong();
        wager = r.get("wager").getAsLong();
        mines = r.get("mines").getAsInt();
        mult = r.get("multiplier").getAsDouble(); next = r.get("nextMultiplier").getAsDouble();
        resetBoard();
        for (JsonElement e : r.getAsJsonArray("revealed")) showOre(e.getAsInt());
        paint(0, 0, 2, Material.GOLD_BLOCK);
    }

    private void showOre(int t) {
        if (!order.contains(t)) order.add(t);
        paintTile(t, Material.DIAMOND_BLOCK);
    }

    private void reveal(Player p, int tile) {
        if (order.contains(tile)) return;
        busy = true;
        JsonObject body = new JsonObject(); body.addProperty("roundId", roundId); body.addProperty("tile", tile);
        plugin.api().then(plugin.api().post(p, "/bet/mines/reveal", body), r -> {
            busy = false;
            if (r.has("over") && r.get("over").getAsBoolean()) { end(p, r); return; }
            showOre(tile);
            double before = mult;
            mult = r.get("multiplier").getAsDouble(); next = r.get("nextMultiplier").getAsDouble();
            Theme.send(p, Theme.WIN.text(p, "+GEM! ").decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, true)
                    .append(Theme.MUTED.text(p, "Multiplier: ")).append(Theme.GOLD.text(p, Fmt.mult(before)))
                    .append(Theme.MUTED.text(p, " → ")).append(Theme.WIN.text(p, Fmt.mult(mult))));
            Location l = at(tile % 5 - 2, 5 - tile / 5, 2).getLocation().add(0.5, 0.5, 0.5);
            world.playSound(l, Sound.BLOCK_STONE_BREAK, 0.9f, 1f);
            world.spawnParticle(Particle.BLOCK, l, 12, 0.3, 0.3, 0.3, 0, Material.STONE.createBlockData());
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, (float) Math.min(2.0, 0.9 + order.size() * 0.07));
        }, err -> { busy = false; Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))); });
    }

    private void cashOut(Player p) {
        busy = true;
        JsonObject body = new JsonObject(); body.addProperty("roundId", roundId);
        plugin.api().then(plugin.api().post(p, "/bet/mines/cashout", body), r -> { busy = false; end(p, r); },
                err -> { busy = false; Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))); });
    }

    private void end(Player p, JsonObject r) {
        long payout = r.get("payout").getAsLong(), w = r.get("wager").getAsLong();
        // reveal the whole board: every safe tile is a gem, every mine is TNT
        java.util.Set<Integer> minesAt = new java.util.HashSet<>();
        for (JsonElement e : r.getAsJsonArray("minesAt")) minesAt.add(e.getAsInt());
        for (int t = 0; t < 25; t++) paintTile(t, minesAt.contains(t) ? Material.TNT : Material.DIAMOND_BLOCK);
        if (r.has("hit")) {
            int hit = r.get("hit").getAsInt();
            Location l = at(hit % 5 - 2, 5 - hit / 5, 2).getLocation().add(0.5, 0.5, 0.5);
            world.spawnParticle(Particle.EXPLOSION, l, 2, 0.2, 0.2, 0.2, 0);
            world.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1f);
            holo.set(List.of(title("MINES"), line(Theme.LOSS, occupantName + " struck TNT"), line(Theme.MUTED, "-" + Fmt.coins(w) + " coins")));
        } else {
            world.playSound(loc(0, 3, 2), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
            holo.set(List.of(title("MINES"), line(Theme.WIN, occupantName + " cashed out " + Fmt.mult(r.get("multiplier").getAsDouble())), line(Theme.GOLD, "+" + Fmt.coins(payout) + " coins")));
        }
        Theme.send(p, Theme.MUTED.text(p, "Mines wall: ").append(payout > 0
                ? Theme.WIN.text(p, "Cashed out at " + Fmt.mult(r.get("multiplier").getAsDouble()) + " for " + Fmt.coins(payout) + " coins!")
                : Theme.LOSS.text(p, "You struck TNT and lost " + Fmt.coins(w) + " coins.")));
        plugin.afterBet(p, "Mines", w, payout);
        occupant = null; roundId = null;
        resetAt = System.currentTimeMillis() + 5000;
    }

    @Override public void tick(long now) {
        if (resetAt > 0) {
            if (now < resetAt) return;
            resetAt = 0; release();
        }
        if (occupant != null) {
            Player p = Bukkit.getPlayer(occupant);
            boolean near = p != null && p.getWorld().equals(world) && p.getLocation().distanceSquared(center()) < 16 * 16;
            if (near) awaySince = 0;
            else if (awaySince == 0) awaySince = now;
            else if (now - awaySince > 30_000) {
                if (p != null) Theme.send(p, Theme.MUTED.text(p, "You left the mines board. Your round is saved: finish it at any mines board."));
                release();
            }
        }
        if (occupant == null) {
            holo.set(List.of(title("MINES"), line(Theme.MUTED, "One player at a time  ·  find diamonds, dodge TNT"), line(Theme.WIN, "Click the emerald to play")));
        } else {
            holo.set(List.of(title("MINES"), line(Theme.TEXT, occupantName + "  ·  " + mines + " TNT  ·  " + Fmt.coins(wager)),
                    line(Theme.WIN, Fmt.mult(mult) + "  ·  next " + Fmt.mult(next)),
                    line(Theme.GOLD, order.isEmpty() ? "Click stone to mine" : "Click the gold block to cash out")));
        }
    }

    @Override public void removeHolos() { holo.remove(); }
}
