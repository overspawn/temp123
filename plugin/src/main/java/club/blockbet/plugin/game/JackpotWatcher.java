package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/** Watches the shared jackpot and tells the round's players who won. Huge wins go server-wide. */
public final class JackpotWatcher {
    private final BlockBet plugin;
    private final Map<Long, Set<UUID>> players = new ConcurrentHashMap<>();
    private long lastSeen = -1;

    public JackpotWatcher(BlockBet plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::poll, 40L, 40L);
    }

    public void joined(Player p, long roundId) { players.computeIfAbsent(roundId, k -> ConcurrentHashMap.newKeySet()).add(p.getUniqueId()); }

    private void poll() {
        if (players.isEmpty() && lastSeen >= 0) return; // nothing to report
        Player any = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        if (any == null) return;
        plugin.api().then(plugin.api().get(any, "/jackpot"), v -> {
            if ((!v.has("last") || v.get("last").isJsonNull())) { lastSeen = 0; return; } // no round drawn yet: the first one must still be announced
            JsonObject l = v.getAsJsonObject("last");
            long id = l.get("id").getAsLong();
            if (lastSeen < 0) { lastSeen = id; return; }
            if (id == lastSeen) return;
            lastSeen = id;
            Set<UUID> in = players.remove(id);
            String winner = l.get("winner").getAsString();
            long payout = l.get("payout").getAsLong(), pot = l.get("pot").getAsLong();
            UUID winnerUuid = UUID.fromString(l.get("winnerUuid").getAsString());
            if (in != null) for (UUID u : in) {
                Player p = Bukkit.getPlayer(u);
                if (p == null) continue;
                boolean me = u.equals(winnerUuid);
                Theme.send(p, Theme.MUTED.text(p, "Jackpot #" + id + ": ").append(me
                        ? Theme.WIN.text(p, "You looted the " + Fmt.coins(pot) + "-coin chest! +" + Fmt.coins(payout) + " coins")
                        : Theme.TEXT.text(p, winner).append(Theme.MUTED.text(p, " looted the " + Fmt.coins(pot) + "-coin chest."))));
                p.playSound(p.getLocation(), me ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 1f);
                plugin.profiles().refresh(p);
            }
            Player w = Bukkit.getPlayer(winnerUuid);
            plugin.bigWins().maybeAnnounce(winner, "Jackpot", payout - l.get("winnerStake").getAsLong(), w);
        }, e -> {});
    }

}
