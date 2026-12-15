package club.blockbet.plugin;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * What the player's game client can display. Players join on anything from 1.8.9 to 26.4
 * through ViaVersion/ViaBackwards/ViaRewind, so every screen asks this before choosing
 * how to draw itself.
 */
public record ClientVersion(boolean dialogs, boolean hexColors, boolean copyToClipboard, boolean textDisplays, String name) {

    private static final ClientVersion MODERN = new ClientVersion(true, true, true, true, "native");

    public static ClientVersion of(Player player) {
        if (!Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) return MODERN;
        return ViaHook.versionOf(player);
    }

    /** Kept in its own class so the plugin still loads when ViaVersion is not installed. */
    private static final class ViaHook {
        static ClientVersion versionOf(Player player) {
            ProtocolVersion v = Via.getAPI().getPlayerProtocolVersion(player.getUniqueId());
            if (v == null || !v.isKnown()) return MODERN;
            return new ClientVersion(
                    v.newerThanOrEqualTo(ProtocolVersion.v1_21_6),
                    v.newerThanOrEqualTo(ProtocolVersion.v1_16),
                    v.newerThanOrEqualTo(ProtocolVersion.v1_15),
                    v.newerThanOrEqualTo(ProtocolVersion.v1_19_4),
                    v.getName());
        }
    }
}
