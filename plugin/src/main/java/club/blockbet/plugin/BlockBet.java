package club.blockbet.plugin;

import club.blockbet.plugin.game.BigWins;
import club.blockbet.plugin.game.JackpotWatcher;
import club.blockbet.plugin.station.StationCommand;
import club.blockbet.plugin.station.Stations;
import club.blockbet.plugin.ui.MenuListener;
import java.util.List;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class BlockBet extends JavaPlugin implements Listener {
    private Api api;
    private TermsFlow terms;
    private Commands commands;
    private BigWins bigWins;
    private Profiles profiles;
    private Nametags nametags;
    private Session session;
    private WorldAccess worldAccess;
    private ChatPrompt chatPrompt;
    private JackpotWatcher jackpotWatcher;
    private Stations stations;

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
        profiles = new Profiles(this);
        nametags = new Nametags();
        session = new Session(this);
        worldAccess = new WorldAccess(this);
        chatPrompt = new ChatPrompt(this);
        jackpotWatcher = new JackpotWatcher(this);

        var pm = getServer().getPluginManager();
        pm.registerEvents(new MenuListener(), this);
        pm.registerEvents(this, this);
        pm.registerEvents(worldAccess, this);
        pm.registerEvents(chatPrompt, this);
        for (String name : List.of("casino", "coinflip", "crash", "mines", "roulette", "jackpot", "plinko", "blackjack", "dice", "limbo", "slots", "keno", "crates", "race", "ref", "leaderboard", "rewards",
                "daily", "rakeback", "settings", "deposit", "balance", "tip", "fair", "terms", "selfexclude", "livebj", "dealer")) {
            PluginCommand c = getCommand(name);
            if (c != null) { c.setExecutor(commands); c.setTabCompleter(commands); }
        }
        AdminCommand admin = new AdminCommand(this);
        PluginCommand ac = getCommand("bbadmin");
        if (ac != null) { ac.setExecutor(admin); ac.setTabCompleter(admin); }
        stations = new Stations(this);
        pm.registerEvents(stations, this);
        mapRepair = new club.blockbet.plugin.station.MapRepair(this);
        pm.registerEvents(mapRepair, this);
        pm.registerEvents(new Lobby(this), this);
        rooms = new VipRooms(this);
        pm.registerEvents(rooms, this);
        PluginCommand rc = getCommand("bbroom");
        if (rc != null) { rc.setExecutor(rooms); rc.setTabCompleter(rooms); }
        pm.registerEvents(new Rain(this), this);
        StationCommand sc = new StationCommand(this);
        PluginCommand stc = getCommand("bbstation");
        if (stc != null) { stc.setExecutor(sc); stc.setTabCompleter(sc); }
        if (!pm.isPluginEnabled("ViaVersion"))
            getLogger().info("ViaVersion not found: all players are treated as modern clients.");
        for (Player p : getServer().getOnlinePlayers()) profiles.refresh(p); // after /reload
        getLogger().info("BlockBet enabled. Backend: " + getConfig().getString("api-url"));
    }

    @Override
    public void onDisable() {
        if (stations != null) stations.shutdown();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // Staff (admins) start every visit with their staff coins; the backend ignores this for everyone else.
        api.then(api.post(p, "/staff/join", new com.google.gson.JsonObject()), r -> {
            if (r.has("staff") && r.get("staff").getAsBoolean() && r.has("balance") && p.isOnline())
                Theme.send(p, Theme.MUTED.text(p, "Staff account: reset to " + Fmt.coins(r.get("balance").getAsLong()) + " staff coins (not real money)."));
            profiles.refresh(p, me -> worldAccess.checkCurrent(p));
        }, err -> profiles.refresh(p, me -> worldAccess.checkCurrent(p)));
        // Short delay so the client has finished loading before a popup appears.
        getServer().getScheduler().runTaskLater(this, () -> { if (p.isOnline()) terms.check(p); }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        session.end(e.getPlayer());
        profiles.forget(e.getPlayer());
        nametags.clear(e.getPlayer());
    }

    /** Every finished bet goes through here: play-time reminder, huge-win broadcast, name tag refresh. */
    public void afterBet(Player p, String game, long wager, long payout) {
        session.record(p, wager, payout);
        bigWins.maybeAnnounce(p, game, payout - wager);
        if (p.isOnline()) profiles.refresh(p);
    }

    private VipRooms rooms;
    public VipRooms rooms() { return rooms; }

    public Api api() { return api; }
    public TermsFlow terms() { return terms; }
    public Commands commands() { return commands; }
    public BigWins bigWins() { return bigWins; }
    public Profiles profiles() { return profiles; }
    public Nametags nametags() { return nametags; }
    public Session session() { return session; }
    public WorldAccess worldAccess() { return worldAccess; }
    public ChatPrompt chatPrompt() { return chatPrompt; }
    public JackpotWatcher jackpotWatcher() { return jackpotWatcher; }
    public Stations stations() { return stations; }
    private club.blockbet.plugin.station.MapRepair mapRepair;
    public club.blockbet.plugin.station.MapRepair mapRepair() { return mapRepair; }
}
