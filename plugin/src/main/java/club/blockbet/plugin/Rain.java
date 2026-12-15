package club.blockbet.plugin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Chat rain: every 30 minutes, 10 promo coins are split between players who chatted in the last
 * 10 minutes. The backend decides who qualifies (depositors only, so alts can't farm it), how much,
 * and refuses to rain more often than its interval.  config.yml: rain: { enabled: true, minutes: 30 }
 */
public final class Rain implements Listener {
    private static final long WINDOW_MS = 10 * 60_000;
    private final BlockBet plugin;
    private final Map<UUID, Long> lastChat = new ConcurrentHashMap<>();

    public Rain(BlockBet plugin) {
        this.plugin = plugin;
        long ticks = Math.max(1, plugin.getConfig().getLong("rain.minutes", 30)) * 60L * 20L;
        Bukkit.getScheduler().runTaskTimer(plugin, this::drop, ticks, ticks);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) { lastChat.put(e.getPlayer().getUniqueId(), System.currentTimeMillis()); }

    private void drop() {
        if (!plugin.getConfig().getBoolean("rain.enabled", true)) return;
        long now = System.currentTimeMillis();
        lastChat.values().removeIf(t -> now - t > WINDOW_MS);
        JsonArray uuids = new JsonArray();
        Player asker = null;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Long t = lastChat.get(p.getUniqueId());
            if (t != null && now - t <= WINDOW_MS) { uuids.add(p.getUniqueId().toString()); if (asker == null) asker = p; }
        }
        if (asker == null) return;   // nobody chatting: no rain this time
        JsonObject body = new JsonObject();
        body.add("uuids", uuids);
        plugin.api().then(plugin.api().post(asker, "/rain", body), r -> {
            long each = r.get("each").getAsLong();
            JsonArray got = r.getAsJsonArray("players");
            if (each <= 0 || got.isEmpty()) return;
            for (Player p : Bukkit.getOnlinePlayers())
                Theme.send(p, Theme.ACCENT.text(p, "It's raining coins! ").decoration(TextDecoration.BOLD, true)
                        .append(Theme.TEXT.text(p, Fmt.coins(each * got.size()) + " promo coins split between " + got.size() + " chatter" + (got.size() == 1 ? "" : "s") + ".")));
            for (JsonElement e : got) {
                Player p = Bukkit.getPlayer(UUID.fromString(e.getAsJsonObject().get("uuid").getAsString()));
                if (p == null) continue;
                Theme.send(p, Theme.WIN.text(p, "+" + Fmt.coins(each) + " promo coins from the rain (house games only)."));
                p.playSound(p.getLocation(), Sound.WEATHER_RAIN, 0.6f, 1.4f);
            }
        }, err -> plugin.getLogger().info("Rain skipped: " + err));
    }
}
