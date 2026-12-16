package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * A physical game built in the world. Layouts use local coordinates seen from the front:
 * x = to the right, y = up, z = away from the player standing in front of it.
 */
public abstract class Station {
    protected final BlockBet plugin;
    public final String id;
    public final String type;
    protected final World world;
    protected final int ox, oy, oz;
    public final BlockFace facing;
    private final Vector fwd, right;
    final Set<Long> footprint = new HashSet<>();
    /** Map ids used by this station's screens, kept in stations.yml (-1 = not made yet). */
    final java.util.List<Integer> mapIds = new java.util.ArrayList<>();
    private boolean placing;
    protected long lastPollMs;
    private boolean inflight;

    protected Station(BlockBet plugin, String id, String type, Location origin, BlockFace facing) {
        this.plugin = plugin;
        this.id = id;
        this.type = type;
        this.world = origin.getWorld();
        this.ox = origin.getBlockX(); this.oy = origin.getBlockY(); this.oz = origin.getBlockZ();
        this.facing = facing;
        this.fwd = new Vector(facing.getModX(), 0, facing.getModZ());
        this.right = new Vector(-fwd.getZ(), 0, fwd.getX());
    }

    // ------------------------------------------------------------ layout
    /** Declare every block of the build with set(); called to build, and on load to rebuild the footprint. */
    protected abstract void layout();

    public final void build() { placing = true; footprint.clear(); seats.clear(); layout(); placing = false; }
    public final void loadFootprint() { placing = false; footprint.clear(); seats.clear(); layout(); }

    private final java.util.Set<Long> seats = new java.util.HashSet<>();

    /** A chair: a bottom quartz slab players can sit on. Only placed where the block is air, so it never replaces
     *  the map's own blocks; once placed it belongs to the station like any other block. */
    protected void seat(int x, int y, int z) {
        Block b = at(x, y, z);
        if (placing && b.getType() == Material.AIR) b.setType(Material.QUARTZ_SLAB, false);
        if (b.getType() == Material.QUARTZ_SLAB && b.getBlockData() instanceof org.bukkit.block.data.type.Slab s
                && s.getType() == org.bukkit.block.data.type.Slab.Type.BOTTOM) { footprint.add(b.getBlockKey()); seats.add(b.getBlockKey()); }
    }

    /** Where seated players look. */
    public Location seatFocus() { return center(); }

    public boolean isSeat(Block b) { return b.getWorld().equals(world) && seats.contains(b.getBlockKey()); }

    public Block at(int x, int y, int z) {
        return world.getBlockAt(ox + right.getBlockX() * x + fwd.getBlockX() * z, oy + y, oz + right.getBlockZ() * x + fwd.getBlockZ() * z);
    }

    public Location loc(double x, double y, double z) {
        return new Location(world, ox + 0.5 + right.getX() * x + fwd.getX() * z, oy + y, oz + 0.5 + right.getZ() * x + fwd.getZ() * z);
    }

    protected void set(int x, int y, int z, Material m) {
        Block b = at(x, y, z);
        footprint.add(b.getBlockKey());
        if (placing) b.setType(m, false);
    }

    protected void set(int x, int y, int z, BlockData d) {
        Block b = at(x, y, z);
        footprint.add(b.getBlockKey());
        if (placing) b.setBlockData(d, false);
    }

    /** Put back a block of the map (not part of the station): only while building, and never in the footprint,
     *  so removing the station doesn't erase it. */
    protected void restore(int x, int y, int z, BlockData d) {
        if (placing) at(x, y, z).setBlockData(d, false);
    }

    /** Change a block during play (animations); does not change the footprint. */
    protected void paint(int x, int y, int z, Material m) {
        Block b = at(x, y, z);
        if (b.getType() != m) b.setType(m, false);
    }

    /** Facing toward the front, for chests, stairs, signs. */
    protected BlockFace front() { return facing.getOppositeFace(); }

    public boolean contains(Block b) { return b.getWorld().equals(world) && footprint.contains(b.getBlockKey()); }

