package club.blockbet.plugin;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * The casino is a lobby, not a survival world. Players can't break or place blocks, take damage,
 * get hungry, pick up or drop items, open the map's chests or move its decorations. OPs in creative
 * mode can still build (to decorate). Everyone else gets locked shortcut items in their hotbar.
 * Players spawn on the path outside the casino, and anyone who falls off the island goes back there.
 *
 * config.yml:  lobby: { enabled: true, spawn-on-join: true, void-y: 0 }
 */
public final class Lobby implements Listener {
    private final BlockBet plugin;
    private final NamespacedKey key;

    /** Hotbar slot -> item, command on right-click, command on shift + right-click. */
    private record Shortcut(int slot, Material item, String name, NamedTextColor colour, String cmd, String shiftCmd, String hint) {}
    private static final List<Shortcut> HOTBAR = List.of(
            new Shortcut(4, Material.EMERALD, "Casino", NamedTextColor.GREEN, "casino", "casino", "Right-click: every game"),
            new Shortcut(2, Material.GOLD_INGOT, "Balance", NamedTextColor.GOLD, "balance", "deposit", "Right-click: balance  ·  Shift + right-click: deposit"),
            new Shortcut(6, Material.BOOK, "Leaderboards", NamedTextColor.AQUA, "leaderboard", "leaderboard", "Right-click: top players"),
            new Shortcut(0, Material.NETHER_STAR, "Rewards", NamedTextColor.LIGHT_PURPLE, "rewards", "settings", "Right-click: rewards & VIP  ·  Shift + right-click: settings"));

