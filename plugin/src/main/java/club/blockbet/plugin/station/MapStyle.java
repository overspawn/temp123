package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * One-off restyle of the casino building: white and gold. Sandstone becomes quartz (inside and out, since most walls
 * are one block thick), the light wood panels become dark oak, rough stone inside becomes polished andesite, and a red
 * carpet runs down the open aisles of the ground floor's main hall. Block swaps only: shapes stay, stairs and slabs
 * keep their facing. The roof's own blocks and the land around the building are left alone. 1.8 blocks only.
 *
 * Station blocks are never touched. Every change is saved to restyle-backup.txt so /bbstation restyle undo puts the
 * old blocks back.
 */
public final class MapStyle {
    // the casino building (world "casino"); outer walls sit on the edges of the box, the inner box is inside them
    static final int X0 = 236, X1 = 348, Z0 = 146, Z1 = 230, Y0 = 40, Y1 = 102;
    static final int IX0 = 244, IX1 = 341, IZ0 = 154, IZ1 = 222;
    // the ground floor's main hall, between the two side halls: the only place that gets carpet
    static final int HX0 = 264, HX1 = 316, HFLOOR = 43;
    /** Natural stone also makes up the land around the building, so it's only swapped inside the walls. */
    private static final java.util.Set<String> INSIDE_ONLY = java.util.Set.of("andesite", "stone", "gravel", "cobblestone", "cobblestone_slab", "cobblestone_stairs");

    private static final Map<String, String> SWAP = new LinkedHashMap<>();
    static {
        SWAP.put("smooth_sandstone", "quartz_block");
        SWAP.put("sandstone", "quartz_block");
        SWAP.put("cut_sandstone", "quartz_pillar");
        SWAP.put("light_gray_terracotta", "quartz_block");
        SWAP.put("chiseled_sandstone", "gold_block");
        SWAP.put("yellow_terracotta", "gold_block");
        SWAP.put("sandstone_stairs", "quartz_stairs");
        SWAP.put("smooth_sandstone_stairs", "quartz_stairs");
        SWAP.put("sandstone_slab", "quartz_slab");
        SWAP.put("smooth_sandstone_slab", "quartz_slab");
        SWAP.put("cut_sandstone_slab", "quartz_slab");
        for (String w : new String[]{"birch", "spruce"}) {
            SWAP.put(w + "_planks", "dark_oak_planks");
            SWAP.put(w + "_slab", "dark_oak_slab");
            SWAP.put(w + "_stairs", "dark_oak_stairs");
            SWAP.put(w + "_fence", "dark_oak_fence");
            SWAP.put(w + "_fence_gate", "dark_oak_fence_gate");
        }
        SWAP.put("jungle_planks", "dark_oak_planks");
        SWAP.put("jungle_slab", "dark_oak_slab");
        SWAP.put("jungle_stairs", "dark_oak_stairs");
        SWAP.put("diorite", "polished_diorite");
        SWAP.put("end_stone", "quartz_block");
        SWAP.put("andesite", "polished_andesite");
        SWAP.put("stone", "polished_andesite");
        SWAP.put("gravel", "polished_andesite");
        SWAP.put("cobblestone", "stone_bricks");
        SWAP.put("cobblestone_slab", "stone_brick_slab");
        SWAP.put("cobblestone_stairs", "stone_brick_stairs");
    }

    private final BlockBet plugin;
    private final File backup;

    public MapStyle(BlockBet plugin) {
        this.plugin = plugin;
        this.backup = new File(plugin.getDataFolder(), "restyle-backup.txt");
    }

    public boolean applied() { return backup.exists(); }

    private record Change(Block block, BlockData to) { }

    private static boolean inner(int x, int z) { return x >= IX0 && x <= IX1 && z >= IZ0 && z <= IZ1; }

