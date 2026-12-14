package club.blockbet.plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Gentle play reminders. No limits are enforced: every N minutes of play (only if the
 * player has been betting), they get a short note with their session totals.
 */
public final class Session {
    private static final class S { long start = System.currentTimeMillis(), lastNote = start, wagered, net; boolean active; }

    private final BlockBet plugin;
    private final Map<UUID, S> sessions = new ConcurrentHashMap<>();

    public Session(BlockBet plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20 * 60, 20 * 60);
    }

    public void record(Player p, long wager, long payout) {
        S s = sessions.computeIfAbsent(p.getUniqueId(), k -> new S());
        s.wagered += wager; s.net += payout - wager; s.active = true;
    }

    public void end(Player p) { sessions.remove(p.getUniqueId()); }

    private void tick() {
        long every = plugin.getConfig().getLong("reminder-minutes", 60) * 60_000L;
        if (every <= 0) return;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            S s = sessions.get(p.getUniqueId());
            if (s == null || !s.active || now - s.lastNote < every) continue;
            s.lastNote = now; s.active = false;
            long mins = (now - s.start) / 60_000;
            String time = mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m" : mins + "m";
            Theme.send(p, Theme.MUTED.text(p, "Reminder: you've played for " + time + ", wagered ")
                    .append(Theme.GOLD.text(p, Fmt.coins(s.wagered)))
                    .append(Theme.MUTED.text(p, " coins, net "))
                    .append((s.net >= 0 ? Theme.WIN : Theme.LOSS).text(p, (s.net >= 0 ? "+" : "") + Fmt.coins(s.net)))
                    .append(Theme.MUTED.text(p, ". Take a break any time.")));
        }
    }
}
