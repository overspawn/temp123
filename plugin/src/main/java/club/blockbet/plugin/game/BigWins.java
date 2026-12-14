package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/** Server-wide announcement for huge wins only. Threshold is net profit, set in config. */
public final class BigWins {
    private final BlockBet plugin;
    public BigWins(BlockBet plugin) { this.plugin = plugin; }

    public void maybeAnnounce(Player winner, String game, long profit) {
        maybeAnnounce(winner.getName(), game, profit, winner);
    }

    public void maybeAnnounce(String winnerName, String game, long profit, Player winner) {
        long threshold = Fmt.units(plugin.getConfig().getDouble("big-win-profit", 1000));
        if (profit < threshold) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Theme.send(p, Theme.GOLD.text(p, "★ ").append(Theme.TEXT.text(p, winnerName))
                    .append(Theme.MUTED.text(p, " just won "))
                    .append(Theme.WIN.text(p, Fmt.coins(profit) + " coins"))
                    .append(Theme.MUTED.text(p, " on " + game + "!")));
            if (p != winner) p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.4f);
        }
    }
}