    private BlockData swapped(Block b) {
        // iron trapdoor ledges and trim become quartz slabs; the ones in front of a ceiling lamp stay (that grille is the light)
        if (b.getType() == Material.IRON_TRAPDOOR && b.getBlockData() instanceof org.bukkit.block.data.type.TrapDoor t && !t.isOpen()) {
            for (org.bukkit.block.BlockFace f : new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.UP, org.bukkit.block.BlockFace.DOWN,
                    org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH, org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST})
                if (b.getRelative(f).getType() == Material.REDSTONE_LAMP) return null;
            return Bukkit.createBlockData("minecraft:quartz_slab[type=" + (t.getHalf() == org.bukkit.block.data.Bisected.Half.TOP ? "top" : "bottom") + "]");
        }
        // the pillars' tops and bands: brown mushroom caps (scrambled faces since the paste) and coarse dirt
        if (b.getType() == Material.BROWN_MUSHROOM_BLOCK && b.getBlockData() instanceof org.bukkit.block.data.MultipleFacing mf
                && !mf.getFaces().isEmpty()) return Material.GOLD_BLOCK.createBlockData();
        if (b.getType() == Material.COARSE_DIRT && b.getY() >= 45) return Material.DARK_OAK_PLANKS.createBlockData();
        String key = b.getType().getKey().getKey();
        String to = SWAP.get(key);
        if (to == null) return null;
        String s = b.getBlockData().getAsString();
        try { return Bukkit.createBlockData(s.replaceFirst("minecraft:" + key + "(?=\\[|$)", "minecraft:" + to)); }
        catch (IllegalArgumentException e) { return Bukkit.createBlockData("minecraft:" + to); }
    }

    private List<Change> plan(World w) {
        Stations st = plugin.stations();
        List<Change> out = new ArrayList<>();
        java.util.Set<Long> floor = new java.util.HashSet<>();
        for (int x = X0; x <= X1; x++) for (int z = Z0; z <= Z1; z++) for (int y = Y0; y <= Y1; y++) {
            Block b = w.getBlockAt(x, y, z);
            if (b.getType().isAir() || st.stationAt(b) != null) continue;
            if (!inner(x, z) && INSIDE_ONLY.contains(b.getType().getKey().getKey())) continue;
            BlockData to = swapped(b);
            if (to != null) out.add(new Change(b, to));
            Material m = to != null ? to.getMaterial() : b.getType();
            if (m == Material.POLISHED_ANDESITE && y == HFLOOR && x >= HX0 && x <= HX1 && z >= IZ0 && z <= IZ1) floor.add(b.getBlockKey());
        }
        // red carpet on the main hall's open floor, at least 2 blocks clear of anything (games, walls, seats): the aisles
        for (long k : floor) {
            int x = Block.getBlockKeyX(k), y = Block.getBlockKeyY(k), z = Block.getBlockKeyZ(k);
            if (clear(w, st, x, y + 1, z)) out.add(new Change(w.getBlockAt(x, y + 1, z), Material.RED_CARPET.createBlockData()));
        }
        return out;
    }

    private static boolean clear(World w, Stations st, int x, int y, int z) {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = 0; dy <= 1; dy++) {
            Block n = w.getBlockAt(x + dx, y + dy, z + dz);
            if (!n.getType().isAir() || st.stationAt(n) != null) return false;
            if (dy == 0 && !w.getBlockAt(x + dx, y - 1, z + dz).getType().isSolid()) return false;   // no carpet next to holes or steps down
        }
        return true;
    }

    /** What apply would change, counted by new block. */
    public Map<String, Integer> preview(World w) {
        Map<String, Integer> n = new TreeMap<>();
        for (Change c : plan(w)) n.merge(c.to.getMaterial().getKey().getKey(), 1, Integer::sum);
        return n;
    }

    /** Swap the blocks and save every old block for undo. Returns how many changed. */
    public int apply(World w) throws IOException {
        List<Change> plan = plan(w);
        StringBuilder sb = new StringBuilder(applied() ? "" : "# BlockBet casino restyle: x y z old-block new-block (for /bbstation restyle undo)\n");
        for (Change c : plan) {
            Block b = c.block;
            sb.append(b.getX()).append(' ').append(b.getY()).append(' ').append(b.getZ()).append(' ')
              .append(b.getBlockData().getAsString()).append(' ').append(c.to.getAsString()).append('\n');
        }
        plugin.getDataFolder().mkdirs();
        Files.writeString(backup.toPath(), sb.toString(), StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        for (Change c : plan) c.block.setBlockData(c.to, false);
        return plan.size();
    }

    /** Set the wooden trapdoors that the map paste flipped open/closed back to how the original map had them.
     *  Only where that trapdoor is still there and isn't part of a station. Safe to run again. Returns how many. */
    public int fixTrapdoors(World w) throws IOException {
        int n = 0;
        try (var in = MapStyle.class.getResourceAsStream("/trapdoors.txt")) {
            if (in == null) throw new IOException("trapdoor list missing from the plugin");
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.trim().split(" ");
                Block b = w.getBlockAt(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]));
                if (b.getType() != Material.OAK_TRAPDOOR || plugin.stations().stationAt(b) != null) continue;
                var want = (org.bukkit.block.data.type.TrapDoor) Bukkit.createBlockData(f[3]);
                var now = (org.bukkit.block.data.type.TrapDoor) b.getBlockData();
                if (now.isOpen() == want.isOpen() && now.getFacing() == want.getFacing() && now.getHalf() == want.getHalf()) continue;
                now.setOpen(want.isOpen()); now.setFacing(want.getFacing()); now.setHalf(want.getHalf()); now.setPowered(false);
                b.setBlockData(now, false);
                n++;
            }
        }
        return n;
    }

    /** Put back every block the restyle changed, unless it was changed again since. Returns how many. */
    public int undo(World w) throws IOException {
        if (!applied()) throw new IOException("nothing to undo");
        int n = 0;
        List<String> lines = new ArrayList<>(Files.readAllLines(backup.toPath(), StandardCharsets.UTF_8));
        java.util.Collections.reverse(lines);   // newest first, so a block changed by two applies ends up as it began
        for (String line : lines) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.split(" ");
            if (f.length != 5) continue;
            Block b = w.getBlockAt(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]));
            if (!b.getBlockData().matches(Bukkit.createBlockData(f[4]))) continue;
            b.setBlockData(Bukkit.createBlockData(f[3]), false);
            n++;
        }
        Files.move(backup.toPath(), new File(plugin.getDataFolder(), "restyle-backup-undone-" + System.currentTimeMillis() + ".txt").toPath());
        return n;
    }
}
