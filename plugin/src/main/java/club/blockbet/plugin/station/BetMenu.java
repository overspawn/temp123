package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * The compact bet picker a station opens: optional choice (side, color), the wager row,
 * an optional cycling setting (auto cash-out, number of mines) and a confirm button.
 *   row 1:  [choices]
 *   row 2:  [ -100 -10 ½ wager x2 +10 +100 ]
 *   row 3:  setting        CONFIRM
 */
public final class BetMenu extends Menu {
    public record Option(String value, Material icon, Theme color, String label) {}
    public record Setting(String name, List<String> values, List<String> labels, int start) {}
    public interface Confirm { void run(Player p, String choice, String setting, long wager); }

    private static final int[] WAGER = {10, 11, 12, 13, 14, 15, 16};
    private static final int SETTING = 20, CONFIRM = 22, CLOSE = 26;
    private final List<Option> options;
    private final Setting setting;
    private final Confirm confirm;
    private final String verb;
    private final WagerControl wager;
    private String choice;
    private int settingIdx;
    private int[] optionSlots;
    private boolean stay;

    /** Keep the menu open after confirming, so the player can click again and again (plinko). */
    public BetMenu stayOpen() { stay = true; return this; }

    public BetMenu(BlockBet plugin, Player p, String title, List<Option> options, String preselect, Setting setting, String verb, Confirm confirm) {
        super(p, 3, Theme.ACCENT.text(p, title).decoration(TextDecoration.BOLD, true));
        this.options = options;
        this.setting = setting;
        this.confirm = confirm;
        this.verb = verb;
        this.wager = new WagerControl(plugin, p, WAGER).reopen(() -> { draw(); open(); });
        this.choice = preselect != null ? preselect : options.isEmpty() ? null : options.get(0).value();
        this.settingIdx = setting == null ? 0 : setting.start();
        optionSlots = switch (options.size()) { case 1 -> new int[]{4}; case 2 -> new int[]{3, 5}; case 3 -> new int[]{2, 4, 6}; case 4 -> new int[]{1, 3, 5, 7};
            case 5 -> new int[]{0, 2, 4, 6, 8}; case 6 -> new int[]{1, 2, 3, 5, 6, 7}; case 7 -> new int[]{1, 2, 3, 4, 5, 6, 7}; default -> new int[0]; };
        if (preselect != null) optionSlots = new int[0]; // the player already chose at the station
        inv.setItem(CLOSE, Items.of(Material.BARRIER, Theme.MUTED.text(p, "Cancel"), List.of()));
        draw();
        Items.frame(inv);
    }

    private void draw() {
        Player p = viewer;
        for (int i = 0; i < optionSlots.length; i++) {
            Option o = options.get(i);
            boolean sel = o.value().equals(choice);
            var it = Items.of(o.icon(), o.color().text(p, (sel ? "► " : "") + o.label()).decoration(TextDecoration.BOLD, true),
                    List.of(sel ? Theme.WIN.text(p, "Selected") : Theme.MUTED.text(p, "Click to pick")));
            inv.setItem(optionSlots[i], sel ? Items.glow(it) : it);
        }
        wager.draw(inv, null);
        if (setting != null)
            inv.setItem(SETTING, Items.of(Material.CLOCK, Theme.ACCENT.text(p, setting.name() + ": " + setting.labels().get(settingIdx)).decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(p, "Click to change"))));
        String what = choice == null ? "" : " on " + options.stream().filter(o -> o.value().equals(choice)).findFirst().map(Option::label).orElse(choice);
        inv.setItem(CONFIRM, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(p, verb).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, Fmt.coins(wager.wager()) + " coins" + what)))));
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == CLOSE) { viewer.closeInventory(); return; }
        if (wager.click(slot, type)) { draw(); return; }
        for (int i = 0; i < optionSlots.length; i++) if (slot == optionSlots[i]) { choice = options.get(i).value(); ping(); draw(); return; }
        if (slot == SETTING && setting != null) { settingIdx = (settingIdx + 1) % setting.values().size(); ping(); draw(); return; }
        if (slot == CONFIRM) {
            if (stay) viewer.playSound(viewer.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.4f, 1.6f);
            else viewer.closeInventory();
            confirm.run(viewer, choice, setting == null ? null : setting.values().get(settingIdx), wager.wager());
        }
    }

    private void ping() { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f); }

    /** A plain yes/no menu (take a coinflip challenge, cancel your own). */
    public static Menu confirm(Player p, String title, Component question, String yes, Runnable onYes) {
        return new Menu(p, 3, Theme.ACCENT.text(p, title).decoration(TextDecoration.BOLD, true)) {
            {
                inv.setItem(11, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(p, yes).decoration(TextDecoration.BOLD, true), List.of(question))));
                inv.setItem(15, Items.of(Material.BARRIER, Theme.MUTED.text(p, "Cancel"), List.of()));
                Items.frame(inv);
            }
            @Override public void click(int slot, ClickType type) {
                if (slot == 11) { viewer.closeInventory(); onYes.run(); }
                else if (slot == 15) viewer.closeInventory();
            }
        };
    }
}
