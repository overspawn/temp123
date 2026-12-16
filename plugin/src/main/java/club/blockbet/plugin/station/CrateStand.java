package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.game.CratesMenu;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Lidded;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Crate stand: four chests (wooden, iron, gold, diamond crate) on a quartz counter, and a battle
 * board behind them listing open player battles and the last results. Clicking a chest opens the
 * crate menu on that crate; every item the player opens pops out of the chest for everyone to see.
 *
 * Origin y = the floor players stand on (the counter is one block high).
 *   z=0: counter, chests on top at x -3, -1, 1, 3     z=2: battle board 5 x 2 maps     z=3: wall
 */
public final class CrateStand extends Station {
    private static final int[] CHEST_X = {-3, -1, 1, 3};
    private static final Material[] BASE = {Material.DARK_OAK_PLANKS, Material.IRON_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK};
    private static final String[] NAMES = {"Wooden crate", "Iron crate", "Gold crate", "Diamond crate"};
    private static final NamedTextColor[] COL = {NamedTextColor.GOLD, NamedTextColor.WHITE, NamedTextColor.YELLOW, NamedTextColor.AQUA};
    private static final long[] PRICE = {100, 500, 2500, 10000};
    private final Holo[] holos = new Holo[4];
    private final Screen screen;
    private JsonObject state;
    private long lastDraw;

