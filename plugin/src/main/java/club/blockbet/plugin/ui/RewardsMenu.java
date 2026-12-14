package club.blockbet.plugin.ui;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.game.CasinoMenu;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** Rewards & VIP: daily reward, rakeback, tier progress and the tier ladder. */
public final class RewardsMenu extends Menu {
    private static final int HEAD = 4, DAILY = 20, PROGRESS = 22, RAKEBACK = 24, BACK = 36;
    private static final int[] TIER_SLOTS = {29, 30, 31, 32, 33};
    private static final Material[] TIER_ICONS = {Material.BRICK, Material.IRON_INGOT, Material.GOLD_INGOT, Material.QUARTZ, Material.DIAMOND};

    private final BlockBet plugin;
    private boolean busy;

    public RewardsMenu(BlockBet plugin, Player p) {
        super(p, 5, Theme.GOLD.text(p, "Rewards & VIP").decoration(TextDecoration.BOLD, true));
        this.plugin = plugin;
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        Items.frame(inv);
        load();
    }

    private void load() { plugin.profiles().refresh(viewer, this::render); }

    private static String pct(double d) { return (Math.round(d * 1000) / 10.0) + "%"; }

    private void render(JsonObject me) {
        if (!isOpen()) return;
        Player p = viewer;
        long wagered = me.get("wagered").getAsLong();
        inv.setItem(HEAD, Items.head(p, Theme.TEXT.text(p, p.getName()).decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(p, "Tier: ").append(Theme.ACCENT.text(p, me.get("tier").getAsString())),
                Theme.MUTED.text(p, "Balance: ").append(Theme.GOLD.text(p, Fmt.coins(me.get("balance").getAsLong()) + " coins")))));

        // daily
        boolean eligible = me.get("dailyEligible").getAsBoolean();
        long readyIn = me.get("dailyReadyInMs").getAsLong();
        long daily = me.get("dailyAmount").getAsLong();
        List<Component> dl = new ArrayList<>();
        dl.add(Theme.MUTED.text(p, "Your tier pays ").append(Theme.GOLD.text(p, Fmt.coins(daily) + " coins")).append(Theme.MUTED.text(p, " a day")));
        if (!eligible) dl.add(Theme.LOSS.text(p, "Unlocks after your first deposit"));
        else if (readyIn > 0) dl.add(Theme.MUTED.text(p, "Ready in " + (readyIn / 3_600_000) + "h " + (readyIn / 60_000 % 60) + "m"));
        else dl.add(Theme.WIN.text(p, "▶ Click to claim"));
        var dItem = Items.of(Material.SUNFLOWER, Theme.GOLD.text(p, "Daily reward").decoration(TextDecoration.BOLD, true), dl);
        inv.setItem(DAILY, eligible && readyIn == 0 ? Items.glow(dItem) : dItem);

        // rakeback
        long rb = me.get("rakeback").getAsLong();
        var rItem = Items.of(Material.GOLD_NUGGET, Theme.GOLD.text(p, "Rakeback").decoration(TextDecoration.BOLD, true), List.of(
                Theme.MUTED.text(p, "You get " + pct(me.get("rakebackRate").getAsDouble()) + " of the house edge back"),
                Theme.MUTED.text(p, "Ready: ").append(Theme.GOLD.text(p, Fmt.coins(rb) + " coins")),
                rb > 0 ? Theme.WIN.text(p, "▶ Click to claim") : Theme.MUTED.text(p, "Builds up as you play")));
        inv.setItem(RAKEBACK, rb > 0 ? Items.glow(rItem) : rItem);

        // progress
        List<Component> pl = new ArrayList<>();
        pl.add(Theme.MUTED.text(p, "Wagered: ").append(Theme.TEXT.text(p, Fmt.coins(wagered))));
        if (me.get("nextTier").isJsonNull()) pl.add(Theme.GOLD.text(p, "Top tier reached"));
        else {
            JsonObject nt = me.getAsJsonObject("nextTier");
            long need = nt.get("minWagered").getAsLong();
            long from = me.getAsJsonArray("tiers").get(me.get("tierIndex").getAsInt()).getAsJsonObject().get("minWagered").getAsLong();
            double f = Math.max(0, Math.min(1, (double) (wagered - from) / Math.max(1, need - from)));
            int filled = (int) Math.round(f * 20);
            pl.add(Theme.WIN.text(p, "|".repeat(filled)).append(Theme.MUTED.text(p, "|".repeat(20 - filled))).append(Theme.TEXT.text(p, "  " + (int) (f * 100) + "%")));
            pl.add(Theme.MUTED.text(p, Fmt.coins(Math.max(0, need - wagered)) + " more to ").append(Theme.ACCENT.text(p, nt.get("name").getAsString())));
        }
        inv.setItem(PROGRESS, Items.of(Material.EXPERIENCE_BOTTLE, Theme.ACCENT.text(p, "VIP progress").decoration(TextDecoration.BOLD, true), pl));

        // ladder
        var tiers = me.getAsJsonArray("tiers");
        int cur = me.get("tierIndex").getAsInt();
        for (int i = 0; i < tiers.size() && i < TIER_SLOTS.length; i++) {
            JsonObject t = tiers.get(i).getAsJsonObject();
            boolean here = i == cur, reached = i <= cur;
            var it = Items.of(TIER_ICONS[i], (here ? Theme.ACCENT : reached ? Theme.TEXT : Theme.MUTED).text(p, (here ? "► " : "") + t.get("name").getAsString()).decoration(TextDecoration.BOLD, here), List.of(
                    Theme.MUTED.text(p, "Wager " + Fmt.compact(t.get("minWagered").getAsLong())),
                    Theme.MUTED.text(p, "Daily: ").append(Theme.GOLD.text(p, Fmt.coins(t.get("daily").getAsLong()))),
                    Theme.MUTED.text(p, "Rakeback: ").append(Theme.GOLD.text(p, pct(t.get("rakeback").getAsDouble()))),
                    here ? Theme.WIN.text(p, "Your tier") : reached ? Theme.MUTED.text(p, "Reached") : Theme.MUTED.text(p, "Locked")));
            inv.setItem(TIER_SLOTS[i], here ? Items.glow(it) : it);
        }
    }

    @Override public void click(int slot, ClickType type) {
        if (slot == BACK) { new CasinoMenu(plugin, viewer).open(); return; }
        if (busy || (slot != DAILY && slot != RAKEBACK)) return;
        busy = true;
        String path = slot == DAILY ? "/daily/claim" : "/rakeback/claim";
        plugin.api().then(plugin.api().post(viewer, path, new JsonObject()), r -> {
            busy = false;
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
            Theme.send(viewer, Theme.WIN.text(viewer, "Claimed " + Fmt.coins(r.get("amount").getAsLong()) + " coins")
                    .append(Theme.MUTED.text(viewer, slot == DAILY ? " daily reward." : " rakeback.")));
            load();
        }, err -> {
            busy = false;
            viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.6f, 0.7f);
            Theme.send(viewer, Theme.LOSS.text(viewer, Character.toUpperCase(err.charAt(0)) + err.substring(1) + "."));
        });
    }
}
