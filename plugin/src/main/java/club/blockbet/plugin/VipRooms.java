package club.blockbet.plugin;

import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Private VIP rooms (gold, platinum, diamond lounges). A room is a box marked out in game with /bbroom;
 * only players at its VIP tier or higher can walk in (staff always can), and every bet placed inside it
 * has the room's minimum. Rooms live in plugins/BlockBet/rooms.yml.
 *
 *   /bbroom pos1 <room>            stand in one corner (floor) of the room
 *   /bbroom pos2 <room>            stand in the opposite corner; the box goes 6 blocks above the higher corner
 *   /bbroom tier <room> <tier>     Bronze, Silver, Gold, Platinum or Diamond
 *   /bbroom minbet <room> <coins>  minimum bet inside the room
 *   /bbroom list | info <room> | remove <room>
 */
public final class VipRooms implements Listener, CommandExecutor, TabCompleter {
    public static final List<String> TIERS = List.of("Bronze", "Silver", "Gold", "Platinum", "Diamond");
    private static final Map<String, Long> DEFAULT_MIN = Map.of("gold", 1_000L, "platinum", 2_500L, "diamond", 5_000L);

    public static final class Room {
        public final String name;
        String world; int[] a, b; public String tier = "Gold"; public long minBet = 1_000;
        Room(String name) { this.name = name; }
        boolean ready() { return world != null && a != null && b != null; }
        public boolean contains(Location l) {
            if (!ready() || l.getWorld() == null || !l.getWorld().getName().equals(world)) return false;
            int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
            return x >= Math.min(a[0], b[0]) && x <= Math.max(a[0], b[0]) && z >= Math.min(a[2], b[2]) && z <= Math.max(a[2], b[2])
                    && y >= Math.min(a[1], b[1]) - 1 && y <= Math.max(a[1], b[1]) + 6;
        }
        public String label() { return Character.toUpperCase(name.charAt(0)) + name.substring(1) + " Lounge"; }
    }

    private final BlockBet plugin;
    private final File file;
    private final Map<String, Room> rooms = new LinkedHashMap<>();
    private final Map<UUID, Long> lastNotice = new HashMap<>();

