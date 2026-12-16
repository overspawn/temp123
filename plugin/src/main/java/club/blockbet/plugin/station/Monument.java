package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Decoration: a giant BlockBet casino chip standing on its edge, with a bold "B" on both faces and the name floating
 * above. A 12-block round chip, 2 thick, with a striped quartz-and-gold edge, on a chiseled quartz stand; 1.8 blocks
 * only. Built to replace the prismarine globe in the front fountain: the globe's blocks (prismarine, diamond, light
 * blue carpet) inside the box it stood in are cleared. Placed at the fountain's exact spot
 * (/bbstation placeat monument monument-1 292 46 272 north) it also puts back the fountain's original pedestal from
 * fountain.txt, which repairs anything an earlier, misplaced monument broke.
 */
public final class Monument extends Station {
    private static final int SIZE = 12;
    private static final String[] B = {"BBBBB.", "BB..BB", "BB..BB", "BBBBB.", "BB..BB", "BB..BB", "BBBBB."};
    private static final Set<Material> GLOBE = Set.of(Material.PRISMARINE, Material.DIAMOND_BLOCK, Material.LIGHT_BLUE_CARPET, Material.AIR);
    private static List<String[]> fountain;
    private Holo holo;

    public Monument(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "monument", origin, facing);
    }

    /** 0 = not part of the chip, 'R' quartz edge, 'G' gold edge, 'F' gold face, 'B' the letter. */
    private static char cell(int row, int col) {
        double dx = col - 5.5, dy = row - 5.5, d = Math.hypot(dx, dy);
        if (d >= 6.0) return 0;
        if (d >= 5.0) return ((int) ((Math.atan2(dy, dx) + Math.PI) / (Math.PI / 4))) % 2 == 0 ? 'R' : 'G';
        if (row >= 2 && row <= 8 && col >= 3 && col <= 8 && B[row - 2].charAt(col - 3) == 'B') return 'B';
        return 'F';
    }

    @Override protected void layout() {
        if (isFountainSpot()) for (String[] f : fountain()) {
            int x = Integer.parseInt(f[0]) - 292, y = Integer.parseInt(f[1]) - 46, z = 272 - Integer.parseInt(f[2]);
            if (!inChip(x, y, z)) restore(x, y, z, Bukkit.createBlockData(f[3]));
        }
        // clear the old globe (only its own blocks, so the fountain around it stays)
        for (int x = -4; x <= 3; x++) for (int y = 0; y <= 8; y++) for (int z = -3; z <= 4; z++) {
            if (inChip(x, y, z)) continue;
            if (GLOBE.contains(at(x, y, z).getType())) set(x, y, z, Material.AIR);
        }
        for (int x = -2; x <= 1; x++) for (int z = 0; z <= 1; z++) set(x, 0, z, Material.CHISELED_QUARTZ_BLOCK);
        for (int row = 0; row < SIZE; row++) for (int col = 0; col < SIZE; col++) {
            int y = SIZE - row;
            m(col - 6, y, 0, cell(row, col));                  // front face
            m(col - 6, y, 1, cell(row, SIZE - 1 - col));       // back face, mirrored so the B reads right from behind
        }
    }

    private boolean isFountainSpot() {
        Location o = loc(0, 0, 0);
        return facing == BlockFace.NORTH && o.getBlockX() == 292 && o.getBlockY() == 46 && o.getBlockZ() == 272;
    }

    private static synchronized List<String[]> fountain() {
        if (fountain != null) return fountain;
        List<String[]> out = new ArrayList<>();
        try (InputStream in = Monument.class.getResourceAsStream("/fountain.txt")) {
            if (in != null) for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] f = line.split(" ", 4);
                if (f.length == 4) out.add(f);
            }
        } catch (IOException e) { /* no repair, the chip still builds */ }
        return fountain = out;
    }

    private static boolean inChip(int x, int y, int z) {
        if (z != 0 && z != 1) return false;
        if (y == 0) return x >= -2 && x <= 1;
        int row = SIZE - y, col = x + 6;
        return row >= 0 && row < SIZE && col >= 0 && col < SIZE && cell(row, col) != 0;
    }

    private void m(int x, int y, int z, char c) {
        switch (c) {
            case 'R' -> set(x, y, z, Material.QUARTZ_BLOCK);
            case 'G', 'F' -> set(x, y, z, Material.GOLD_BLOCK);
            case 'B' -> set(x, y, z, Material.BLACK_TERRACOTTA);
            default -> { }
        }
    }

    @Override public Location center() { return loc(-0.5, 7, 0.5); }

    @Override public void click(Player p, Block b, boolean left) { }

    @Override public void tick(long now) {
        if (holo != null) return;
        holo = new Holo(loc(-0.5, 14.6, 0.5));
        holo.set(List.of(Component.text("BLOCKBET", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true),
                Component.text("blockbet.club", NamedTextColor.WHITE)));
    }

    @Override public void removeHolos() { if (holo != null) { holo.remove(); holo = null; } }
}
