package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.type.Chest.Type;
import org.bukkit.entity.Player;

/**
 * Jackpot pedestal: this station's own shared pot (separate from the /jackpot menu pot and from
 * other pedestals). Click the chest to throw coins in; when the timer ends one entrant loots it,
 * weighted by stake.
 *
 *   z=1: gold block (0,0), chest on top (0,1) facing the player; lanterns on gilded pillars at x=±2
 */
public final class JackpotPedestal extends Station {
    private static final List<String> NONE = List.of("-");
    private final Holo holo;
    private JsonObject state;
    private long stateAt, lastSeen = -1, showUntil;
    private List<Component> winLines = List.of();
    private boolean primed;

    public JackpotPedestal(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "jackpot", origin, facing);
        holo = new Holo(loc(0, 3.6, 1));
    }

    @Override protected void layout() {
        set(0, 0, 1, Material.GOLD_BLOCK);
        org.bukkit.block.data.type.Chest chest = (org.bukkit.block.data.type.Chest) Material.CHEST.createBlockData();
        chest.setFacing(front()); chest.setType(Type.SINGLE);
        set(0, 1, 1, chest);
        for (int x : new int[]{-1, 1}) set(x, 0, 1, Material.POLISHED_BLACKSTONE_BRICKS);
        for (int x : new int[]{-2, 2}) {
            set(x, 0, 1, Material.CHISELED_QUARTZ_BLOCK);
            set(x, 1, 1, Material.GILDED_BLACKSTONE);
            set(x, 2, 1, Material.SEA_LANTERN);
        }
    }

    private JsonObject round() { return state == null ? null : state.getAsJsonObject("round"); }

    @Override public void click(Player p, Block b, boolean left) {
        new BetMenu(plugin, p, "Jackpot chest", List.of(), null, null, "THROW IN", (pl, c, s, wager) -> {
            JsonObject body = new JsonObject();
            body.addProperty("station", id); body.addProperty("wager", wager);
            plugin.api().then(plugin.api().post(pl, "/table/jackpot/join", body), r -> {
                state = r; stateAt = System.currentTimeMillis(); lastPollMs = 0;
                double chance = 0;
                for (JsonElement e : r.getAsJsonObject("round").getAsJsonArray("entries")) {
                    JsonObject en = e.getAsJsonObject();
                    if (en.get("uuid").getAsString().equals(pl.getUniqueId().toString())) chance = en.get("chance").getAsDouble();
                }
                pl.playSound(pl.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 0.8f);
                world.playSound(loc(0, 1.5, 1), Sound.BLOCK_CHEST_OPEN, 0.5f, 1.3f);
                Theme.send(pl, Theme.MUTED.text(pl, "Threw " + Fmt.coins(wager) + " coins in the chest. Your chance: " + String.format("%.1f%%", chance * 100)));
            }, err -> Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))));
        }).open();
    }

    private void lid(boolean open) {
        if (at(0, 1, 1).getState() instanceof Chest c) { if (open) c.open(); else c.close(); }
    }

    private void onState(JsonObject s, long now) {
        state = s; stateAt = now;
        boolean hasLast = s.has("last") && !s.get("last").isJsonNull();
        long id = hasLast ? s.getAsJsonObject("last").get("id").getAsLong() : 0;
        if (!primed) { primed = true; lastSeen = id; return; }   // don't replay the previous draw after a restart
        if (id == lastSeen) return;
        lastSeen = id;
        JsonObject last = s.getAsJsonObject("last");
        String winner = last.get("winner").isJsonNull() ? "Player" : last.get("winner").getAsString();
        long payout = last.get("payout").getAsLong(), pot = last.get("pot").getAsLong(), stake = last.get("winnerStake").getAsLong();
        Location c = loc(0, 1.5, 1);
        lid(true);
        world.playSound(c, Sound.BLOCK_CHEST_OPEN, 1f, 1f);
        world.playSound(c, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        world.spawnParticle(Particle.TOTEM_OF_UNDYING, c, 60, 0.4, 0.6, 0.4, 0.3);
        winLines = List.of(title("JACKPOT #" + id), line(Theme.GOLD, winner + " looted the chest!"),
                line(Theme.WIN, "+" + Fmt.coins(payout) + " coins  (" + String.format("%.1f%%", pot == 0 ? 0 : 100.0 * stake / pot) + " chance)"));
        showUntil = now + 6000;
        Bukkit.getScheduler().runTaskLater(plugin, () -> lid(false), 100);
        String wu = last.get("winnerUuid").isJsonNull() ? "" : last.get("winnerUuid").getAsString();
        for (Player p : world.getPlayers()) {
            if (p.getLocation().distanceSquared(c) > 48 * 48) continue;
            boolean me = p.getUniqueId().toString().equals(wu);
            Theme.send(p, Theme.MUTED.text(p, "Jackpot chest: ").append(me
                    ? Theme.WIN.text(p, "You looted " + Fmt.coins(payout) + " coins!")
                    : Theme.TEXT.text(p, winner + " looted " + Fmt.coins(pot) + " coins.")));
            if (me) plugin.afterBet(p, "Jackpot", stake, payout);
        }
    }

    @Override public void tick(long now) {
        poll(now, 1000, "/table/jackpot", s -> onState(s, now), "station", id);
        if (now < showUntil) { holo.set(winLines); return; }
        JsonObject r = round();
        List<Component> lines = new ArrayList<>(List.of(title("JACKPOT")));
        if (r == null || r.getAsJsonArray("entries").isEmpty()) {
            lines.add(line(Theme.MUTED, "Shared pot  ·  bigger stake, bigger chance"));
            lines.add(line(Theme.WIN, "Click the chest to throw coins in"));
        } else {
            lines.add(line(Theme.GOLD, "Pot " + Fmt.coins(r.get("pot").getAsLong()) + " coins"));
            lines.add(line(Theme.MUTED, r.get("endsInMs").isJsonNull() ? "Waiting for a second player" : "Drawing in " + secs(Math.max(0, r.get("endsInMs").getAsLong() - (now - stateAt)))));
            List<JsonObject> es = new ArrayList<>();
            for (JsonElement e : r.getAsJsonArray("entries")) es.add(e.getAsJsonObject());
            es.sort((a, b) -> Long.compare(b.get("amount").getAsLong(), a.get("amount").getAsLong()));
            for (int i = 0; i < Math.min(5, es.size()); i++) {
                JsonObject e = es.get(i);
                lines.add(line(Theme.TEXT, name(e) + "  " + Fmt.coins(e.get("amount").getAsLong()) + "  " + String.format("%.1f%%", e.get("chance").getAsDouble() * 100)));
            }
        }
        holo.set(lines);
    }

    @Override public void removeHolos() { holo.remove(); }
}