    public VipRooms(BlockBet plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "rooms.yml");
        load();
    }

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(k);
            if (s == null) continue;
            Room r = new Room(k);
            r.world = s.getString("world");
            List<Integer> a = s.getIntegerList("pos1"), b = s.getIntegerList("pos2");
            if (a.size() == 3) r.a = new int[]{a.get(0), a.get(1), a.get(2)};
            if (b.size() == 3) r.b = new int[]{b.get(0), b.get(1), b.get(2)};
            r.tier = s.getString("tier", "Gold");
            r.minBet = Fmt.units(s.getDouble("min-bet", 10));
            rooms.put(k, r);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Room r : rooms.values()) {
            y.set(r.name + ".world", r.world);
            if (r.a != null) y.set(r.name + ".pos1", List.of(r.a[0], r.a[1], r.a[2]));
            if (r.b != null) y.set(r.name + ".pos2", List.of(r.b[0], r.b[1], r.b[2]));
            y.set(r.name + ".tier", r.tier);
            y.set(r.name + ".min-bet", r.minBet / (double) Fmt.UNITS_PER_COIN);
        }
        try { y.save(file); } catch (IOException e) { plugin.getLogger().warning("could not save rooms.yml: " + e.getMessage()); }
    }

    // ------------------------------------------------------------ queries
    public Room at(Location l) {
        for (Room r : rooms.values()) if (r.contains(l)) return r;
        return null;
    }

    /** The minimum bet where this player stands (0 outside every room). */
    public long minWager(Player p) { Room r = at(p.getLocation()); return r == null ? 0 : r.minBet; }

    public static int tierIndex(String name) {
        for (int i = 0; i < TIERS.size(); i++) if (TIERS.get(i).equalsIgnoreCase(name)) return i;
        return -1;
    }

    public boolean staff(Player p) {
        return p.isOp() || p.hasPermission("blockbet.stations")
                || plugin.getConfig().getStringList("admins").stream().anyMatch(u -> u.equalsIgnoreCase(p.getUniqueId().toString()));
    }

    public boolean allowed(Player p, Room r) {
        if (staff(p) || club.blockbet.plugin.station.LiveBlackjackTable.canHost(plugin, p)) return true;   // staff and dealers work in the lounges
        JsonObject me = plugin.profiles().get(p);
        int have = me != null && me.has("tierIndex") ? me.get("tierIndex").getAsInt() : 0;
        return have >= tierIndex(r.tier);
    }

    // ------------------------------------------------------------ the door
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo(), from = e.getFrom();
        if (to.getBlockX() == from.getBlockX() && to.getBlockY() == from.getBlockY() && to.getBlockZ() == from.getBlockZ()) return;
        Room r = at(to);
        if (r == null || r == at(from)) return;
        Player p = e.getPlayer();
        if (!allowed(p, r)) {
            Location back = from.clone();
            back.setYaw(from.getYaw() + 180);
            e.setTo(back);
            deny(p, r);
            return;
        }
        p.showTitle(Title.title(Component.text(r.label().toUpperCase(), color(r)).decoration(TextDecoration.BOLD, true),
                Component.text("Minimum bet " + Fmt.coins(r.minBet) + " coins", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1800), Duration.ofMillis(500))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.4f);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Room r = at(e.getTo());
        if (r != null && !allowed(e.getPlayer(), r)) { e.setCancelled(true); deny(e.getPlayer(), r); }
    }

    private void deny(Player p, Room r) {
        long now = System.currentTimeMillis();
        if (now - lastNotice.getOrDefault(p.getUniqueId(), 0L) < 2500) return;
        lastNotice.put(p.getUniqueId(), now);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1f);
        Theme.send(p, Component.text("The " + r.label() + " is for " + r.tier + " members and up. ", color(r))
                .append(Theme.MUTED.text(p, "Your VIP tier goes up as you play: see /rewards.")));
    }

    private static NamedTextColor color(Room r) {
        return switch (r.tier.toLowerCase()) {
            case "diamond" -> NamedTextColor.AQUA;
            case "platinum" -> NamedTextColor.WHITE;
            case "gold" -> NamedTextColor.GOLD;
            default -> NamedTextColor.GREEN;
        };
    }

    // ------------------------------------------------------------ /bbroom
    @Override
    public boolean onCommand(@NotNull CommandSender s, @NotNull Command cmd, @NotNull String label, String @NotNull [] args) {
        if (s instanceof Player p && !staff(p)) { s.sendMessage("Unknown command."); return true; }
        if (args.length == 0) { s.sendMessage(cmd.getUsage()); return true; }
        String sub = args[0].toLowerCase();
        if (sub.equals("list")) {
            if (rooms.isEmpty()) s.sendMessage("No VIP rooms yet. Stand in a corner and use /bbroom pos1 <name>.");
            for (Room r : rooms.values()) s.sendMessage(describe(r));
            return true;
        }
        if (args.length < 2) { s.sendMessage(cmd.getUsage()); return true; }
        String name = args[1].toLowerCase();
        if (!name.matches("[a-z0-9_-]{1,24}")) { s.sendMessage("Room names: letters, numbers, - and _."); return true; }
        Room r = rooms.get(name);
        switch (sub) {
            case "pos1", "pos2" -> {
                if (!(s instanceof Player p)) { s.sendMessage("Players only."); return true; }
                if (r == null) {
                    r = new Room(name);
                    String t = TIERS.stream().filter(x -> x.equalsIgnoreCase(name)).findFirst().orElse("Gold");
                    r.tier = t; r.minBet = DEFAULT_MIN.getOrDefault(t.toLowerCase(), 1_000L);
                    rooms.put(name, r);
                }
                Location l = p.getLocation();
                if (r.world != null && !r.world.equals(l.getWorld().getName())) { s.sendMessage("Both corners must be in the same world."); return true; }
                r.world = l.getWorld().getName();
                int[] pos = {l.getBlockX(), l.getBlockY(), l.getBlockZ()};
                if (sub.equals("pos1")) r.a = pos; else r.b = pos;
                save();
                s.sendMessage("Room " + name + " " + sub + " set to " + pos[0] + " " + pos[1] + " " + pos[2] + "." + (r.ready() ? "" : " Now stand in the opposite corner and use /bbroom " + (sub.equals("pos1") ? "pos2" : "pos1") + " " + name + "."));
                if (r.ready()) s.sendMessage(describe(r));
            }
            case "tier" -> {
                if (r == null || args.length < 3 || tierIndex(args[2]) < 0) { s.sendMessage("Usage: /bbroom tier <room> <Bronze|Silver|Gold|Platinum|Diamond>"); return true; }
                r.tier = TIERS.get(tierIndex(args[2])); save(); s.sendMessage(describe(r));
            }
            case "minbet" -> {
                long v = args.length < 3 ? -1 : Fmt.parseCoins(args[2]);
                if (r == null || v <= 0) { s.sendMessage("Usage: /bbroom minbet <room> <coins>"); return true; }
                r.minBet = v; save(); s.sendMessage(describe(r));
            }
            case "info" -> s.sendMessage(r == null ? "No room called " + name + "." : describe(r));
            case "remove" -> { if (rooms.remove(name) != null) { save(); s.sendMessage("Removed room " + name + "."); } else s.sendMessage("No room called " + name + "."); }
            default -> s.sendMessage(cmd.getUsage());
        }
        return true;
    }

    private static String describe(Room r) {
        String box = r.ready() ? r.world + " " + Math.min(r.a[0], r.b[0]) + "," + Math.min(r.a[1], r.b[1]) + "," + Math.min(r.a[2], r.b[2])
                + " to " + Math.max(r.a[0], r.b[0]) + "," + (Math.max(r.a[1], r.b[1]) + 6) + "," + Math.max(r.a[2], r.b[2]) : "corners not set";
        return r.name + ": " + r.tier + "+ only, minimum bet " + Fmt.coins(r.minBet) + " coins, " + box;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command cmd, @NotNull String a, String @NotNull [] args) {
        if (args.length == 1) return List.of("pos1", "pos2", "tier", "minbet", "info", "remove", "list");
        if (args.length == 2) { List<String> n = new ArrayList<>(rooms.keySet()); for (String t : List.of("gold", "platinum", "diamond")) if (!n.contains(t)) n.add(t); return n; }
        if (args.length == 3 && args[0].equalsIgnoreCase("tier")) return TIERS;
        return List.of();
    }
}
