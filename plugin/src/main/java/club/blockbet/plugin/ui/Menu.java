package club.blockbet.plugin.ui;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

/** Base for every chest menu. Items in a menu can never be taken; clicks are routed here. */
public abstract class Menu implements InventoryHolder {
    protected final Player viewer;
    protected final Inventory inv;

    protected Menu(Player viewer, int rows, Component title) {
        this.viewer = viewer;
        this.inv = Bukkit.createInventory(this, rows * 9, title); // max 6 rows: works on every client
    }

    public abstract void click(int slot, ClickType type);

    public void onClose() {}

    public void open() { viewer.openInventory(inv); }

    public boolean isOpen() { return viewer.getOpenInventory().getTopInventory().getHolder() == this; }

    @Override public @NotNull Inventory getInventory() { return inv; }
}