    public Lobby(BlockBet plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "hotbar");
    }

    private boolean on() { return plugin.getConfig().getBoolean("lobby.enabled", true); }

    /** OPs (or anyone with blockbet.build) in creative mode may change the world. */
    public static boolean builder(Player p) { return p.getGameMode() == GameMode.CREATIVE && p.hasPermission("blockbet.build"); }
    private boolean locked(Player p) { return on() && !builder(p); }

    // ------------------------------------------------------------ hotbar
    private ItemStack item(Shortcut s) {
        ItemStack it = new ItemStack(s.item());
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(s.name(), s.colour()).decoration(TextDecoration.BOLD, true).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text(s.hint(), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(key, PersistentDataType.STRING, s.name());
        if (s.slot() == CASINO_SLOT) m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private Shortcut shortcut(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String n = it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (n == null) return null;
        for (Shortcut s : HOTBAR) if (s.name().equals(n)) return s;
        return null;
    }

    private static final int CASINO_SLOT = 4;

    /** Players who can't build carry only the shortcuts. Builders keep their items and just get the casino item in the middle slot if it's free. */
    public void giveHotbar(Player p) {
        if (!on()) return;
        if (!locked(p)) {
            ItemStack mid = p.getInventory().getItem(CASINO_SLOT);
            if (mid == null || mid.getType().isAir()) p.getInventory().setItem(CASINO_SLOT, item(HOTBAR.get(0)));
            return;
        }
        p.getInventory().clear();
        for (Shortcut s : HOTBAR) p.getInventory().setItem(s.slot(), item(s));
        p.getInventory().setHeldItemSlot(CASINO_SLOT);
    }

    private void refill(Player p) {
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        p.setFireTicks(0);
    }

    private Location spawn(Player p) { return p.getWorld().getSpawnLocation().add(0.5, 0, 0.5); }

    @EventHandler(priority = EventPriority.LOW)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!on()) return;
        refill(p);
        if (plugin.getConfig().getBoolean("lobby.spawn-on-join", true) && !builder(p)) {
            Location s = Bukkit.getWorlds().get(0).getSpawnLocation().add(0.5, 0, 0.5);
            p.teleport(s);
        }
        giveHotbar(p);
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        if (!on()) return;
        e.setRespawnLocation(spawn(e.getPlayer()));
        Bukkit.getScheduler().runTask(plugin, () -> giveHotbar(e.getPlayer()));
    }

    @EventHandler public void onWorld(PlayerChangedWorldEvent e) { giveHotbar(e.getPlayer()); }

    @EventHandler public void onMode(PlayerGameModeChangeEvent e) {
        Player p = e.getPlayer();
        if (e.getNewGameMode() != GameMode.CREATIVE) Bukkit.getScheduler().runTask(plugin, () -> giveHotbar(p));
        else if (p.hasPermission("blockbet.build")) Bukkit.getScheduler().runTask(plugin, () -> p.getInventory().clear());
    }

    /** Right-click a shortcut item. Runs before station clicks so a shortcut never bets by accident. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Shortcut s = shortcut(e.getItem());
            if (s != null && (e.getClickedBlock() == null || plugin.stations().stationAt(e.getClickedBlock()) == null)) {
                e.setCancelled(true);
                p.performCommand(p.isSneaking() ? s.shiftCmd() : s.cmd());
                return;
            }
        }
        if (!locked(p)) return;
        if (e.getAction() == Action.PHYSICAL) { e.setCancelled(true); return; }   // farmland, pressure plates
        Block b = e.getClickedBlock();
        if (b != null && e.getAction() == Action.RIGHT_CLICK_BLOCK && plugin.stations().stationAt(b) == null) {
            BlockState st = b.getState(false);
            String n = b.getType().name();
            // the map's chests, furnaces, item holders and redstone are decoration
            if (st instanceof Container || n.endsWith("ANVIL") || n.equals("ENCHANTING_TABLE") || n.equals("CRAFTING_TABLE")
                    || n.endsWith("_BUTTON") || n.equals("LEVER") || n.equals("REPEATER") || n.equals("COMPARATOR")
                    || n.equals("NOTE_BLOCK") || n.equals("JUKEBOX") || n.equals("FLOWER_POT") || n.startsWith("POTTED_")
                    || n.endsWith("_TRAPDOOR") || n.endsWith("_FENCE_GATE") || n.endsWith("_BED") || n.equals("BEACON")
                    || n.equals("CAKE") || n.endsWith("_SIGN") || n.equals("DAYLIGHT_DETECTOR") || n.equals("RESPAWN_ANCHOR"))
                e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true) public void onBucket(PlayerBucketEmptyEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBucket(PlayerBucketFillEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!on()) return;
        if (e.getEntity() instanceof Player) { e.setCancelled(true); return; }
        // players (except builders) can't hit the map's armor stands, item frames, paintings or animals
        if (e instanceof EntityDamageByEntityEvent d && d.getDamager() instanceof Player p && !builder(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingBreakByEntityEvent e) { if (e.getRemover() instanceof Player p && locked(p)) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEntityUse(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if (!locked(e.getPlayer()) || en.getScoreboardTags().contains("blockbet-screen")) return;
        if (en instanceof org.bukkit.entity.ItemFrame || en instanceof org.bukkit.entity.ArmorStand) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true) public void onStand(PlayerArmorStandManipulateEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) { if (on() && e.getFoodLevel() < e.getEntity().getFoodLevel()) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) { if (e.getEntity() instanceof Player p && locked(p)) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) { if (locked(e.getPlayer())) e.setCancelled(true); }

    /** Shortcut items stay where they are (our chest menus handle their own clicks). */
    @EventHandler(priority = EventPriority.LOW)
    public void onInvClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !locked(p)) return;
        if (e.getInventory().getHolder() instanceof club.blockbet.plugin.ui.Menu) {
            if (e.getClickedInventory() == p.getInventory() || e.getClick().isKeyboardClick()) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && locked(p) && !(e.getInventory().getHolder() instanceof club.blockbet.plugin.ui.Menu)) e.setCancelled(true);
    }

    /** The island floats over the void: anyone who falls off goes back to spawn. */
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!on() || e.getTo().getY() >= plugin.getConfig().getDouble("lobby.void-y", -64)) return;
        Player p = e.getPlayer();
        p.setFallDistance(0);
        p.teleport(spawn(p));
    }
}
