package club.blockbet.plugin;

import club.blockbet.plugin.game.BigWins;
import club.blockbet.plugin.ui.MenuListener;
import java.util.List;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class BlockBet extends JavaPlugin implements Listener {
    private Api api;
    private TermsFlow terms;
    private Commands commands;
    private BigWins bigWins;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        String key = getConfig().getString("plugin-key", "");
        if (key.isBlank() || key.equals("change-me"))
            getLogger().warning("Set plugin-key in plugins/BlockBet/config.yml to the PLUGIN_KEY from the backend's .env");
        api = new Api(this, getConfig().getString("api-url", "http://localhost:3000"), key);
        terms = new TermsFlow(this);
        commands = new Commands(this);
        bigWins = new BigWins(this);

        getServer().getPluginManager().registerEvents(new MenuListener(), this);
        getServer().getPluginManager().registerEvents(this, this);
        for (String name : List.of("casino", "coinflip", "deposit", "balance", "fair", "terms", "selfexclude")) {
            PluginCommand c = getCommand(name);
            if (c != null) { c.setExecutor(commands); c.setTabCompleter(commands); }
        }
        if (!getServer().getPluginManager().isPluginEnabled("ViaVersion"))
            getLogger().info("ViaVersion not found: all players are treated as modern clients.");
        getLogger().info("BlockBet enabled. Backend: " + getConfig().getString("api-url"));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        // Short delay so the client has finished loading before a popup appears.
        getServer().getScheduler().runTaskLater(this, () -> { if (e.getPlayer().isOnline()) terms.check(e.getPlayer()); }, 40L);
    }

    public Api api() { return api; }
    public TermsFlow terms() { return terms; }
    public Commands commands() { return commands; }
    public BigWins bigWins() { return bigWins; }
}
