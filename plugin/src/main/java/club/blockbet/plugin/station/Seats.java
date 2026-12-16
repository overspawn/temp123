package club.blockbet.plugin.station;

import club.blockbet.plugin.Theme;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;

/**
 * Chairs at the games: right-click a station's quartz slab to sit, sneak to stand up. The player rides an invisible
 * marker armor stand (works on every client from 1.8 up), turned to face the game. One player per seat.
 */
final class Seats {
    /** Height of the invisible seat above the slab's block, so the player's hips rest on the slab. */
    static final double HEIGHT = 0.5;
    private final Map<Long, ArmorStand> taken = new HashMap<>();
    private final Map<UUID, Long> seatOf = new HashMap<>();

    void sit(Player p, Block b, Location face) {
        if (p.isInsideVehicle()) return;
        long key = b.getBlockKey();
        ArmorStand cur = taken.get(key);
        if (cur != null && cur.isValid() && !cur.getPassengers().isEmpty()) { Theme.send(p, Theme.MUTED.text(p, "Someone is sitting there.")); return; }
        if (cur != null) cur.remove();
        Location l = b.getLocation().add(0.5, HEIGHT, 0.5);
        l.setYaw((float) Math.toDegrees(Math.atan2(-(face.getX() - l.getX()), face.getZ() - l.getZ())));
        l.setPitch(0);
        ArmorStand seat = b.getWorld().spawn(l, ArmorStand.class, s -> {
            s.setInvisible(true); s.setMarker(true); s.setGravity(false); s.setInvulnerable(true);
            s.setPersistent(false); s.setSilent(true); s.setSmall(true);
        });
        p.teleport(l.clone().add(0, 0.5, 0));
        if (!seat.addPassenger(p)) { seat.remove(); return; }
        taken.put(key, seat);
        seatOf.put(p.getUniqueId(), key);
    }

    /** The player got off (sneak, quit, teleport): remove their seat and stand them on top of the slab. */
    void left(Player p, boolean standUp) {
        Long key = seatOf.remove(p.getUniqueId());
        if (key == null) return;
        ArmorStand s = taken.remove(key);
        if (s == null) return;
        Location top = s.getLocation().clone();
        s.remove();
        if (standUp && p.isOnline()) p.teleport(new Location(top.getWorld(), top.getX(), Block.getBlockKeyY(key) + 0.5, top.getZ(), p.getLocation().getYaw(), p.getLocation().getPitch()));
    }

    boolean isSeatStand(org.bukkit.entity.Entity e) { return e instanceof ArmorStand && taken.containsValue(e); }

    void clear() { taken.values().forEach(ArmorStand::remove); taken.clear(); seatOf.clear(); }
}
