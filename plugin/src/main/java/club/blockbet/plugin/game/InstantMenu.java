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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * Shared layout for one-click games against the house (dice, limbo, slots):
 *   row 1  balance                       PLAY (slot 4)                 last results (slot 8)
 *   rows 2-5  the game's own controls and display (game slots 9-44)
 *   row 6  back  [ wager row ]
 */
public abstract class InstantMenu extends Menu {
    protected static final int BALANCE = 0, PLAY = 4, HISTORY = 8, BACK = 45;
    protected final BlockBet plugin;
    protected final WagerControl wager;
    protected boolean busy;
    private final List<String> history = new ArrayList<>();
    private final String game;

    protected InstantMenu(BlockBet plugin, Player p, String game, String tagline) {
        super(p, 6, Theme.ACCENT.text(p, game).decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  " + tagline).decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.game = game;
        this.wager = new WagerControl(plugin, p, new int[]{46, 47, 48, 49, 50, 51, 52}).reopen(() -> { redraw(); open(); });
    }

    /** Draw everything; subclasses draw their own part in drawGame(). */
    protected final void redraw() {
        inv.clear();
        Items.frame(inv);
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        wager.draw(inv, null);
        List<Component> lore = new ArrayList<>();
        for (String h : history) lore.add(Theme.TEXT.text(viewer, h));
        if (lore.isEmpty()) lore.add(Theme.MUTED.text(viewer, "Nothing yet"));
        inv.setItem(HISTORY, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last results"), lore));
        inv.setItem(PLAY, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, busy ? "..." : playLabel()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Bet " + Fmt.coins(wager.wager()) + " coins"), Theme.MUTED.text(viewer, playHint())))));
        drawGame();
        balance();
    }

    private void balance() {
        plugin.api().then(plugin.api().get(viewer, "/balance"), r -> inv.setItem(BALANCE, Items.head(viewer,
                Theme.TEXT.text(viewer, viewer.getName()).decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Balance: ").append(Theme.GOLD.text(viewer, Fmt.coins(r.get("balance").getAsLong()) + " coins"))))), e -> {});
    }

    protected abstract void drawGame();
    protected abstract String playLabel();
    protected abstract String playHint();
    /** The request body (wager is added) and API path for one play. */
    protected abstract JsonObject body();
    protected abstract String path();
    /** Game-specific clicks in slots 9-44; return true if handled. */
    protected abstract boolean gameClick(int slot, ClickType type);
    /** Show a result. Call done(r) when the animation (if any) has finished. */
    protected abstract void show(JsonObject r);
    protected abstract String summary(JsonObject r);

    @Override public void click(int slot, ClickType type) {
        if (busy) return;
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (wager.click(slot, type)) { redraw(); return; }
        if (slot == PLAY) { play(); return; }
        if (gameClick(slot, type)) { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f); redraw(); }
    }

    private void play() {
        busy = true;
        JsonObject b = body();
        b.addProperty("wager", wager.wager());
        plugin.api().then(plugin.api().post(viewer, path(), b), r -> show(r),
                err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); redraw(); });
    }

    protected void done(JsonObject r) {
        busy = false;
        long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
        boolean won = payout > w;
        history.add(0, summary(r) + "  " + (payout >= w ? "+" : "-") + Fmt.coins(Math.abs(payout - w)));
        if (history.size() > 8) history.remove(history.size() - 1);
        viewer.playSound(viewer.getLocation(), won ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, won ? 1.2f : 0.8f);
        Theme.send(viewer, Theme.MUTED.text(viewer, game + ": " + summary(r) + ". ").append(payout > 0
                ? (won ? Theme.WIN : Theme.GOLD).text(viewer, "You got " + Fmt.coins(payout) + " coins back on " + Fmt.coins(w) + ".")
                : Theme.LOSS.text(viewer, "You lost " + Fmt.coins(w) + " coins.")));
        plugin.afterBet(viewer, game, w, payout);
        if (isOpen()) redraw();
    }
}
