package club.blockbet.plugin;

import club.blockbet.plugin.game.CasinoMenu;
import club.blockbet.plugin.game.CoinflipMenu;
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
            case "deposit" -> deposit(p);
            case "balance" -> balance(p);
            case "fair" -> fair(p);
            case "terms" -> plugin.terms().reopen(p);
            case "selfexclude" -> selfExclude(p, args.length > 0 && args[0].equalsIgnoreCase("confirm"));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command cmd, @NotNull String a, String @NotNull [] args) {
        return cmd.getName().equalsIgnoreCase("selfexclude") && args.length == 1 ? List.of("confirm") : List.of();
    }

    /**
     * Games only open for players who can actually play: locked accounts are told so, and
     * players who haven't accepted the current terms get the popup instead of a menu.
     */
    private void gate(Player p, Runnable open) {
        plugin.api().then(plugin.api().get("/me", p.getUniqueId()), me -> {
            if (me.get("locked").getAsBoolean())
                Theme.send(p, Theme.MUTED.text(p, "This account is permanently locked from the casino."));
            else if (!me.get("attested").getAsBoolean()) plugin.terms().show(p, me.get("termsVersion").getAsString());
            else open.run();
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    public void deposit(Player p) {
        plugin.api().then(plugin.api().get("/deposit", p.getUniqueId()), r -> {
            String address = r.get("address").getAsString();
            String minEth = new BigDecimal(r.get("minDepositWei").getAsString()).movePointLeft(18).stripTrailingZeros().toPlainString();
            boolean canCopy = ClientVersion.of(p).copyToClipboard();
            // 1.15+ copies straight to the clipboard; older clients get it put in the chat box to copy from.
            ClickEvent<?> click = canCopy ? ClickEvent.copyToClipboard(address) : ClickEvent.suggestCommand(address);
            Component addr = Theme.ACCENT.text(p, address).decoration(TextDecoration.BOLD, true)
                    .clickEvent(click)
                    .hoverEvent(HoverEvent.showText(Theme.TEXT.text(p, canCopy ? "Click to copy" : "Click, then copy it from the chat box")));
            p.sendMessage(Component.empty());
            Theme.send(p, Theme.TEXT.text(p, "Your personal deposit address ").append(Theme.MUTED.text(p, "(" + r.get("network").getAsString() + ")")));
            p.sendMessage(Component.text("  ").append(addr));
            p.sendMessage(Theme.MUTED.text(p, "  1 ETH = ").append(Theme.GOLD.text(p, Fmt.coins(r.get("coinsPerEth").getAsLong()) + " coins"))
                    .append(Theme.MUTED.text(p, "  ·  min " + minEth + " ETH")));
            p.sendMessage(Theme.MUTED.text(p, "  Coins arrive after " + r.get("confirmations").getAsInt() + " confirmations (about 3 min)."));
            p.sendMessage(Theme.MUTED.text(p, "  " + r.get("note").getAsString()));
            p.sendMessage(Component.empty());
        }, err -> needTerms(p, err));
    }

    private void balance(Player p) {
        plugin.api().then(plugin.api().get("/balance", p.getUniqueId()),
                r -> Theme.send(p, Theme.TEXT.text(p, "Balance: ").append(Theme.GOLD.text(p, Fmt.coins(r.get("balance").getAsLong()) + " coins"))),
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void fair(Player p) {
        plugin.api().then(plugin.api().get("/fair", p.getUniqueId()), r -> {
            Theme.send(p, Theme.TEXT.text(p, "Provably fair"));
            p.sendMessage(Theme.MUTED.text(p, "  Server seed hash: ").append(Theme.ACCENT.text(p, r.get("serverSeedHash").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Client seed: ").append(Theme.ACCENT.text(p, r.get("clientSeed").getAsString())));
            p.sendMessage(Theme.MUTED.text(p, "  Next bet number: ").append(Theme.ACCENT.text(p, String.valueOf(r.get("nonce").getAsLong()))));
            p.sendMessage(Theme.MUTED.text(p, "  Each result = HMAC-SHA256(server seed, client seed:bet number)."));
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
        plugin.api().then(plugin.api().post("/lock", p.getUniqueId(), body),
                r -> Theme.send(p, Theme.MUTED.text(p, "Your account is now permanently locked from the casino. Take care.")),
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void needTerms(Player p, String err) {
        Theme.send(p, Theme.LOSS.text(p, err));
        if (err.contains("18+")) p.sendMessage(Theme.MUTED.text(p, "  Type ").append(Theme.ACCENT.text(p, "/terms")).append(Theme.MUTED.text(p, " to accept them.")));
    }
}