    public CrateStand(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "crates", origin, facing);
        screen = new Screen(this, -2, 3, 2, 5, 2);
        for (int i = 0; i < 4; i++) holos[i] = new Holo(loc(CHEST_X[i] + 0.5, 2.6, 0.5));
    }

    @Override protected void layout() {
        for (int x = -4; x <= 4; x++) {
            boolean crate = x % 2 != 0;
            set(x, 0, 0, crate ? BASE[(x + 3) / 2] : Material.QUARTZ_PILLAR);
            if (!crate) set(x, 1, 0, Material.QUARTZ_SLAB);
        }
        for (int i = 0; i < 4; i++) {
            org.bukkit.block.data.type.Chest chest = (org.bukkit.block.data.type.Chest) Material.CHEST.createBlockData();
            chest.setFacing(front()); chest.setType(org.bukkit.block.data.type.Chest.Type.SINGLE);
            set(CHEST_X[i], 1, 0, chest);
        }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int y = 0; y <= 3; y++) { set(-3, y, 3, Material.QUARTZ_PILLAR); set(3, y, 3, Material.QUARTZ_PILLAR); }
        for (int x = -3; x <= 3; x++) { set(x, 4, 3, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.GOLD_BLOCK); for (int y = 0; y <= 1; y++) set(x, y, 3, x == -3 || x == 3 ? Material.QUARTZ_PILLAR : Material.QUARTZ_BLOCK); }
        set(-3, 5, 3, Material.SEA_LANTERN); set(3, 5, 3, Material.SEA_LANTERN);
    }

    private int crateAt(Block b) {
        for (int i = 0; i < 4; i++) if (at(CHEST_X[i], 1, 0).equals(b) || at(CHEST_X[i], 0, 0).equals(b)) return i;
        return 0;
    }

    @Override public void click(Player p, Block b, boolean left) {
        int i = crateAt(b);
        new club.blockbet.plugin.game.CasePage(plugin, p, i).onPrize(prize -> pop(p, i, prize)).open();
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.6f, 1.1f);
    }

    /** The chest opens and the item floats up out of it with its name and value, then the lid closes. */
    private void pop(Player p, int i, JsonObject prize) {
        Block chest = at(CHEST_X[i], 1, 0);
        if (chest.getState() instanceof Lidded l) l.open();
        Material m = Material.matchMaterial(prize.get("key").getAsString());
        double mult = prize.get("multiplier").getAsDouble();
        Location top = loc(CHEST_X[i] + 0.5, 1.9, 0.5);
        Item item = world.dropItem(top, new ItemStack(m == null ? Material.PAPER : m), it -> {
            it.setPickupDelay(Integer.MAX_VALUE); it.setGravity(false); it.setVelocity(new org.bukkit.util.Vector(0, 0.03, 0));
            it.setPersistent(false); it.setInvulnerable(true); it.addScoreboardTag("blockbet-holo");
            it.customName(Component.text(p.getName() + ": ", NamedTextColor.GRAY).append(Component.text(prize.get("name").getAsString(),
                    mult >= 10 ? NamedTextColor.GOLD : mult >= 2 ? NamedTextColor.AQUA : mult >= 1 ? NamedTextColor.GREEN : NamedTextColor.WHITE).decoration(TextDecoration.BOLD, true))
                    .append(Component.text("  " + Fmt.coins(prize.get("value").getAsLong()), NamedTextColor.YELLOW)));
            it.setCustomNameVisible(true);
        });
        if (mult >= 2) world.spawnParticle(Particle.FIREWORK, top, mult >= 10 ? 40 : 12, 0.3, 0.3, 0.3, 0.05);
        else world.spawnParticle(Particle.HAPPY_VILLAGER, top, 6, 0.3, 0.2, 0.3, 0);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            item.remove();
            if (chest.getState() instanceof Lidded l) l.close();
        }, 50L);
    }

    @Override public void tick(long now) {
        screen.ensure();
        for (int i = 0; i < 4; i++) holos[i].set(List.of(
                Component.text(NAMES[i], COL[i]).decoration(TextDecoration.BOLD, true),
                Component.text(Fmt.coins(PRICE[i]) + " coins  ·  click to open", NamedTextColor.GRAY)));
        poll(now, 3000, "/crates/battles", r -> state = r);
        if (now - lastDraw > 1000) draw(now);
    }

    private void draw(long now) {
        lastDraw = now;
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 30, Screen.NAVY);
        s.text("CRATE BATTLES", 10, 7, 2, Screen.GOLD);
        String hint = "/crates  >  Player battles";
        s.text(hint, s.width - 10 - Screen.textWidth(hint, 1), 12, 1, Screen.MUTED);
        s.text("OPEN, JOIN ONE", 10, 40, 1, Screen.MUTED);
        s.text("LAST RESULTS", 330, 40, 1, Screen.MUTED);
        if (state == null) { s.show(); return; }
        JsonArray open = state.getAsJsonArray("open"), recent = state.getAsJsonArray("recent");
        int y = 54;
        for (JsonElement e : open) {
            if (y > 230) break;
            JsonObject b = e.getAsJsonObject();
            int n = b.getAsJsonArray("players").size(), seats = b.get("seats").getAsInt();
            s.fill(8, y, 304, 30, Screen.PANEL);
            s.text("#" + b.get("id").getAsLong() + " " + b.get("creator").getAsString(), 14, y + 4, 1, Screen.WHITE);
            s.text(b.get("rounds").getAsInt() + "x " + label(b.get("crate").getAsString()) + "   " + n + "/" + seats + " seats", 14, y + 17, 1, Screen.MUTED);
            String cost = Fmt.coins(b.get("cost").getAsLong());
            s.text(cost, 304 - Screen.textWidth(cost, 2), y + 8, 2, Screen.GOLD);
            y += 36;
        }
        if (open.isEmpty()) s.text("None open. Start one!", 14, 60, 1, Screen.WHITE);
        y = 54;
        for (JsonElement e : recent) {
            if (y > 230) break;
            JsonObject b = e.getAsJsonObject(), res = b.getAsJsonObject("result");
            int w = res.getAsJsonArray("winners").get(0).getAsInt();
            String winner = b.getAsJsonArray("players").get(w).getAsJsonObject().get("name").getAsString();
            s.fill(328, y, 304, 30, Screen.NAVY);
            s.text(winner + " won", 334, y + 4, 1, Screen.GREEN);
            s.text(b.get("seats").getAsInt() + " seats, " + b.get("rounds").getAsInt() + "x " + label(b.get("crate").getAsString()), 334, y + 17, 1, Screen.MUTED);
            String pot = Fmt.coins(res.get("pot").getAsLong());
            s.text(pot, 624 - Screen.textWidth(pot, 2), y + 8, 2, Screen.GOLD);
            y += 36;
        }
        s.show();
    }

    private static String label(String key) { return switch (key) { case "wood" -> "Wooden"; case "iron" -> "Iron"; case "gold" -> "Gold"; default -> "Diamond"; }; }

    @Override public void removeHolos() { screen.remove(); for (Holo h : holos) h.remove(); }
}
