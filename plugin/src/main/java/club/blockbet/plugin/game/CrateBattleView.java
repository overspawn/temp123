package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * Plays a finished crate battle round by round (the result is already decided by the server).
 *   row 1  each seat (player head or bot skull)     row 2  this round's item, spinning then landing
 *   rows 3-4  the two rounds before                 row 5  running total      row 6  winner bar
 */
public final class CrateBattleView extends Menu {
    private static final int BACK = 45, STATUS = 49;
    private final BlockBet plugin;
    private final JsonObject crate, result;
    private final JsonArray players, pulls;
    private final int seats, rounds, mySeat;
    private final int[] cols;
    private final long[] totals;
    private final Runnable onDone, back;
    private final Random rnd = new Random();
    private boolean finished;

    public CrateBattleView(BlockBet plugin, Player p, String crateKey, JsonArray players, JsonObject result, int rounds, Runnable onDone, Runnable back) {
        super(p, 6, Theme.ACCENT.text(p, "Crate battle").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  highest total takes all").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin; this.players = players; this.result = result; this.rounds = rounds; this.onDone = onDone; this.back = back;
        this.crate = CratesMenu.crate(crateKey);
        this.pulls = result.getAsJsonArray("pulls");
        this.seats = pulls.size();
        this.cols = seats == 2 ? new int[]{2, 6} : seats == 3 ? new int[]{1, 4, 7} : new int[]{1, 3, 5, 7};
        this.totals = new long[seats];
        int me = -1;
        for (int i = 0; i < players.size(); i++) {
            JsonObject pl = players.get(i).getAsJsonObject();
            if (pl.has("uuid") && !pl.get("uuid").isJsonNull() && pl.get("uuid").getAsString().equals(p.getUniqueId().toString())) me = pl.get("seat").getAsInt();
        }
        this.mySeat = me;
    }

    public void start() {
        CratesMenu.dark(inv);
        for (int s = 0; s < seats; s++) {
            JsonObject pl = players.get(s).getAsJsonObject();
            String name = pl.get("name").isJsonNull() ? "Player" : pl.get("name").getAsString();
            boolean bot = pl.get("bot").getAsBoolean();
            ItemStack head = bot ? Items.of(Material.SKELETON_SKULL, Theme.MUTED.text(viewer, name).decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, "House bot")))
                    : Items.head(Bukkit.getOfflinePlayer(UUID.fromString(pl.get("uuid").getAsString())), (s == mySeat ? Theme.GOLD : Theme.TEXT).text(viewer, name).decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(viewer, s == mySeat ? "You" : "Player")));
            inv.setItem(cols[s], head);
            inv.setItem(cols[s] + 36, total(s));
        }
        status("Round 1 of " + rounds);
        open();
        Bukkit.getScheduler().runTaskLater(plugin, () -> round(0, 0), 10L);
    }

    private ItemStack total(int s) {
        return Items.of(Material.GOLD_NUGGET, Theme.GOLD.text(viewer, Fmt.coins(totals[s]) + " coins").decoration(TextDecoration.BOLD, true), List.of(Theme.MUTED.text(viewer, "Total so far")));
    }

    private void status(String s) { inv.setItem(STATUS, Items.of(Material.CLOCK, Theme.TEXT.text(viewer, s).decoration(TextDecoration.BOLD, true), List.of())); }

    /** Round r: 14 frames of random items in row 2 for every seat, then the real items land. */
    private void round(int r, int frame) {
        if (r >= rounds) { end(); return; }
        if (frame < 14) {
            for (int s = 0; s < seats; s++) inv.setItem(cols[s] + 9, CratesMenu.icon(viewer, CratesMenu.randomItem(crate, rnd)));
            if (isOpen()) viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.35f, 0.9f + frame * 0.07f);
            Bukkit.getScheduler().runTaskLater(plugin, () -> round(r, frame + 1), frame < 9 ? 2L : 3L);
            return;
        }
        double best = 0;
        for (int s = 0; s < seats; s++) {
            JsonObject it = pulls.get(s).getAsJsonArray().get(r).getAsJsonObject();
            // the two rows below keep the previous rounds
            inv.setItem(cols[s] + 27, inv.getItem(cols[s] + 18));
            if (r > 0) inv.setItem(cols[s] + 18, CratesMenu.icon(viewer, pulls.get(s).getAsJsonArray().get(r - 1).getAsJsonObject()));
            inv.setItem(cols[s] + 9, CratesMenu.icon(viewer, it));
            totals[s] += it.get("value").getAsLong();
            inv.setItem(cols[s] + 36, total(s));
            best = Math.max(best, it.get("multiplier").getAsDouble());
        }
        if (isOpen()) viewer.playSound(viewer.getLocation(), best >= 10 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : best >= 2 ? Sound.ENTITY_PLAYER_LEVELUP : Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.3f);
        if (r + 1 < rounds) status("Round " + (r + 2) + " of " + rounds);
        Bukkit.getScheduler().runTaskLater(plugin, () -> round(r + 1, 0), 16L);
    }

    private void end() {
        finished = true;
        JsonArray winners = result.getAsJsonArray("winners");
        boolean iWon = false;
        for (int s = 0; s < seats; s++) {
            boolean w = false;
            for (var e : winners) if (e.getAsInt() == s) w = true;
            if (w && s == mySeat) iWon = true;
            inv.setItem(cols[s] + 36, Items.of(w ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE,
                    (w ? Theme.WIN : Theme.LOSS).text(viewer, (w ? "WINNER  " : "") + Fmt.coins(totals[s]) + " coins").decoration(TextDecoration.BOLD, true), List.of()));
        }
        long share = result.get("share").getAsLong();
        String names = "";
        for (var e : winners) names += (names.isEmpty() ? "" : " and ") + players.get(e.getAsInt()).getAsJsonObject().get("name").getAsString();
        status(winners.size() > 1 ? "Tie: " + names + " split it" : names + " takes " + Fmt.coins(result.get("pot").getAsLong()) + " coins");
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Back"), List.of()));
        if (isOpen()) viewer.playSound(viewer.getLocation(), iWon ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, iWon ? 1f : 0.7f);
        if (mySeat >= 0) Theme.send(viewer, Theme.MUTED.text(viewer, "Crate battle: ").append(iWon
                ? Theme.WIN.text(viewer, "you won " + Fmt.coins(share) + " coins" + (winners.size() > 1 ? " (tie, split)" : "") + "!")
                : Theme.LOSS.text(viewer, names + " won with " + Fmt.coins(totals[winners.get(0).getAsInt()]) + " coins of items.")));
        if (onDone != null) onDone.run();
    }

    @Override public void click(int slot, ClickType type) { if (finished && slot == BACK && back != null) back.run(); }
}
