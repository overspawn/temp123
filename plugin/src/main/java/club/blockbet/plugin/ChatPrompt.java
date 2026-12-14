package club.blockbet.plugin;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** Ask a player to type one line in chat (e.g. a name to search). The line is not broadcast. */
public final class ChatPrompt implements Listener {
    private record Pending(Consumer<String> then, long expires) {}
    private final BlockBet plugin;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public ChatPrompt(BlockBet plugin) { this.plugin = plugin; }

    public void ask(Player p, String question, Consumer<String> then) {
        p.closeInventory();
        pending.put(p.getUniqueId(), new Pending(then, System.currentTimeMillis() + 30_000));
        Theme.send(p, Theme.TEXT.text(p, question).append(Theme.MUTED.text(p, "  (type it in chat, or 'cancel')")));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Pending pd = pending.remove(e.getPlayer().getUniqueId());
        if (pd == null || System.currentTimeMillis() > pd.expires()) return;
        e.setCancelled(true);
        String line = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        if (line.equalsIgnoreCase("cancel")) return;
        Bukkit.getScheduler().runTask(plugin, () -> { if (e.getPlayer().isOnline()) pd.then().accept(line); });
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) { pending.remove(e.getPlayer().getUniqueId()); }
}
