package club.blockbet.plugin.station;

import club.blockbet.plugin.ClientVersion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;

/**
 * Floating text. Each player sees the kind their client draws best:
 *  - 1.19.4 and newer: one text display holding every line, so lines can never overlap;
 *  - older clients (down to 1.8): one invisible marker armor stand per line.
 * Neither is saved with the world; both are respawned if a chunk reloads.
 */
public final class Holo {
    private static final double SPACING = 0.28;
    private static Plugin plugin;
    private static final Set<Holo> ALL = Collections.newSetFromMap(new WeakHashMap<>());

    private final Location top;
    private final List<ArmorStand> stands = new ArrayList<>();
    private TextDisplay display;
    private List<Component> lines = List.of();

    public Holo(Location top) { this.top = top; ALL.add(this); }

    static void init(Plugin p) { plugin = p; }

    private static boolean modern(Player p) { return ClientVersion.of(p).textDisplays(); }

    /** Show this player the right kind of text on every hologram (on join). */
    static void showAll(Player p) { for (Holo h : new ArrayList<>(ALL)) h.showTo(p); }

    private void showTo(Player p) {
        if (plugin == null) return;
        boolean m = modern(p);
        for (ArmorStand s : stands) if (s.isValid()) { if (m) p.hideEntity(plugin, s); else p.showEntity(plugin, s); }
        if (display != null && display.isValid()) { if (m) p.showEntity(plugin, display); else p.hideEntity(plugin, display); }
    }

    private void showNew(Entity e, boolean forModern) {
        if (plugin == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) if (modern(p) == forModern) p.showEntity(plugin, e);
    }

    public void set(List<Component> next) {
        boolean same = next.equals(lines);
        if (same && stands.size() == next.size() && stands.stream().allMatch(ArmorStand::isValid) && display != null && display.isValid()) return;
        lines = List.copyOf(next);
        if (!top.isChunkLoaded()) return;
        // old clients: one armor stand per line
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
                a.setVisibleByDefault(false);
                a.addScoreboardTag("blockbet-holo");
            });
            showNew(s, false);
            if (i < stands.size()) stands.set(i, s); else stands.add(s);
        }
        // new clients: one text display with every line; its bottom sits where the last line was
        Component text = Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), next);
        if (next.isEmpty()) { if (display != null) display.remove(); display = null; return; }
        Location at = top.clone().subtract(0, (next.size() - 1) * SPACING + 0.05, 0);
        if (display != null && display.isValid()) {
            display.text(text);
            if (display.getLocation().distanceSquared(at) > 0.0001) display.teleport(at);
            return;
        }
        display = top.getWorld().spawn(at, TextDisplay.class, d -> {
            d.text(text);
            d.setBillboard(Display.Billboard.CENTER);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setLineWidth(320);
            d.setShadowed(true);
            d.setBackgroundColor(Color.fromARGB(90, 0, 0, 0));
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.setViewRange(0.6f);
            d.addScoreboardTag("blockbet-holo");
        });
        showNew(display, true);
    }

    public void remove() {
        stands.forEach(ArmorStand::remove); stands.clear();
        if (display != null) display.remove();
        display = null;
        lines = List.of();
    }
}
