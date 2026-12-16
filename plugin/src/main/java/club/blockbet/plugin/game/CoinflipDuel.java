package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.station.BetMenu;
import com.google.gson.JsonObject;
import java.time.Duration;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

/**
 * /coinflip <player>: pick a side and a wager, and that player gets a challenge in chat with ACCEPT and
 * DECLINE buttons (/coinflip accept <name>, /coinflip decline <name>). The backend holds both stakes,
 * flips with its own seed and refunds a challenge nobody answers within a minute. Paid coins only.
 */
public final class CoinflipDuel {
    private CoinflipDuel() {}

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1) + (s.endsWith(".") ? "" : "."); }

    public static void command(BlockBet plugin, Player p, String[] args) {
        String sub = args[0].toLowerCase();
        if ((sub.equals("accept") || sub.equals("decline") || sub.equals("cancel")) && args.length >= 2) {
            if (sub.equals("accept")) accept(plugin, p, args[1]); else decline(plugin, p, args[1]);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) { Theme.send(p, Theme.LOSS.text(p, args[0] + " isn't online.")); return; }
        if (target.equals(p)) { Theme.send(p, Theme.LOSS.text(p, "You can't challenge yourself.")); return; }
        challenge(plugin, p, target);
    }

    private static void challenge(BlockBet plugin, Player p, Player target) {
        String name = target.getName();
        new BetMenu(plugin, p, "Coinflip vs " + name, List.of(
                new BetMenu.Option("heads", Material.GOLD_BLOCK, Theme.GOLD, "Heads"),
                new BetMenu.Option("tails", Material.IRON_BLOCK, Theme.TEXT, "Tails")),
                "heads", null, "CHALLENGE", (pl, side, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("to", name); body.addProperty("side", side); body.addProperty("wager", wager);
            plugin.api().then(plugin.api().post(pl, "/coinflip/challenge", body), r -> {
                long secs = r.get("expiresInMs").getAsLong() / 1000;
                Theme.send(pl, Theme.TEXT.text(pl, "Challenge sent to " + name + ": " + Fmt.coins(wager) + " coins, you have " + side + ". ")
                        .append(Theme.MUTED.text(pl, "[Cancel]").clickEvent(ClickEvent.runCommand("/coinflip cancel " + name))
                                .hoverEvent(HoverEvent.showText(Theme.MUTED.text(pl, "Call it off and get your coins back")))));
                Player t = Bukkit.getPlayerExact(name);
                if (t == null) return;
                String other = side.equals("heads") ? "tails" : "heads";
                Theme.send(t, Theme.GOLD.text(t, pl.getName() + " challenges you to a coinflip for " + Fmt.coins(wager) + " coins. ")
                        .append(Theme.MUTED.text(t, "You'd have " + other + ". ")));
                t.sendMessage(Component.text("   ")
                        .append(Theme.WIN.text(t, "[ACCEPT]").decoration(TextDecoration.BOLD, true)
                                .clickEvent(ClickEvent.runCommand("/coinflip accept " + pl.getName()))
                                .hoverEvent(HoverEvent.showText(Theme.MUTED.text(t, "Put in " + Fmt.coins(wager) + " coins and flip"))))
                        .append(Component.text("   "))
                        .append(Theme.LOSS.text(t, "[DECLINE]").decoration(TextDecoration.BOLD, true)
                                .clickEvent(ClickEvent.runCommand("/coinflip decline " + pl.getName())))
                        .append(Theme.MUTED.text(t, "   expires in " + secs + "s")));
                t.playSound(t.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.6f);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    // The backend refunds it on its own; this only tells the challenger if it went unanswered.
                    JsonObject q = new JsonObject(); q.addProperty("with", name);
                    plugin.api().then(plugin.api().post(pl, "/coinflip/decline", q),
                            ok -> Theme.send(pl, Theme.MUTED.text(pl, name + " didn't answer your coinflip. Your " + Fmt.coins(wager) + " coins are back.")),
                            err -> { });
                }, secs * 20 - 10);
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, cap(err))));
        }).open();
    }

    private static void accept(BlockBet plugin, Player p, String from) {
        JsonObject body = new JsonObject(); body.addProperty("from", from);
        plugin.api().then(plugin.api().post(p, "/coinflip/accept", body), r -> {
            String result = r.get("result").getAsString();
            Player ch = Bukkit.getPlayerExact(r.getAsJsonObject("from").get("name").getAsString());
            long wager = r.get("wager").getAsLong(), prize = r.get("prize").getAsLong();
            String winner = r.getAsJsonObject("winner").get("name").getAsString();
            flip(plugin, p, result, winner, wager, prize);
            if (ch != null) flip(plugin, ch, result, winner, wager, prize);
        }, err -> Theme.send(p, Theme.LOSS.text(p, cap(err))));
    }

    private static void decline(BlockBet plugin, Player p, String other) {
        JsonObject body = new JsonObject(); body.addProperty("with", other);
        plugin.api().then(plugin.api().post(p, "/coinflip/decline", body), r -> {
            Theme.send(p, Theme.MUTED.text(p, "Coinflip with " + other + " called off. Any coins put in went back."));
            Player o = Bukkit.getPlayerExact(other);
            if (o != null) Theme.send(o, Theme.MUTED.text(o, "The coinflip between you and " + p.getName() + " was called off. Any coins put in went back."));
        }, err -> Theme.send(p, Theme.LOSS.text(p, cap(err))));
    }

    /** About two seconds of the coin turning over in a title, then who won. */
    private static void flip(BlockBet plugin, Player p, String result, String winner, long wager, long prize) {
        Title.Times fast = Title.Times.times(Duration.ZERO, Duration.ofMillis(400), Duration.ZERO);
        for (int i = 0; i < 10; i++) {
            final int k = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                boolean heads = k % 2 == 0;
                p.showTitle(Title.title((heads ? Theme.GOLD : Theme.TEXT).text(p, heads ? "HEADS" : "TAILS"), Theme.MUTED.text(p, "flipping..."), fast));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.7f, 1f + k * 0.08f);
            }, i * 4L);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            boolean won = p.getName().equals(winner);
            p.showTitle(Title.title(Theme.GOLD.text(p, result.toUpperCase()),
                    (won ? Theme.WIN : Theme.LOSS).text(p, won ? "You won " + Fmt.coins(prize) + " coins" : winner + " won"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(2500), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 1.2f);
            Theme.send(p, Theme.MUTED.text(p, "Coinflip: " + result + ". ").append(won
                    ? Theme.WIN.text(p, "You won " + Fmt.coins(prize) + " coins.")
                    : Theme.LOSS.text(p, winner + " won. You lost " + Fmt.coins(wager) + " coins.")));
            plugin.afterBet(p, "Coinflip", wager, won ? prize : 0);
        }, 42L);
    }
}
