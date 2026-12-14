package club.blockbet.plugin;

import com.google.gson.JsonObject;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * The line under each player's name: the one stat they chose (wallet, wagered or profit),
 * unless they set it private or chose none. 1.20.3+ clients see "Wagered 1.2M"; older
 * clients see the plain number followed by "coins" (the same scoreboard, drawn by the client).
 */
public final class Nametags {
    private final Objective obj;

    public Nametags() {
        Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Objective o = sb.getObjective("bb_stat");
        if (o == null) o = sb.registerNewObjective("bb_stat", Criteria.DUMMY, Component.text("coins", NamedTextColor.GRAY));
        o.setDisplaySlot(DisplaySlot.BELOW_NAME);
        this.obj = o;
    }

    public void update(Player p, JsonObject me) {
        JsonObject s = me.getAsJsonObject("settings");
        String stat = s.get("showStat").getAsString();
        long value;
        String label;
        TextColor color;
        switch (stat) {
            case "wallet" -> { if (s.get("privateWallet").getAsBoolean()) { clear(p); return; }
                value = me.get("balance").getAsLong(); label = "Wallet "; color = TextColor.color(0xF7B500); }
            case "wagered" -> { if (s.get("privateWagered").getAsBoolean()) { clear(p); return; }
                value = me.get("wagered").getAsLong(); label = "Wagered "; color = TextColor.color(0x4F7CFF); }
            case "profit" -> { if (s.get("privateProfit").getAsBoolean()) { clear(p); return; }
                value = me.get("profit").getAsLong(); label = "Profit "; color = TextColor.color(value >= 0 ? 0x22D37A : 0xFF4D5E); }
            default -> { clear(p); return; }
        }
        var score = obj.getScore(p.getName());
        score.setScore((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value)));
        String shown = (stat.equals("profit") && value > 0 ? "+" : "") + Fmt.compact(value);
        score.numberFormat(NumberFormat.fixed(Component.text("⛃ " + label + shown, color)));
    }

    public void clear(Player p) { obj.getScore(p.getName()).resetScore(); }
}
