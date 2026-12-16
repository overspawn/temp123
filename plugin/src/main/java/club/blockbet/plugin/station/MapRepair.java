package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockRedstoneEvent;

/**
 * Repairs what the map paste broke, from lists taken from the original map file:
 * the ceiling's redstone lamps (lit in the original, switched off by the paste) and the doors (many are decorative
 * half-doors, which modern Minecraft deletes as soon as anything next to them updates; the rest were scrambled).
 * Once repaired, those lamps and doors are kept as they are: block updates can't switch the lamps off or break the
 * half-doors. Nothing else in the world is affected.
 */
public final class MapRepair implements Listener {
    private final BlockBet plugin;
    private final Set<Long> lamps = new HashSet<>(), doors = new HashSet<>();
    private final List<String[]> doorList = new ArrayList<>();

    public MapRepair(BlockBet plugin) {
        this.plugin = plugin;
        for (String[] f : read("/lamps.txt")) lamps.add(Block.getBlockKey(i(f[0]), i(f[1]), i(f[2])));
        for (String[] f : read("/doors.txt")) { doors.add(Block.getBlockKey(i(f[0]), i(f[1]), i(f[2]))); doorList.add(f); }
    }

    private static int i(String s) { return Integer.parseInt(s); }

    private static List<String[]> read(String res) {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = MapRepair.class.getResourceAsStream(res)) {
            if (in == null) return out;
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\n")) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) out.add(line.split(" "));
            }
        } catch (IOException ignored) { }
        return out;
    }

    private boolean mapWorld(World w) { return w.equals(Bukkit.getWorlds().get(0)); }

    /** Light the lamps and put back the doors. Returns {lamps lit, doors fixed}. */
    public int[] repair(World w) {
        int l = 0, d = 0;
        Stations st = plugin.stations();
        for (long k : lamps) {
            Block b = w.getBlockAt(Block.getBlockKeyX(k), Block.getBlockKeyY(k), Block.getBlockKeyZ(k));
            if (b.getType() != Material.REDSTONE_LAMP || !(b.getBlockData() instanceof Lightable lt) || lt.isLit()) continue;
            lt.setLit(true);
            b.setBlockData(lt, false);
            l++;
        }
        for (String[] f : doorList) {
            Block b = w.getBlockAt(i(f[0]), i(f[1]), i(f[2]));
            BlockData want = Bukkit.createBlockData(f[3]);
            if (st.stationAt(b) != null) continue;
            if (!b.getType().isAir() && b.getType() != want.getMaterial()) continue;   // something else is there now
            if (b.getBlockData().matches(want)) continue;
            b.setBlockData(want, false);
            d++;
        }
        return new int[]{l, d};
    }

    // keep them: no neighbour update may break a repaired door or switch off a repaired lamp
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent e) {
        Block b = e.getBlock();
        long k = b.getBlockKey();
        if ((doors.contains(k) || lamps.contains(k)) && mapWorld(b.getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onRedstone(BlockRedstoneEvent e) {
        Block b = e.getBlock();
        if (e.getNewCurrent() == 0 && b.getType() == Material.REDSTONE_LAMP && lamps.contains(b.getBlockKey()) && mapWorld(b.getWorld()))
            e.setNewCurrent(15);
    }
}