    public Location center() { return loc(0, 1, 1); }

    public void clear() {
        for (Long key : footprint) world.getBlockAt(Block.getBlockKeyX(key), Block.getBlockKeyY(key), Block.getBlockKeyZ(key)).setType(Material.AIR, false);
        removeHolos();
    }

    /** Bounding box of the build: {minX, minY, minZ, maxX, maxY, maxZ}. */
    int[] box() {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (long k : footprint) {
            int[] v = {Block.getBlockKeyX(k), Block.getBlockKeyY(k), Block.getBlockKeyZ(k)};
            for (int i = 0; i < 3; i++) { b[i] = Math.min(b[i], v[i]); b[i + 3] = Math.max(b[i + 3], v[i]); }
        }
        return b;
    }

    /** True if the two builds' boxes touch or come within {@code gap} blocks of each other. */
    boolean crowds(Station o, int gap) {
        if (!world.equals(o.world)) return false;
        int[] a = box(), b = o.box();
        for (int i = 0; i < 3; i++) if (a[i] > b[i + 3] + gap || b[i] > a[i + 3] + gap) return false;
        return true;
    }

    // ------------------------------------------------------------ play
    public abstract void click(Player p, Block b, boolean left);

    /** Called every 2 ticks while a player is nearby. */
    public abstract void tick(long now);

    public abstract void removeHolos();

    public void onRemove() { removeHolos(); }

    protected Player nearest(double range) {
        Player best = null; double bd = range * range;
        Location c = center();
        for (Player p : world.getPlayers()) {
            double d = p.getLocation().distanceSquared(c);
            if (d < bd) { bd = d; best = p; }
        }
        return best;
    }

    /** Poll the backend for this station's state at most every periodMs, as any nearby player. */
    protected void poll(long now, long periodMs, String path, java.util.function.Consumer<JsonObject> then, String... query) {
        if (inflight || now - lastPollMs < periodMs) return;
        Player asker = nearest(48);
        if (asker == null) return;
        inflight = true; lastPollMs = now;
        plugin.api().then(plugin.api().get(asker, path, query), r -> { inflight = false; then.accept(r); }, e -> inflight = false);
    }

    // ------------------------------------------------------------ results
    /**
     * A round just finished: tell everyone who played, and run the usual after-bet steps
     * (play reminders, huge-win broadcast, name tag). Bets by the same player are added up.
     */
    protected void settlePlayers(JsonObject last, String game, java.util.function.BiFunction<Player, long[], Component> line) {
        Map<String, long[]> per = new LinkedHashMap<>();
        for (JsonElement e : last.getAsJsonArray("bets")) {
            JsonObject b = e.getAsJsonObject();
            if (!"settled".equals(b.get("status").getAsString())) continue;
            long[] t = per.computeIfAbsent(b.get("uuid").getAsString(), k -> new long[2]);
            t[0] += b.get("wager").getAsLong();
            t[1] += b.get("payout").isJsonNull() ? 0 : b.get("payout").getAsLong();
        }
        per.forEach((uuid, t) -> {
            Player p = Bukkit.getPlayer(UUID.fromString(uuid));
            if (p == null) return;
            Theme.send(p, line.apply(p, t));
            plugin.afterBet(p, game, t[0], t[1]);
        });
    }

    protected static Component result(Player p, long wager, long payout) {
        return payout > 0 ? Theme.WIN.text(p, "You won " + Fmt.coins(payout) + " coins!")
                : Theme.LOSS.text(p, "You lost " + Fmt.coins(wager) + " coins.");
    }

    // ------------------------------------------------------------ hologram text (shared by every viewer)
    protected static Component title(String s) { return Theme.ACCENT.text(null, s).decoration(TextDecoration.BOLD, true); }
    protected static Component line(Theme t, String s) { return t.text(null, s); }
    protected static String name(JsonObject bet) { return bet.get("name").isJsonNull() ? "Player" : bet.get("name").getAsString(); }
    protected static String secs(long ms) { return (long) Math.ceil(ms / 1000.0) + "s"; }
}
