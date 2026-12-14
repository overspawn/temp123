package club.blockbet.plugin;

import club.blockbet.plugin.game.CasinoMenu;
import club.blockbet.plugin.game.CoinflipMenu;
import club.blockbet.plugin.game.CrashMenu;
import club.blockbet.plugin.game.JackpotMenu;
import club.blockbet.plugin.game.PlinkoMenu;
import club.blockbet.plugin.game.MinesMenu;
import club.blockbet.plugin.game.RouletteMenu;
import club.blockbet.plugin.ui.LeaderboardMenu;
import club.blockbet.plugin.ui.RanksMenu;
import club.blockbet.plugin.ui.RewardsMenu;
import club.blockbet.plugin.ui.SettingsMenu;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public final class Commands implements CommandExecutor, TabCompleter {
    private final BlockBet plugin;
    public Commands(BlockBet plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
        switch (cmd.getName().toLowerCase()) {
            case "casino" -> gate(p, () -> new CasinoMenu(plugin, p).open());
            case "coinflip" -> gate(p, () -> new CoinflipMenu(plugin, p).open());
            case "crash" -> gate(p, () -> new CrashMenu(plugin, p).open());
            case "mines" -> gate(p, () -> new MinesMenu(plugin, p).open());
            case "roulette" -> gate(p, () -> new RouletteMenu(plugin, p).open());
            case "jackpot" -> gate(p, () -> new JackpotMenu(plugin, p).open());
            case "plinko" -> gate(p, () -> new PlinkoMenu(plugin, p).open());
            case "leaderboard" -> {
                if (args.length > 0) new RanksMenu(plugin, p, args[0], "all").open();
                else new LeaderboardMenu(plugin, p, "winners", "all", 0).open();
            }
            case "rewards" -> gate(p, () -> new RewardsMenu(plugin, p).open());
            case "settings" -> new SettingsMenu(plugin, p).open();
            case "daily" -> claim(p, "/daily/claim", "daily reward");
            case "rakeback" -> claim(p, "/rakeback/claim", "rakeback");
            case "deposit" -> deposit(p);
            case "balance" -> balance(p);
            case "fair" -> { if (args.length > 0 && args[0].equalsIgnoreCase("rotate")) rotate(p, args.length > 1 ? args[1] : null); else fair(p); }
            case "terms" -> plugin.terms().reopen(p);
            case "selfexclude" -> selfExclude(p, args.length > 0 && args[0].equalsIgnoreCase("confirm"));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command cmd, @NotNull String a, String @NotNull [] args) {
        if (args.length != 1) return List.of();
        return switch (cmd.getName().toLowerCase()) {
            case "selfexclude" -> List.of("confirm");
            case "fair" -> List.of("rotate");
            case "leaderboard" -> null; // online player names
            default -> List.of();
        };
    }

    /**
     * Games only open for players who can actually play: locked accounts are told so, and
     * players who haven't accepted the current terms get the popup instead of a menu.
     */
    private void gate(Player p, Runnable open) {
        plugin.api().then(plugin.api().get(p, "/me"), me -> {
            if (me.get("locked").getAsBoolean())
                Theme.send(p, Theme.MUTED.text(p, "This account is permanently locked from the casino."));
            else if (!me.get("attested").getAsBoolean()) plugin.terms().show(p, me.get("termsVersion").getAsString());
            else open.run();
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    public void deposit(Player p) {
        plugin.api().then(plugin.api().get(p, "/deposit"), r -> {
            String address = r.get("address").getAsString();
            double minUsd = r.get("minDepositUsd").getAsDouble();
            // The ETH price is read from the chain; it is null until the first reading arrives.
            boolean priced = !r.get("usdPerEth").isJsonNull();
            String minEth = !r.get("minDepositWei").isJsonNull()
                    ? new BigDecimal(r.get("minDepositWei").getAsString()).movePointLeft(18).setScale(4, java.math.RoundingMode.UP).stripTrailingZeros().toPlainString() : null;
            boolean canCopy = ClientVersion.of(p).copyToClipboard();
            // 1.15+ copies straight to the clipboard; older clients get it put in the chat box to copy from.
            ClickEvent<?> click = canCopy ? ClickEvent.copyToClipboard(address) : ClickEvent.suggestCommand(address);
            Component addr = Theme.ACCENT.text(p, address).decoration(TextDecoration.BOLD, true)
                    .clickEvent(click)
                    .hoverEvent(HoverEvent.showText(Theme.TEXT.text(p, canCopy ? "Click to copy" : "Click, then copy it from the chat box")));
            p.sendMessage(Component.empty());
            Theme.send(p, Theme.TEXT.text(p, "Your personal deposit address ").append(Theme.MUTED.text(p, "(" + r.get("network").getAsString() + ")")));
            p.sendMessage(Component.text("  ").append(addr));
            p.sendMessage(Theme.MUTED.text(p, "  1 coin = ").append(Theme.GOLD.text(p, "$1"))
                    .append(Theme.MUTED.text(p, "  ·  min $" + String.format(java.util.Locale.US, "%.2f", minUsd) + (minEth != null ? " (about " + minEth + " ETH)" : ""))));
            if (priced) p.sendMessage(Theme.MUTED.text(p, "  ETH is $" + String.format(java.util.Locale.US, "%,.2f", r.get("usdPerEth").getAsDouble())
                    + " now. You get the dollar value of your ETH at the price when it confirms."));
            else p.sendMessage(Theme.MUTED.text(p, "  You get the dollar value of your ETH at the price when it confirms."));
            p.sendMessage(Theme.MUTED.text(p, "  Coins arrive after " + r.get("confirmations").getAsInt() + " confirmations (about 3 min)."));
            p.sendMessage(Theme.MUTED.text(p, "  " + r.get("note").getAsString()));
            p.sendMessage(Component.empty());
        }, err -> needTerms(p, err));
    }

    private void balance(Player p) {
        plugin.api().then(plugin.api().get(p, "/balance"),
                r -> Theme.send(p, Theme.TEXT.text(p, "Balance: ").append(Theme.GOLD.text(p, Fmt.coins(r.get("balance").getAsLong()) + " coins"))),
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void claim(Player p, String path, String what) {
        plugin.api().then(plugin.api().post(p, path, new JsonObject()), r -> {
            Theme.send(p, Theme.WIN.text(p, "Claimed " + Fmt.coins(r.get("amount").getAsLong()) + " coins").append(Theme.MUTED.text(p, " " + what + ".")));
            plugin.profiles().refresh(p);
        }, err -> Theme.send(p, Theme.LOSS.text(p, Character.toUpperCase(err.charAt(0)) + err.substring(1) + ".")));
    }

    private void rotate(Player p, String clientSeed) {
        JsonObject body = new JsonObject();
        if (clientSeed != null) body.addProperty("clientSeed", clientSeed);
        plugin.api().then(plugin.api().post(p, "/fair/rotate", body), r -> {
            Theme.send(p, Theme.TEXT.text(p, "Seeds rotated. Your old server seed is now public:"));
            p.sendMessage(Theme.MUTED.text(p, "  Old server seed: ").append(Theme.ACCENT.text(p, r.get("revealedServerSeed").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Its hash (shown before): ").append(Theme.ACCENT.text(p, r.get("revealedHash").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Old client seed: " + r.get("oldClientSeed").getAsString() + "  ·  bets made: " + r.get("betsMade").getAsLong()));
            p.sendMessage(Theme.MUTED.text(p, "  New server seed hash: ").append(Theme.ACCENT.text(p, r.get("newServerSeedHash").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  New client seed: ").append(Theme.ACCENT.text(p, r.get("newClientSeed").getAsString())));
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    public void fair(Player p) {
        plugin.api().then(plugin.api().get(p, "/fair"), r -> {
            Theme.send(p, Theme.TEXT.text(p, "Provably fair"));
            p.sendMessage(Theme.MUTED.text(p, "  Server seed hash: ").append(Theme.ACCENT.text(p, r.get("serverSeedHash").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Client seed: ").append(Theme.ACCENT.text(p, r.get("clientSeed").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Next bet number: ").append(Theme.ACCENT.text(p, String.valueOf(r.get("nonce").getAsLong()))));
            p.sendMessage(Theme.MUTED.text(p, "  Each result = HMAC-SHA256(server seed, client seed:bet number)."));
            p.sendMessage(Theme.MUTED.text(p, "  ").append(Theme.ACCENT.text(p, "/fair rotate [client seed]")).append(Theme.MUTED.text(p, " reveals your server seed so you can check past bets.")));
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void selfExclude(Player p, boolean confirmed) {
        if (!confirmed) {
            Theme.send(p, Theme.LOSS.text(p, "Self-exclusion permanently locks your casino account."));
            p.sendMessage(Theme.MUTED.text(p, "  You will never be able to bet or deposit again, and remaining coins are forfeited."));
            p.sendMessage(Theme.MUTED.text(p, "  To go ahead, type ").append(Theme.ACCENT.text(p, "/selfexclude confirm")));
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("reason", "self_exclude");
        plugin.api().then(plugin.api().post(p, "/lock", body),
                r -> Theme.send(p, Theme.MUTED.text(p, "Your account is now permanently locked from the casino. Take care.")),
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void needTerms(Player p, String err) {
        Theme.send(p, Theme.LOSS.text(p, err));
        if (err.contains("18+")) p.sendMessage(Theme.MUTED.text(p, "  Type ").append(Theme.ACCENT.text(p, "/terms")).append(Theme.MUTED.text(p, " to accept them.")));
    }
}
