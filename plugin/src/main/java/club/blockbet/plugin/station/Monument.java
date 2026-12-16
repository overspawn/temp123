package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Decoration: a giant BlockBet casino chip standing on its edge, with a "B" on both faces and the name floating
 * above. 10 wide, 10 tall, 2 thick, on a chiseled quartz stand; 1.8 blocks only. Built to replace the prismarine
 * globe in the front fountain: the globe's blocks (prismarine, diamond, light blue carpet) inside the box it
 * stood in are cleared, and everything else there (pedestal, pillars, water) is left alone.
 * Placed like any station: stand 2 blocks in front of where the chip's bottom-centre goes and face it.
 */
public final class Monument extends Station {
    private static final String[] CHIP = {
            "...RRRR...",
            ".RRFFFFRR.",
            ".RFBBBFFR.",
            "RFFBFFBFFR",
            "RFFBBBFFFR",
            "RFFBFFBFFR",
            "RFFBFFBFFR",
            ".RFBBBFFR.",
            ".RRFFFFRR.",
            "...RRRR...",
    };
    private static final Set<Material> GLOBE = Set.of(Material.PRISMARINE, Material.DIAMOND_BLOCK, Material.LIGHT_BLUE_CARPET, Material.AIR);
    private Holo holo;

    public Monument(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "monument", origin, facing);
    }

    @Override protected void layout() {
        // clear the old globe (only its own blocks, so the fountain around it stays)
        for (int x = -4; x <= 3; x++) for (int y = 0; y <= 8; y++) for (int z = -3; z <= 4; z++) {
            if (inChip(x, y, z)) continue;
            if (GLOBE.contains(at(x, y, z).getType())) set(x, y, z, Material.AIR);
        }
        for (int x = -2; x <= 1; x++) for (int z = 0; z <= 1; z++) set(x, 0, z, Material.CHISELED_QUARTZ_BLOCK);
        for (int row = 0; row < 10; row++) for (int col = 0; col < 10; col++) {
            int y = 10 - row;
            m(col - 5, y, 0, CHIP[row].charAt(col), row + col);          // front face
            m(col - 5, y, 1, CHIP[row].charAt(9 - col), row + col);      // back face, mirrored so the B reads right from behind
        }
    }

    private static boolean inChip(int x, int y, int z) {
        if (y == 0) return x >= -2 && x <= 1 && (z == 0 || z == 1);
        int row = 10 - y, col = x + 5;
        return (z == 0 || z == 1) && row >= 0 && row < 10 && col >= 0 && col < 10 && CHIP[row].charAt(col) != '.';
    }

    private void m(int x, int y, int z, char c, int parity) {
        switch (c) {
            case 'R' -> set(x, y, z, parity % 2 == 0 ? Material.QUARTZ_BLOCK : Material.GOLD_BLOCK);   // striped chip edge
            case 'F' -> set(x, y, z, Material.GOLD_BLOCK);
            case 'B' -> set(x, y, z, Material.BLACK_TERRACOTTA);
            default -> { }
        }
    }

    @Override public Location center() { return loc(-0.5, 6, 0.5); }

    @Override public void click(Player p, Block b, boolean left) { }

    @Override public void tick(long now) {
        if (holo != null) return;
        holo = new Holo(loc(-0.5, 12.6, 0.5));
        holo.set(List.of(Component.text("BLOCKBET", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true),
                Component.text("blockbet.club", NamedTextColor.WHITE)));
    }

    @Override public void removeHolos() { if (holo != null) { holo.remove(); holo = null; } }
}
