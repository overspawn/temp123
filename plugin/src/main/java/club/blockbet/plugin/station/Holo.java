package club.blockbet.plugin.station;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;

/**
 * Floating text made of invisible marker armor stands: the one hologram that every client from
 * 1.8 up can see. Stands are not saved with the world; they are respawned if a chunk reloads.
 */
public final class Holo {
    private static final double SPACING = 0.27;
    private final Location top;
    private final List<ArmorStand> stands = new ArrayList<>();
    private List<Component> lines = List.of();

    public Holo(Location top) { this.top = top; }

    public void set(List<Component> next) {
        if (next.equals(lines) && stands.stream().allMatch(ArmorStand::isValid) && stands.size() == next.size()) return;
        lines = List.copyOf(next);
        if (!top.isChunkLoaded()) return;
        while (stands.size() > next.size()) stands.remove(stands.size() - 1).remove();
        for (int i = 0; i < next.size(); i++) {
            Location at = top.clone().subtract(0, i * SPACING, 0);
            if (i < stands.size() && stands.get(i).isValid()) {
                stands.get(i).customName(next.get(i));
                continue;
            }
            Component line = next.get(i);
            ArmorStand s = top.getWorld().spawn(at, ArmorStand.class, a -> {
                a.setMarker(true);
                a.setInvisible(true);
                a.setGravity(false);
                a.setInvulnerable(true);
                a.setSilent(true);
                a.setPersistent(false);
                a.setCanPickupItems(false);
                a.customName(line);
                a.setCustomNameVisible(true);
                a.addScoreboardTag("blockbet-holo");
            });
            if (i < stands.size()) stands.set(i, s); else stands.add(s);
        }
    }

    public void remove() { stands.forEach(ArmorStand::remove); stands.clear(); lines = List.of(); }
}
