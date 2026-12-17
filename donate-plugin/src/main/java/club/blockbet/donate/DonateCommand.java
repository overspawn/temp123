package club.blockbet.donate;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * /donate <code> <amount>   checks the code and the player's paid coins (nothing changes), then asks to confirm
 * /donate confirm           burns the coins (the backend checks everything again, atomically)
 * The player is always the one who typed the command (online-mode, so their UUID is Mojang-verified).
 */
final class DonateCommand implements CommandExecutor, TabCompleter, Listener {

    private static final long CONFIRM_MS = 30_000;
    private static final Pattern CODE = Pattern.compile("[A-HJKMNP-Z2-9]{8}");   // as the backend makes them (src/donate.js)

    private record Pending(String code, long units, long expires) {}

    private final DonatePlugin plugin;
    private final Backend backend;
    private final String bot;
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();   // a request for this player is still on its way

    DonateCommand(DonatePlugin plugin, Backend backend, String bot) {
        this.plugin = plugin;
        this.backend = backend;
        this.bot = bot == null ? "" : bot.trim();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Only players can donate."); return true; }
        if (args.length == 1 && args[0].equalsIgnoreCase("confirm")) { confirm(p); return true; }
        if (args.length != 2) { usage(p); return true; }
        String code = args[0].trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) { p.sendMessage(error("That isn't a donation code.")); usage(p); return true; }
        long units = parseCoins(args[1]);
        if (units <= 0) { p.sendMessage(error("The amount must be coins with at most 2 decimals, like 5 or 2.50.")); return true; }
        if (!busy.add(p.getUniqueId())) { p.sendMessage(error("Still working on your last /donate. One moment.")); return true; }
        pending.remove(p.getUniqueId());

        then(p, backend.get(p.getUniqueId(), p.getName(), "/donate/check", "code", code, "amount", Long.toString(units)), r -> {
            pending.put(p.getUniqueId(), new Pending(code, units, System.currentTimeMillis() + CONFIRM_MS));
            p.sendMessage(Component.text("Donate ", NamedTextColor.GRAY)
                    .append(Component.text(coins(units) + " paid coins", NamedTextColor.GOLD))
                    .append(Component.text(" to BlockBet? You have " + coins(r.get("paid").getAsLong()) + " paid coins.", NamedTextColor.GRAY)));
            p.sendMessage(Component.text("Donated coins are burned: they can't be returned and you get nothing back. ", NamedTextColor.GRAY)
                    .append(Component.text("[Confirm]", NamedTextColor.GREEN, TextDecoration.BOLD)
                            .clickEvent(ClickEvent.runCommand("/donate confirm"))
                            .hoverEvent(HoverEvent.showText(Component.text("Click, or type /donate confirm within 30 seconds", NamedTextColor.GRAY)))));
        }, err -> p.sendMessage(error(err)));
        return true;
    }

    private void confirm(Player p) {
        Pending t = pending.remove(p.getUniqueId());
        if (t == null || t.expires() < System.currentTimeMillis()) {
            p.sendMessage(error("Nothing to confirm. Run the /donate command from the donation bot again."));
            return;
        }
        if (!busy.add(p.getUniqueId())) { p.sendMessage(error("Still working on your last /donate. One moment.")); return; }
        JsonObject body = new JsonObject();
        body.addProperty("code", t.code());
        body.addProperty("amount", t.units());
        then(p, backend.post(p.getUniqueId(), p.getName(), "/donate", body), r -> {
            p.sendMessage(Component.text("Thank you! You donated " + coins(t.units()) + " coins to BlockBet.", NamedTextColor.GREEN));
            p.sendMessage(Component.text("Paid coins left: " + coins(r.get("paid").getAsLong()), NamedTextColor.GRAY));
            plugin.getLogger().info("Donation: " + p.getName() + " (" + p.getUniqueId() + ") burned " + coins(t.units()) + " coins, code " + t.code());
        }, err -> p.sendMessage(error(err)),
           // No answer: the coins may or may not be gone. The code works once, so trying again can never take them twice.
           () -> p.sendMessage(error("The casino didn't answer. Check /balance: if your coins are still there, run the command again. A code can never be used twice.")));
    }

    private void usage(Player p) {
        Component where = Component.text("the donation bot on Telegram", NamedTextColor.AQUA);
        if (bot.matches("@?[A-Za-z0-9_]{5,32}")) {
            String name = bot.startsWith("@") ? bot.substring(1) : bot;
            where = Component.text("@" + name, NamedTextColor.AQUA, TextDecoration.UNDERLINED)
                    .append(Component.text(" on Telegram", NamedTextColor.AQUA))
                    .clickEvent(ClickEvent.openUrl("https://t.me/" + name));
        }
        p.sendMessage(Component.text("To donate paid coins, get a code from ", NamedTextColor.GRAY).append(where)
                .append(Component.text(", then run ", NamedTextColor.GRAY))
                .append(Component.text("/donate <code> <amount>", NamedTextColor.WHITE)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pending.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------ helpers

    private void then(Player p, CompletableFuture<JsonObject> f, Consumer<JsonObject> ok, Consumer<String> refused) {
        then(p, f, ok, refused, () -> refused.accept("The casino is temporarily unavailable. Try again in a moment."));
    }

    /** Callbacks run on the main thread; nothing is shown to a player who has left. */
    private void then(Player p, CompletableFuture<JsonObject> f, Consumer<JsonObject> ok, Consumer<String> refused, Runnable unreachable) {
        UUID id = p.getUniqueId();
        f.whenComplete((v, err) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            busy.remove(id);
            Throwable cause = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
            if (cause != null && !(cause instanceof Backend.Refused)) plugin.getLogger().warning("Backend unreachable: " + cause);
            if (!p.isOnline()) return;
            if (cause == null) ok.accept(v);
            else if (cause instanceof Backend.Refused r) refused.accept(r.getMessage());
            else unreachable.run();
        }));
    }

    private static Component error(String msg) {
        String m = msg.isEmpty() ? msg : Character.toUpperCase(msg.charAt(0)) + msg.substring(1);
        return Component.text(m, NamedTextColor.RED);
    }

    /** Units (1/100 coin) as coins: 123456 -> "1,234.56". */
    static String coins(long units) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.US);
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return f.format(BigDecimal.valueOf(units).movePointLeft(2).setScale(2, RoundingMode.UNNECESSARY));
    }

    /** "5", "2.50", "1,200.05" as units, or -1. At most 2 decimals; never rounds. */
    static long parseCoins(String s) {
        String t = s.trim().replace("$", "").replace(",", "");
        if (!t.matches("\\d{1,9}(\\.\\d{1,2})?")) return -1;
        return new BigDecimal(t).movePointRight(2).longValueExact();
    }
}
