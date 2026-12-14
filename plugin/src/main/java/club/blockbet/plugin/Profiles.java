package club.blockbet.plugin;

import com.google.gson.JsonObject;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.bukkit.entity.Player;

/** Latest /me snapshot per online player: stats, tier, settings. Refreshed on join and after bets. */
public final class Profiles {
    private final BlockBet plugin;
    private final Map<UUID, JsonObject> cache = new ConcurrentHashMap<>();

    public Profiles(BlockBet plugin) { this.plugin = plugin; }

    public JsonObject get(Player p) { return cache.get(p.getUniqueId()); }

    public void refresh(Player p) { refresh(p, me -> {}); }

    public void refresh(Player p, Consumer<JsonObject> then) {
        plugin.api().then(plugin.api().get(p, "/me"), me -> {
            cache.put(p.getUniqueId(), me);
            if (p.isOnline()) plugin.nametags().update(p, me);
            then.accept(me);
        }, err -> plugin.getLogger().fine("profile refresh failed for " + p.getName() + ": " + err));
    }

    public void forget(Player p) { cache.remove(p.getUniqueId()); }

    public static long wagered(JsonObject me) { return me == null ? 0 : me.get("wagered").getAsLong(); }
}
