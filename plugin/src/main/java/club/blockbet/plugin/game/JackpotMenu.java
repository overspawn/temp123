package club.blockbet.plugin.game;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import club.blockbet.plugin.ui.WagerControl;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Jackpot: everyone's coins go in one pot; your chance = your coins / pot. A countdown
 * starts when a second player joins, then one winner takes the pot minus the house cut.
 *
 *   row 1   [ POT + countdown ]
 *   row 2-4 [ players: heads with amount and chance ]
 *   row 5   [ wager row ]
 *   row 6   back       JOIN       last winner
 */
public final class JackpotMenu extends Menu {
    private static final int POT = 4, JOIN = 49, LAST = 53, BACK = 45;
    private static final int[] ENTRY_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};

    private final BlockBet plugin;
    private final WagerControl wager;
    private BukkitTask refresher;
    private boolean busy;

    public JackpotMenu(BlockBet plugin, Player p) {
        super(p, 6, Theme.ACCENT.text(p, "Jackpot").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  loot the chest").decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.wager = new WagerControl(plugin, p, new int[]{37, 38, 39, 40, 41, 42, 43}).reopen(this::afterTyped);
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        wager.draw(inv, null);
        drawJoin();
        Items.frame(inv);
        refresh();
        refresher = Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (isOpen()) refresh(); else refresher.cancel(); }, 10L, 10L);
    }

    private void afterTyped() { wager.draw(inv, null); drawJoin(); open(); }

    private void drawJoin() {
        inv.setItem(JOIN, Items.glow(Items.of(Material.EMERALD_BLOCK, Theme.WIN.text(viewer, "THROW IN").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(viewer, "Add " + Fmt.coins(wager.wager()) + " coins"), Theme.MUTED.text(viewer, "You can add more than once")))));
    }

    private void refresh() {
        plugin.api().then(plugin.api().get(viewer, "/jackpot"), this::render, e -> {});
    }

    private void render(JsonObject v) {
        if (!isOpen()) return;
        JsonObject r = v.getAsJsonObject("round");
        long pot = r.get("pot").getAsLong();
        var entries = r.getAsJsonArray("entries");
        String mine = viewer.getUniqueId().toString();
        double myChance = 0;
        for (JsonElement e : entries) if (e.getAsJsonObject().get("uuid").getAsString().equals(mine)) myChance = e.getAsJsonObject().get("chance").getAsDouble();
        String timer = r.get("endsInMs").isJsonNull()
                ? (entries.size() == 0 ? "Waiting for players" : "Waiting for a 2nd player")
                : "Drawing in " + (int) Math.ceil(r.get("endsInMs").getAsLong() / 1000.0) + "s";
        inv.setItem(POT, Items.glow(Items.of(Material.CHEST, Theme.GOLD.text(viewer, "Loot chest: " + Fmt.coins(pot) + " coins").decoration(TextDecoration.BOLD, true),
                List.of(Theme.TEXT.text(viewer, timer), Theme.MUTED.text(viewer, entries.size() + " player(s)"),
                        Theme.MUTED.text(viewer, "Your chance: ").append(Theme.ACCENT.text(viewer, String.format("%.1f%%", myChance * 100))),
                        Theme.MUTED.text(viewer, "Round #" + r.get("id").getAsLong() + " · seed hash " + r.get("seedHash").getAsString().substring(0, 12) + "…")))));
        for (int i = 0; i < ENTRY_SLOTS.length; i++) {
            if (i < entries.size()) {
                JsonObject e = entries.get(i).getAsJsonObject();
                String name = e.get("name").isJsonNull() ? "Player" : e.get("name").getAsString();
                var head = Items.head(Bukkit.getOfflinePlayer(UUID.fromString(e.get("uuid").getAsString())),
                        Theme.TEXT.text(viewer, name).decoration(TextDecoration.BOLD, true),
                        List.of(Theme.GOLD.text(viewer, Fmt.coins(e.get("amount").getAsLong()) + " coins"),
                                Theme.ACCENT.text(viewer, String.format("%.1f%% chance", e.get("chance").getAsDouble() * 100))));
                inv.setItem(ENTRY_SLOTS[i], head);
            } else inv.setItem(ENTRY_SLOTS[i], Items.filler());
        }
        if (!(!v.has("last") || v.get("last").isJsonNull())) {
            JsonObject l = v.getAsJsonObject("last");
            inv.setItem(LAST, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Last winner: ").append(Theme.GOLD.text(viewer, l.get("winner").getAsString())),
                    List.of(Theme.MUTED.text(viewer, "Looted " + Fmt.coins(l.get("payout").getAsLong()) + " from a " + Fmt.coins(l.get("pot").getAsLong()) + " chest"),
                            Theme.MUTED.text(viewer, "Round #" + l.get("id").getAsLong() + " seed: " + l.get("seed").getAsString().substring(0, 16) + "…"))));
        }
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (wager.click(slot, type)) { wager.draw(inv, null); drawJoin(); return; }
        if (slot == JOIN && !busy) {
            busy = true;
            JsonObject b = new JsonObject();
            b.addProperty("wager", wager.wager());
            plugin.api().then(plugin.api().post(viewer, "/jackpot/join", b), r -> {
                busy = false;
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.2f);
                Theme.send(viewer, Theme.MUTED.text(viewer, "Jackpot: you threw ").append(Theme.GOLD.text(viewer, Fmt.coins(wager.wager()) + " coins"))
                        .append(Theme.MUTED.text(viewer, " into chest #" + r.get("roundId").getAsLong() + ".")));
                plugin.jackpotWatcher().joined(viewer, r.get("roundId").getAsLong());
                render(r);
            }, err -> { busy = false; Theme.send(viewer, Theme.LOSS.text(viewer, err)); });
        }
    }

    @Override public void onClose() { if (refresher != null) refresher.cancel(); }
}
