package club.blockbet.plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;

/**
 * BlockBet colors. Clients 1.16+ get exact hex; older clients get a hand-picked colour from
 * Minecraft's 16 classic colours (not ViaVersion's automatic nearest match).
 */
public enum Theme {
    ACCENT(0x4F7CFF, NamedTextColor.AQUA),   // electric blue: buttons, highlights, brand
    TEXT(0xF1F5F9, NamedTextColor.WHITE),
    MUTED(0x8B95B5, NamedTextColor.GRAY),
    WIN(0x22D37A, NamedTextColor.GREEN),
    LOSS(0xFF4D5E, NamedTextColor.RED),
    GOLD(0xF7B500, NamedTextColor.GOLD);     // top 3, huge wins

    private final TextColor hex;
    private final NamedTextColor legacy;

    Theme(int rgb, NamedTextColor legacy) { this.hex = TextColor.color(rgb); this.legacy = legacy; }

    public TextColor color(Player viewer) {
        return viewer != null && !ClientVersion.of(viewer).hexColors() ? legacy : hex;
    }

    public Component text(Player viewer, String s) {
        return Component.text(s, color(viewer)).decoration(TextDecoration.ITALIC, false);
    }

    /** "BlockBet »" chat prefix. */
    public static Component prefix(Player viewer) {
        return Component.text()
                .append(Component.text("Block", TEXT.color(viewer), TextDecoration.BOLD))
                .append(Component.text("Bet", ACCENT.color(viewer), TextDecoration.BOLD))
                .append(Component.text(" » ", MUTED.color(viewer)))
                .build();
    }

    public static void send(Player p, Component body) { p.sendMessage(prefix(p).append(body)); }
}
