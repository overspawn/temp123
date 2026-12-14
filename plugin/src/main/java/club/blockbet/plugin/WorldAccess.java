package club.blockbet.plugin;

import com.google.gson.JsonObject;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Worlds unlocked by total coins wagered. config.yml:
 *   world-access:
 *     vip_lounge: 2500000
 * Covers commands, portals and plugins that teleport, since all of them fire a teleport event.
 */
public final class WorldAccess implements Listener {
    private final BlockBet plugin;
    public WorldAccess(BlockBet plugin) { this.plugin = plugin; }

    public long required(World w) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-access");
        return s == null ? 0 : s.getLong(w.getName(), 0) * Fmt.UNITS_PER_COIN;
    }

    public boolean allowed(Player p, World w) {
        long need = required(w);
        if (need <= 0 || p.hasPermission("blockbet.worldbypass")) return true;
        JsonObject me = plugin.profiles().get(p);
        return me != null && Profiles.wagered(me) >= need;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        World to = e.getTo().getWorld();
        if (to == null || to.equals(e.getFrom().getWorld()) || allowed(e.getPlayer(), to)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        long need = required(to);
        long have = Profiles.wagered(plugin.profiles().get(p));
        Theme.send(p, Theme.LOSS.text(p, "Locked: ").append(Theme.TEXT.text(p, to.getName()))
                .append(Theme.MUTED.text(p, " opens at " + Fmt.compact(need) + " coins wagered (you: " + Fmt.compact(have) + ").")));
    }

    /** After join (once their profile has loaded), move them out of a world they can't access. */
    public void checkCurrent(Player p) {
        if (allowed(p, p.getWorld())) return;
        World main = Bukkit.getWorlds().get(0);
        p.teleport(main.getSpawnLocation());
        Theme.send(p, Theme.MUTED.text(p, "You were moved to spawn: that world needs more coins wagered."));
    }
}
