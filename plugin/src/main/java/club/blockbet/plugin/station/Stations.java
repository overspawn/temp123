package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Theme;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;

/** All physical stations: saved in stations.yml, protected from griefing, ticked while players are near. */
public final class Stations implements Listener {
    public static final List<String> TYPES = List.of("coinflip", "roulette", "crash", "mines", "jackpot", "plinko", "blackjack", "leaderboard", "slots", "dice", "limbo", "keno", "horses", "monument", "tv", "crates", "livebj");
    private final BlockBet plugin;
    private final File file;
    private final Map<String, Station> byId = new LinkedHashMap<>();
    private final Map<Long, Long> clickCooldown = new java.util.HashMap<>();

    public Stations(BlockBet plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stations.yml");
        Holo.init(plugin);
        load();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 2L);
    }

    public Collection<Station> all() { return byId.values(); }
    public Station get(String id) { return byId.get(id); }

    static Station create(BlockBet plugin, String type, String id, Location origin, BlockFace facing) {
        return switch (type) {
            case "coinflip" -> new CoinflipTable(plugin, id, origin, facing);
            case "roulette" -> new RouletteTable(plugin, id, origin, facing);
            case "crash" -> new CrashTower(plugin, id, origin, facing);
            case "mines" -> new MinesBoard(plugin, id, origin, facing);
            case "jackpot" -> new JackpotPedestal(plugin, id, origin, facing);
            case "plinko" -> new PlinkoBoard(plugin, id, origin, facing);
            case "blackjack" -> new BlackjackTable(plugin, id, origin, facing);
            case "leaderboard" -> new LeaderboardWall(plugin, id, origin, facing);
            case "slots" -> new SlotMachine(plugin, id, origin, facing);
            case "dice" -> new DiceStation(plugin, id, origin, facing);
            case "limbo" -> new LimboStation(plugin, id, origin, facing);
            case "keno" -> new KenoStation(plugin, id, origin, facing);
            case "horses" -> new HorseBooth(plugin, id, origin, facing);
            case "monument" -> new Monument(plugin, id, origin, facing);
            case "tv" -> new TvScreen(plugin, id, origin, facing);
            case "crates" -> new CrateStand(plugin, id, origin, facing);
            case "livebj" -> new LiveBlackjackTable(plugin, id, origin, facing);
            default -> throw new IllegalArgumentException("unknown station type " + type);
        };
    }

    public String nextId(String type) {
        for (int i = 1; ; i++) if (!byId.containsKey(type + "-" + i)) return type + "-" + i;
    }

    /** Build a new station in front of the player. Returns an error message, or null when placed. */
    public String place(Player p, String type, String id) {
        BlockFace facing = p.getFacing();
        if (facing != BlockFace.NORTH && facing != BlockFace.SOUTH && facing != BlockFace.EAST && facing != BlockFace.WEST) return "face north, south, east or west";
        Location origin = p.getLocation().getBlock().getLocation().add(facing.getModX() * 2, 0, facing.getModZ() * 2);
        return placeAt(type, id, origin, facing);
    }

    /** Build a new station at fixed coordinates (bottom-centre block, facing the way a player in front would look). */
    public String placeAt(String type, String id, Location origin, BlockFace facing) {
        Station s = create(plugin, type, id, origin, facing);
        s.loadFootprint();
        for (Station other : byId.values())
            if (s.crowds(other, 1)) return "it would overlap " + other.id + " (leave at least one block between stations)";
        s.build();
        byId.put(id, s);
        save();
        return null;
    }

    /** Build `count` stations side by side to the player's right, one block apart. Returns the ids placed. */
    public List<String> placeRow(Player p, String type, int count, java.util.function.Consumer<String> error) {
        BlockFace facing = p.getFacing();
        List<String> placed = new ArrayList<>();
        if (facing != BlockFace.NORTH && facing != BlockFace.SOUTH && facing != BlockFace.EAST && facing != BlockFace.WEST) { error.accept("face north, south, east or west"); return placed; }
        Location first = p.getLocation().getBlock().getLocation().add(facing.getModX() * 2, 0, facing.getModZ() * 2);
        Station probe = create(plugin, type, "probe", first, facing);
        probe.loadFootprint();
        int[] b = probe.box();
        int width = (facing == BlockFace.NORTH || facing == BlockFace.SOUTH) ? b[3] - b[0] + 1 : b[5] - b[2] + 1;
        int rx = -facing.getModZ(), rz = facing.getModX();          // to the player's right
        for (int i = 0; i < count; i++) {
            String id = nextId(type);
            String err = placeAt(type, id, first.clone().add(rx * i * (width + 1), 0, rz * i * (width + 1)), facing);
            if (err != null) { error.accept("station " + (i + 1) + ": " + err); break; }
            placed.add(id);
        }
        return placed;
    }

    public void remove(Station s) {
        s.onRemove();
        s.clear();
        byId.remove(s.id);
        save();
    }

    public Station nearest(Player p, double range) {
        Station best = null; double bd = range * range;
        for (Station s : byId.values()) {
            if (!s.world.equals(p.getWorld())) continue;
            double d = s.center().distanceSquared(p.getLocation());
            if (d < bd) { bd = d; best = s; }
        }
        return best;
    }

    /** The station a block belongs to, or null. */
    public Station stationAt(Block b) { return at(b); }

    private Station at(Block b) {
        for (Station s : byId.values()) if (s.contains(b)) return s;
        return null;
    }

    // ------------------------------------------------------------ persistence
    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = y.getConfigurationSection("stations");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            ConfigurationSection c = sec.getConfigurationSection(id);
            World w = Bukkit.getWorld(c.getString("world", ""));
            if (w == null) { plugin.getLogger().warning("Station " + id + ": world " + c.getString("world") + " is not loaded"); continue; }
            Station s = create(plugin, c.getString("type"), id, new Location(w, c.getInt("x"), c.getInt("y"), c.getInt("z")), BlockFace.valueOf(c.getString("facing")));
            List<Integer> maps = c.getIntegerList("maps");
            for (int i = 0; i < Math.min(maps.size(), s.mapIds.size()); i++) s.mapIds.set(i, maps.get(i));
            s.loadFootprint();
            byId.put(id, s);
        }
        plugin.getLogger().info("Loaded " + byId.size() + " physical station(s).");
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Station s : byId.values()) {
            String k = "stations." + s.id + ".";
            y.set(k + "type", s.type); y.set(k + "world", s.world.getName());
            y.set(k + "x", s.ox); y.set(k + "y", s.oy); y.set(k + "z", s.oz); y.set(k + "facing", s.facing.name());
            if (s.mapIds.stream().anyMatch(m -> m >= 0)) y.set(k + "maps", s.mapIds);
        }
        try { y.save(file); } catch (IOException e) { plugin.getLogger().severe("Could not save stations.yml: " + e.getMessage()); }
    }

    // ------------------------------------------------------------ ticking
    private void tick() {
        long now = System.currentTimeMillis();
        for (Station s : byId.values()) {
            if (!s.loc(0, 0, 0).isChunkLoaded()) continue;
            if (s.nearest(64) == null) { s.removeHolos(); continue; }
            try { s.tick(now); } catch (RuntimeException e) { plugin.getLogger().warning("Station " + s.id + ": " + e); }
        }
    }

    public void shutdown() { byId.values().forEach(Station::removeHolos); seats.clear(); }

    // ------------------------------------------------------------ chairs
    private final Seats seats = new Seats();
    @EventHandler public void onDismount(org.bukkit.event.entity.EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && seats.isSeatStand(e.getDismounted()))
            plugin.getServer().getScheduler().runTask(plugin, () -> seats.left(p, true));
    }
    @EventHandler public void onQuitSeat(org.bukkit.event.player.PlayerQuitEvent e) { seats.left(e.getPlayer(), false); }

    // ------------------------------------------------------------ protection + clicks
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) return;
        Station s = at(e.getClickedBlock());
        if (s == null) return;
        e.setCancelled(true); // no chest GUIs, no hoppers, no buttons: the station handles it
        if (s.isSeat(e.getClickedBlock())) {
            if (e.getAction() == Action.RIGHT_CLICK_BLOCK && !e.getPlayer().isSneaking()) seats.sit(e.getPlayer(), e.getClickedBlock(), s.seatFocus());
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        long key = e.getPlayer().getUniqueId().getMostSignificantBits() ^ e.getClickedBlock().getBlockKey();
        long now = System.currentTimeMillis();
        Long last = clickCooldown.get(key);
        if (last != null && now - last < 250) return; // one click, not a burst from holding the button
        clickCooldown.put(key, now);
        if (clickCooldown.size() > 2000) clickCooldown.clear();
        s.click(e.getPlayer(), e.getClickedBlock(), e.getAction() == Action.LEFT_CLICK_BLOCK);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (at(e.getBlock()) != null) {
            e.setCancelled(true);
            if (e.getPlayer().hasPermission("blockbet.stations"))
                Theme.send(e.getPlayer(), Theme.MUTED.text(e.getPlayer(), "That's part of a station. Use /bbstation remove to take it down."));
        }
    }

    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) { if (at(e.getBlockReplacedState().getBlock()) != null) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBurn(BlockBurnEvent e) { if (at(e.getBlock()) != null) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onEntityChange(EntityChangeBlockEvent e) { if (at(e.getBlock()) != null) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onExplode(EntityExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }
    @EventHandler(ignoreCancelled = true) public void onBlockExplode(BlockExplodeEvent e) { e.blockList().removeIf(b -> at(b) != null); }
    @EventHandler(ignoreCancelled = true) public void onPistonOut(BlockPistonExtendEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPistonIn(BlockPistonRetractEvent e) { if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true); }

    /** New players get the kind of floating text their client draws best. */
    @EventHandler public void onJoin(org.bukkit.event.player.PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) Holo.showAll(p); }, 5L);
    }

    /** Holograms and screen frames are never saved; clear any left behind by a crash. */
    @EventHandler public void onChunk(ChunkLoadEvent e) {
        for (Entity en : e.getChunk().getEntities())
            if (en.getScoreboardTags().contains("blockbet-holo") || en.getScoreboardTags().contains(Screen.TAG)) en.remove();
    }

    /** The station a screen frame belongs to, from its tag "blockbet-screen:<id>:<n>". */
    private Station ofFrame(Entity en) {
        for (String t : en.getScoreboardTags())
            if (t.startsWith(Screen.TAG + ":")) return byId.get(t.substring(Screen.TAG.length() + 1, t.lastIndexOf(':')));
        return null;
    }

    private void frameClick(Player p, Entity en, boolean left) {
        Station s = ofFrame(en);
        if (s == null) return;
        long key = p.getUniqueId().getMostSignificantBits() ^ en.getEntityId();
        long now = System.currentTimeMillis();
        Long last = clickCooldown.get(key);
        if (last != null && now - last < 250) return;
        clickCooldown.put(key, now);
        s.click(p, null, left);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrameInteract(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        // race horses and other station entities can't be ridden, renamed or used
        if (e.getRightClicked().getScoreboardTags().contains("blockbet-holo")) { e.setCancelled(true); return; }
        if (!e.getRightClicked().getScoreboardTags().contains(Screen.TAG)) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) frameClick(e.getPlayer(), e.getRightClicked(), false);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrameHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(Screen.TAG)) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) frameClick(p, e.getEntity(), true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrameBreak(org.bukkit.event.hanging.HangingBreakEvent e) {
        if (e.getEntity().getScoreboardTags().contains(Screen.TAG)) e.setCancelled(true);
    }
}
