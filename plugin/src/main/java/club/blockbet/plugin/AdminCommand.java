package club.blockbet.plugin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * /bbadmin user <name> | stats | locked
 *
 * READ-ONLY. There is no admin command that changes balances, credits coins or unlocks
 * accounts, because the backend has no route that could do it. Access is limited to the
 * console and to UUIDs listed under "admins" in config.yml (a file on the server machine),
 * so a hacked or opped Minecraft account cannot make itself an admin.
 */
public final class AdminCommand implements CommandExecutor, TabCompleter {
    private final BlockBet plugin;
    public AdminCommand(BlockBet plugin) { this.plugin = plugin; }

    private boolean isAdmin(CommandSender s) {
        if (!(s instanceof Player p)) return true; // console
        return plugin.getConfig().getStringList("admins").stream().anyMatch(u -> u.equalsIgnoreCase(p.getUniqueId().toString()));
    }

    @Override
    public boolean onCommand(@NotNull CommandSender s, @NotNull Command c, @NotNull String l, String @NotNull [] a) {
        if (!isAdmin(s)) { s.sendMessage("Unknown command."); return true; }
        if (a.length == 0) { s.sendMessage("/bbadmin user <name> | stats | locked   (read-only)"); return true; }
        UUID asUuid = s instanceof Player p ? p.getUniqueId() : new UUID(0, 0);
        String asName = s instanceof Player p ? p.getName() : null;
        plugin.getLogger().info("[admin] " + s.getName() + " ran /bbadmin " + String.join(" ", a));
        switch (a[0].toLowerCase()) {
            case "user" -> {
                if (a.length < 2) { s.sendMessage("/bbadmin user <name>"); return true; }
                plugin.api().then(plugin.api().get(asUuid, asName, "/admin/user", "target", a[1]), u -> {
                    s.sendMessage("§b§lBlockBet admin §7» §f" + u.get("name").getAsString() + " §7(" + u.get("uuid").getAsString() + ")");
                    s.sendMessage("§7 Balance §6" + Fmt.coins(u.get("balance").getAsLong()) + " §7(paid §f" + Fmt.coins(u.get("paid").getAsLong())
                            + " §7· promo §d" + Fmt.coins(u.get("promo").getAsLong()) + "§7) · tier §f" + u.get("tier").getAsString()
                            + " §7· rakeback pending §f" + Fmt.coins(u.get("rakebackPending").getAsLong()));
                    s.sendMessage("§7 Deposited §f" + Fmt.coins(u.get("deposited").getAsLong()) + " coins §7(" + eth(u.get("depositedWei")) + " ETH)");
                    s.sendMessage("§7 Wagered §f" + Fmt.coins(u.get("wagered").getAsLong()) + " §7· profit " + signed(u.get("profit").getAsLong())
                            + " §7· bets §f" + u.get("bets").getAsLong());
                    s.sendMessage("§7 Terms accepted §f" + str(u.get("attestedAt")) + " §7· locked " + (u.get("locked").getAsBoolean()
                            ? "§cyes (" + str(u.get("lockReason")) + ", " + str(u.get("lockedAt")) + ")" : "§ano"));
                    s.sendMessage("§7 Deposit address §f" + str(u.get("depositAddress")));
                    for (JsonElement e : u.getAsJsonArray("promoGrants")) {
                        JsonObject g = e.getAsJsonObject();
                        s.sendMessage("§8  " + g.get("created_at").getAsString() + " §dpromo +" + Fmt.coins(g.get("amount").getAsLong()) + " §7" + g.get("reason").getAsString());
                    }
                    for (JsonElement e : u.getAsJsonArray("recentTips")) {
                        JsonObject t = e.getAsJsonObject();
                        s.sendMessage("§8  " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(new java.util.Date(t.get("created_ms").getAsLong()))
                                + " §etip §f" + str(t.get("from_name")) + " §7→ §f" + str(t.get("to_name")) + " §6" + Fmt.coins(t.get("amount").getAsLong()));
                    }
                    for (JsonElement e : u.getAsJsonArray("recentBets")) {
                        JsonObject b = e.getAsJsonObject();
                        s.sendMessage("§8  " + b.get("created_at").getAsString() + " §7" + b.get("game").getAsString() + " §f"
                                + Fmt.coins(b.get("wager").getAsLong()) + " §7→ " + signed(b.get("payout").getAsLong() - b.get("wager").getAsLong()));
                    }
                }, err -> s.sendMessage("§c" + err));
            }
            case "stats" -> plugin.api().then(plugin.api().get(asUuid, asName, "/admin/stats"), t -> {
                s.sendMessage("§b§lBlockBet admin §7» house stats");
                s.sendMessage("§7 Players §f" + t.get("players").getAsLong() + " §7· depositors §f" + t.get("depositors").getAsLong()
                        + " §7· locked §f" + t.get("lockedAccounts").getAsLong());
                s.sendMessage("§7 Deposited §f" + Fmt.coins(t.get("depositedCoins").getAsLong()) + " coins §7(" + eth(t.get("depositedWei")) + " ETH)");
                s.sendMessage("§7 Wagered §f" + Fmt.coins(t.get("wagered").getAsLong()) + " §7· house profit " + signed(t.get("houseProfit").getAsLong()));
                s.sendMessage("§7 Bonuses paid §f" + Fmt.coins(t.get("bonusesPaid").getAsLong()) + " §7· coins in wallets §f"
                        + Fmt.coins(t.get("coinsOutstanding").getAsLong()) + " §7· open rounds §f" + t.get("openRounds").getAsLong());
                s.sendMessage("§7 Promo coins given §d" + Fmt.coins(t.get("promoGranted").getAsLong()) + " §7· promo in wallets §d"
                        + Fmt.coins(t.get("promoOutstanding").getAsLong()) + " §7· tips last 24h §e" + Fmt.coins(t.get("tipsLast24h").getAsLong()));
            }, err -> s.sendMessage("§c" + err));
            case "locked" -> plugin.api().then(plugin.api().get(asUuid, asName, "/admin/locked"), t -> {
                s.sendMessage("§b§lBlockBet admin §7» locked accounts");
                for (JsonElement e : t.getAsJsonArray("locked")) {
                    JsonObject u = e.getAsJsonObject();
                    s.sendMessage("§7 " + str(u.get("name")) + " §8" + str(u.get("reason")) + " " + str(u.get("locked_at"))
                            + " §7(frozen " + Fmt.coins(u.get("balance").getAsLong()) + ")");
                }
            }, err -> s.sendMessage("§c" + err));
            default -> s.sendMessage("/bbadmin user <name> | stats | locked   (read-only)");
        }
        return true;
    }

    private static String str(JsonElement e) { return e == null || e.isJsonNull() ? "-" : e.getAsString(); }
    private static String eth(JsonElement wei) { return new BigDecimal(wei.getAsString()).movePointLeft(18).stripTrailingZeros().toPlainString(); }
    private static String signed(long v) { return (v >= 0 ? "§a+" : "§c") + Fmt.coins(v); }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command c, @NotNull String l, String @NotNull [] a) {
        if (!isAdmin(s)) return List.of();
        if (a.length == 1) return List.of("user", "stats", "locked");
        if (a.length == 2 && a[0].equalsIgnoreCase("user")) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        return List.of();
    }
}
