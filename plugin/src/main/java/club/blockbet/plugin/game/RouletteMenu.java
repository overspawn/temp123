package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Roulette (European, single zero). The backend settles the spin first; the wheel strip
 * then scrolls in real wheel order and always stops on the real number.
 *
 *   row 1   balance            ▼
 *   row 2   [ wheel strip, 9 numbers, centre = result ]
 *   row 4   [   RED 2x      GREEN 36x      BLACK 2x   ]
 *   row 5   [ wager row ]
 *   row 6   back            SPIN            history
 */
public final class RouletteMenu extends Menu {
    static final int[] WHEEL = {0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10, 5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26};
    private static final java.util.Set<Integer> RED = java.util.Set.of(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36);
    private static final int BALANCE = 0, POINTER = 4, RED_BTN = 29, GREEN_BTN = 31, BLACK_BTN = 33, SPIN = 49, HISTORY = 53, BACK = 45;
    private static final Map<UUID, List<Integer>> HISTORY_BY_PLAYER = new ConcurrentHashMap<>();

    private final BlockBet plugin;
    private final WagerControl wager;
    private String pick = "red";
    private int center = 0; // index into WHEEL shown at the centre
    private boolean spinning;

    public RouletteMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Roulette").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  pick a block").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{37, 38, 39, 40, 41, 42, 43}).reopen(() -> { drawControls(); open(); });
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        inv.setItem(POINTER, Items.of(Material.HOPPER, Theme.GOLD.text(p, "▼"), List.of()));
        drawStrip();
        drawControls();
        Items.frame(inv);
        balance();
    }

    static String label(String c) { return c.equals("green") ? "Emerald (green)" : c.equals("red") ? "Redstone (red)" : "Coal (black)"; }

    static String colorOf(int n) { return n == 0 ? "green" : RED.contains(n) ? "red" : "black"; }

    private ItemStack number(int n, boolean landed) {
        String c = colorOf(n);
        Material m = c.equals("green") ? Material.EMERALD_BLOCK : c.equals("red") ? Material.REDSTONE_BLOCK : Material.COAL_BLOCK;
        Theme t = c.equals("green") ? Theme.WIN : c.equals("red") ? Theme.LOSS : Theme.TEXT;
        ItemStack it = Items.of(m, t.text(viewer, String.valueOf(n)).decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, label(c))));
        it.setAmount(Math.max(1, n));
        return landed ? Items.glow(it) : it;
    }

    private void drawStrip() {
        for (int i = 0; i < 9; i++) inv.setItem(9 + i, number(WHEEL[Math.floorMod(center - 4 + i, 37)], false));
    }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    private ItemStack choice(String color, Material m, Theme t, String label) {
        boolean sel = pick.equals(color);
        ItemStack it = Items.of(m, t.text(viewer, (sel ? "► " : "") + label).decoration(TextDecoration.BOLD, true),
                List.of(sel ? Theme.WIN.text(viewer, "Selected") : Theme.MUTED.text(viewer, "Click to bet on " + label(color))));
        return sel ? Items.glow(it) : it;
    }

    private void drawControls() {
        inv.setItem(RED_BTN, choice("red", Material.REDSTONE_BLOCK, Theme.LOSS, "Redstone  2x"));
        inv.setItem(GREEN_BTN, choice("green", Material.EMERALD_BLOCK, Theme.WIN, "Emerald  36x"));
        inv.setItem(BLACK_BTN, choice("black", Material.COAL_BLOCK, Theme.TEXT, "Coal  2x"));
        wager.draw(inv, null);
        inv.setItem(SPIN, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, spinning ? "Spinning..." : "SPIN").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " on " + label(pick))))));
        List<Component> lore = new ArrayList<>();
        for (int n : HISTORY_BY_PLAYER.getOrDefault(viewer.getUniqueId(), List.of())) {
            String c = colorOf(n);
            lore.add((c.equals("green") ? Theme.WIN : c.equals("red") ? Theme.LOSS : Theme.TEXT).text(viewer, n + " " + label(c)));
        }
        if (lore.isEmpty()) lore.add(Theme.MUTED.text(viewer, "No spins yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last results"), lore));
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { if (!spinning) new CasinoMenu(plugin, viewer).open(); return; }
        if (spinning) return;
        if (wager.click(slot, type)) { drawControls(); return; }
        switch (slot) {
            case RED_BTN -> pick = "red";
            case GREEN_BTN -> pick = "green";
            case BLACK_BTN -> pick = "black";
            case SPIN -> { spin(); return; }
            default -> { return; }
        }
        viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
        drawControls();
    }

    private void spin() {
        spinning = true;
        drawControls();
        JsonObject b = new JsonObject();
        b.addProperty("color", pick);
        b.addProperty("wager", wager.wager());
        final String picked = pick;
        final long bet = wager.wager();
        plugin.api().then(plugin.api().post(viewer, "/bet/roulette", b), r -> {
            int result = r.get("number").getAsInt();
            int target = 0;
            for (int i = 0; i < 37; i++) if (WHEEL[i] == result) target = i;
            int steps = 37 + Math.floorMod(target - center, 37);
            animate(0, steps, r, picked, bet);
        }, err -> { spinning = false; drawControls(); Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
    }

    private void animate(int step, int steps, JsonObject r, String picked, long bet) {
        if (step < steps) {
            center = Math.floorMod(center + 1, 37);
            if (isOpen()) { drawStrip(); viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35f, 1.6f); }
            double f = (double) step / steps;
            long delay = 1 + Math.round(5 * f * f * f);
            Bukkit.getScheduler().runTaskLater(plugin, () -> animate(step + 1, steps, r, picked, bet), delay);
            return;
        }
        spinning = false;
        int n = r.get("number").getAsInt();
        long payout = r.get("payout").getAsLong();
        List<Integer> h = HISTORY_BY_PLAYER.computeIfAbsent(viewer.getUniqueId(), k -> new ArrayList<>());
        h.add(0, n);
        if (h.size() > 8) h.remove(h.size() - 1);
        if (isOpen()) { drawStrip(); inv.setItem(13, number(n, true)); drawControls(); balance(); }
        boolean won = payout > 0;
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, won ? 1.2f : 0.7f);
        Component res = won ? Theme.WIN.text(viewer, "You won " + Fmt.coins(payout) + " coins!") : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(bet) + " coins.");
        Theme.send(viewer, Theme.MUTED.text(viewer, "Roulette: " + n + " " + label(colorOf(n)) + ". ").append(res));
        plugin.afterBet(viewer, "Roulette", bet, payout);
    }
}
