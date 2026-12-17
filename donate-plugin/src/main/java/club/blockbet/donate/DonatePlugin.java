package club.blockbet.donate;

import java.net.InetAddress;
import java.net.URI;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * /donate: a player burns some of their paid coins with a one-use code from the donation bot on Telegram.
 * Everything that matters (the code, the amount, the player's paid coins) is checked by the backend; this
 * plugin only asks the player to confirm and passes the request on, as the player who typed the command.
 */
public final class DonatePlugin extends JavaPlugin {

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // Same backend and key as BlockBet itself, so there is one place to set them (setup.sh keeps it in step).
        Plugin blockbet = getServer().getPluginManager().getPlugin("BlockBet");
        if (blockbet == null) { getLogger().severe("BlockBet is not installed: /donate is off."); disable(); return; }
        FileConfiguration bc = blockbet.getConfig();
        String url = bc.getString("api-url", "http://127.0.0.1:3000");
        String key = bc.getString("plugin-key", "");
        if (!isLoopback(url)) {
            getLogger().severe("BlockBet's api-url (" + url + ") is not on this machine: /donate only talks to a backend on 127.0.0.1. /donate is off.");
            disable(); return;
        }
        if (key == null || key.isBlank() || key.equals("change-me"))
            getLogger().warning("BlockBet's plugin-key is not set: the backend will refuse /donate.");

        DonateCommand cmd = new DonateCommand(this, new Backend(url, key), getConfig().getString("telegram-bot", ""));
        PluginCommand pc = getCommand("donate");
        if (pc != null) { pc.setExecutor(cmd); pc.setTabCompleter(cmd); }
        getServer().getPluginManager().registerEvents(cmd, this);
    }

    private void disable() { getServer().getPluginManager().disablePlugin(this); }

    static boolean isLoopback(String url) {
        try {
            String host = URI.create(url).getHost();
            if (host == null) return false;
            if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
            if (!host.equals("localhost") && !host.matches("[0-9.]+|[0-9a-fA-F:]+")) return false;   // no DNS lookups of other names
            return InetAddress.getByName(host).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }
}
