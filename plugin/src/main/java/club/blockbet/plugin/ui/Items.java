package club.blockbet.plugin.ui;

import club.blockbet.plugin.Theme;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Menu items. Only materials that exist all the way back to 1.8 are used for anything a
 * player needs to read, so ViaBackwards/ViaRewind never swap in a substitute block.
 */
public final class Items {
    private Items() {}

    public static ItemStack of(Material m, Component name, List<Component> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (Component c : lore) l.add(c.decoration(TextDecoration.ITALIC, false));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    public static ItemStack glow(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        meta.setEnchantmentGlintOverride(true);
        it.setItemMeta(meta);
        return it;
    }

    public static ItemStack filler() {
        return of(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
    }

    public static ItemStack accentFiller() {
        return of(Material.BLUE_STAINED_GLASS_PANE, Component.text(" "), List.of());
    }

    public static ItemStack head(org.bukkit.OfflinePlayer owner, Component name, List<Component> lore) {
        ItemStack it = of(Material.PLAYER_HEAD, name, lore);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(owner);
        it.setItemMeta(meta);
        return it;
    }

    public static Component line(Player p, Theme t, String s) { return t.text(p, s); }

    /** Fill every empty slot with the dark filler, and the top and bottom rows with the accent. */
    public static void frame(org.bukkit.inventory.Inventory inv) {
        int size = inv.getSize();
        for (int i = 0; i < size; i++) {
            if (inv.getItem(i) != null) continue;
            boolean edge = i < 9 || i >= size - 9;
            inv.setItem(i, edge ? accentFiller() : filler());
        }
    }
}
