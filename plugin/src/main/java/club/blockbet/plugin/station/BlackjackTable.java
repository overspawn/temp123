package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/**
 * Blackjack table: one player at a time against the house, others watch the cards on the screen.
 * Same game and odds as /blackjack (6:5, dealer hits soft 17). Leave mid-hand and the hand waits
 * for you at any blackjack table.
 *
 *   z=0: controls on the table edge: x=-2 HIT (lime), -1 STAND (red), 0 DEAL (emerald), 1 DOUBLE (gold), 2 SPLIT (diamond)
 *   z=1: green felt
 *   z=2: screen, 5 x 2 maps (x -2..2, y 1..2); z=3: backing wall; quartz frame around it
 */
public final class BlackjackTable extends Station {
    private static final int[] BTN_X = {-2, -1, 0, 1, 2};
    private static final Material[] BTN = {Material.LIME_WOOL, Material.RED_WOOL, Material.EMERALD_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK};
    private static final String[] ACTION = {"hit", "stand", null, "double", "split"};

    private final Screen screen;
    private UUID occupant;
    private String occupantName;
    private JsonObject round;
    private boolean busy;
    private long awaySince, resetAt, lastDraw;
    private boolean dirty = true;

    public BlackjackTable(BlockBet plugin, String id, Location origin, BlockFace facing) {
        super(plugin, id, "blackjack", origin, facing);
        screen = new Screen(this, -2, 2, 2, 5, 2);
    }

    @Override protected void layout() {
        for (int i = 0; i < 5; i++) set(BTN_X[i], 0, 0, BTN[i]);
        set(-3, 0, 0, Material.POLISHED_ANDESITE); set(3, 0, 0, Material.POLISHED_ANDESITE);
        for (int x = -3; x <= 3; x++) { set(x, 0, 1, Material.GREEN_WOOL); set(x, 0, 2, Material.POLISHED_ANDESITE); set(x, 0, 3, Material.POLISHED_ANDESITE); }
        screen.layoutWall(Material.BLACK_TERRACOTTA);
        for (int x = -2; x <= 2; x++) for (int y = 1; y <= 2; y++) set(x, y, 2, Material.AIR);
        for (int y = 1; y <= 3; y++) { set(-3, y, 2, Material.QUARTZ_PILLAR); set(3, y, 2, Material.QUARTZ_PILLAR); }
        for (int x = -2; x <= 2; x++) set(x, 3, 2, x == 0 ? Material.CHISELED_QUARTZ_BLOCK : Material.QUARTZ_BLOCK);
        set(-3, 4, 2, Material.SEA_LANTERN); set(3, 4, 2, Material.SEA_LANTERN);
        seat(-2, 0, 0); seat(0, 0, 0); seat(2, 0, 0);
    }

    // ------------------------------------------------------------ play
    private int button(Block b) {
        if (b == null) return 2;
        for (int i = 0; i < 5; i++) if (b.equals(at(BTN_X[i], 0, 0))) return i;
        return 2;   // anything else on the table: same as the emerald
    }

    private boolean playing() { return round != null && !round.get("over").getAsBoolean(); }

    @Override public void click(Player p, Block b, boolean left) {
        if (busy || System.currentTimeMillis() < resetAt) return;
        boolean mine = occupant != null && occupant.equals(p.getUniqueId());
        if (occupant != null && !mine) { Theme.send(p, Theme.MUTED.text(p, occupantName + " is playing this table. Try another one or watch.")); return; }
        int btn = button(b);
        if (mine && playing()) {
            String action = ACTION[btn];
            if (action == null) { Theme.send(p, Theme.MUTED.text(p, "Lime: hit · red: stand · gold: double · diamond: split")); return; }
            act(p, action);
            return;
        }
        busy = true;
        plugin.api().then(plugin.api().get(p, "/table/blackjack/open"), r -> {
            busy = false;
            if (!r.get("round").isJsonNull()) { claim(p, r.getAsJsonObject("round")); Theme.send(p, Theme.MUTED.text(p, "Resumed your unfinished blackjack hand.")); return; }
            new BetMenu(plugin, p, "Blackjack table", List.of(), null, null, "DEAL", (pl, c, s, w) -> {
                if (occupant != null && !occupant.equals(pl.getUniqueId())) { Theme.send(pl, Theme.MUTED.text(pl, "Someone sat down first.")); return; }
                JsonObject body = new JsonObject(); body.addProperty("wager", w);
                busy = true;
                plugin.api().then(plugin.api().post(pl, "/table/blackjack/start", body), d -> {
                    busy = false;
                    claim(pl, d);
                    world.playSound(loc(0, 1, 1), Sound.ITEM_BOOK_PAGE_TURN, 0.9f, 1.2f);
                    if (d.get("over").getAsBoolean()) ended(pl, d);
                    else Theme.send(pl, Theme.MUTED.text(pl, "Your cards are on the screen. Lime: hit · red: stand · gold: double · diamond: split"));
                }, err -> { busy = false; Theme.send(pl, Theme.LOSS.text(pl, CoinflipTable.cap(err))); });
            }).open();
        }, err -> { busy = false; Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))); });
    }

    private void claim(Player p, JsonObject r) {
        occupant = p.getUniqueId(); occupantName = p.getName(); awaySince = 0;
        round = r; dirty = true;
    }

    private void act(Player p, String action) {
        if (!round.get(switch (action) { case "hit" -> "canHit"; case "stand" -> "canStand"; case "double" -> "canDouble"; default -> "canSplit"; }).getAsBoolean()) {
            Theme.send(p, Theme.MUTED.text(p, "You can't " + action + " now."));
            return;
        }
        busy = true;
        JsonObject body = new JsonObject(); body.addProperty("roundId", round.get("roundId").getAsLong()); body.addProperty("action", action);
        plugin.api().then(plugin.api().post(p, "/bet/blackjack/action", body), r -> {
            busy = false;
            round = r; dirty = true;
            world.playSound(loc(0, 1, 1), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.0f);
            if (r.get("over").getAsBoolean()) ended(p, r);
        }, err -> { busy = false; Theme.send(p, Theme.LOSS.text(p, CoinflipTable.cap(err))); });
    }

    private void ended(Player p, JsonObject r) {
        long w = r.get("wager").getAsLong(), payout = r.get("payout").getAsLong();
        boolean won = payout > w;
        Location at = loc(0, 1.5, 1);
        if (won) world.spawnParticle(Particle.TOTEM_OF_UNDYING, at, 30, 0.8, 0.4, 0.3, 0.25);
        world.playSound(at, won ? Sound.ENTITY_PLAYER_LEVELUP : payout == w ? Sound.BLOCK_NOTE_BLOCK_PLING : Sound.BLOCK_NOTE_BLOCK_BASS, 0.9f, won ? 1.2f : 0.8f);
        Theme.send(p, Theme.MUTED.text(p, "Blackjack table: ").append(won ? Theme.WIN.text(p, "You won " + Fmt.coins(payout) + " coins!")
                : payout == w ? Theme.GOLD.text(p, "Push, your " + Fmt.coins(w) + " coins back.")
                : payout > 0 ? Theme.GOLD.text(p, "You got " + Fmt.coins(payout) + " back on " + Fmt.coins(w) + ".")
                : Theme.LOSS.text(p, "You lost " + Fmt.coins(w) + " coins.")));
        plugin.afterBet(p, "Blackjack", w, payout);
        resetAt = System.currentTimeMillis() + 6000;
        dirty = true;
    }

    @Override public void tick(long now) {
        screen.ensure();
        if (resetAt > 0 && now >= resetAt) { resetAt = 0; occupant = null; occupantName = null; round = null; dirty = true; }
        if (occupant != null && resetAt == 0) {
            Player p = Bukkit.getPlayer(occupant);
            boolean near = p != null && p.getWorld().equals(world) && p.getLocation().distanceSquared(center()) < 16 * 16;
            if (near) awaySince = 0;
            else if (awaySince == 0) awaySince = now;
            else if (now - awaySince > 30_000) {
                if (p != null) Theme.send(p, Theme.MUTED.text(p, "You left the blackjack table. Your hand is saved: finish it at any blackjack table."));
                occupant = null; occupantName = null; round = null; dirty = true;
            }
        }
        if (dirty || now - lastDraw > 2000) draw(now);
    }

    // ------------------------------------------------------------ screen
    private static final String[][] SUIT = {
            {"   #   ", "  ###  ", " ##### ", "#######", "#######", "  ###  ", " ##### "},   // spades
            {" ## ## ", "#######", "#######", " ##### ", "  ###  ", "   #   ", "       "},   // hearts
            {"   #   ", "  ###  ", " ##### ", "#######", " ##### ", "  ###  ", "   #   "},   // diamonds
            {"  ###  ", "  ###  ", "## # ##", "#######", "## # ##", "   #   ", "  ###  "}};  // clubs
    private static final int CW = 46, CH = 64;

    private void suit(int s, int x, int y, int scale, byte col) {
        for (int r = 0; r < 7; r++) for (int c = 0; c < 7; c++) if (SUIT[s][r].charAt(c) == '#') screen.fill(x + c * scale, y + r * scale, scale, scale, col);
    }

    private void card(String c, int x, int y) {
        if (c == null) {
            screen.fill(x, y, CW, CH, Screen.GOLD);
            screen.fill(x + 2, y + 2, CW - 4, CH - 4, Screen.BLUE);
            for (int i = 6; i < CW - 6; i += 8) for (int j = 6; j < CH - 6; j += 8) screen.fill(x + i, y + j, 3, 3, Screen.NAVY);
            return;
        }
        int s = switch (c.charAt(c.length() - 1)) { case 'H' -> 1; case 'D' -> 2; case 'C' -> 3; default -> 0; };
        byte col = s == 1 || s == 2 ? Screen.RED : Screen.BLACK;
        screen.fill(x, y, CW, CH, Screen.GRID);
        screen.fill(x + 1, y + 1, CW - 2, CH - 2, Screen.WHITE);
        String rank = c.substring(0, c.length() - 1);
        screen.text(rank, x + 4, y + 4, 2, col);
        suit(s, x + CW / 2 - 7, y + CH / 2 - 2, 2, col);
    }

    private void hand(JsonArray cards, int x, int y) {
        for (int i = 0; i < cards.size(); i++) {
            JsonElement e = cards.get(i);
            card(e.isJsonNull() ? null : e.getAsString(), x + i * (CW - 14), y);   // overlapping like a dealt hand
        }
    }

    private void draw(long now) {
        lastDraw = now; dirty = false;
        Screen s = screen;
        s.fill(0, 0, s.width, s.height, Screen.BLACK);
        s.fill(0, 0, s.width, 26, Screen.NAVY);
        s.text("BLACKJACK", 10, 5, 2, Screen.GOLD);
        s.text("6:5 blackjack  -  dealer hits soft 17", 180, 9, 1, Screen.MUTED);
        if (round == null) {
            s.textCentered("Click the emerald to sit down", 320, 100, 2, Screen.WHITE);
            s.textCentered("one player at a time  -  others can watch", 320, 130, 1, Screen.MUTED);
            legend();
            s.show();
            return;
        }
        s.text(occupantName == null ? "" : occupantName, 640 - 10 - Screen.textWidth(occupantName == null ? "" : occupantName, 1), 9, 1, Screen.WHITE);
        JsonObject d = round.getAsJsonObject("dealer");
        boolean over = round.get("over").getAsBoolean();
        s.text("DEALER", 10, 40, 1, Screen.MUTED);
        s.text(String.valueOf(d.get("total").getAsInt()), 10, 54, 3, Screen.WHITE);
        hand(d.getAsJsonArray("cards"), 70, 32);
        JsonArray hands = round.getAsJsonArray("hands");
        int active = round.get("active").getAsInt();
        for (int h = 0; h < hands.size(); h++) {
            JsonObject hd = hands.get(h).getAsJsonObject();
            int x = h == 0 ? 70 : 360, y = 116;
            boolean cur = !over && h == active;
            if (cur) s.fill(x - 4, y - 4, Math.min(270, 8 + hd.getAsJsonArray("cards").size() * (CW - 14) + 14), CH + 8, Screen.GOLD);
            hand(hd.getAsJsonArray("cards"), x, y);
            String tot = (hd.get("soft").getAsBoolean() && hd.get("total").getAsInt() < 21 ? "soft " : "") + hd.get("total").getAsInt();
            int lx = h == 0 ? 10 : 300;
            s.text(hands.size() > 1 ? "HAND " + (h + 1) : "YOU", lx, 124, 1, Screen.MUTED);
            s.text(tot, lx, 138, 2, Screen.WHITE);
            if (!hd.get("result").isJsonNull()) {
                String res = hd.get("result").getAsString().toUpperCase();
                byte col = res.equals("WIN") || res.equals("BLACKJACK") ? Screen.GREEN : res.equals("PUSH") ? Screen.YELLOW : Screen.RED;
                s.text(res, lx, 160, 1, col);
            }
        }
        if (over) {
            long w = round.get("wager").getAsLong(), payout = round.get("payout").getAsLong();
            String msg = payout > w ? "WIN +" + Fmt.coins(payout - w) : payout == w ? "PUSH" : payout > 0 ? "BACK " + Fmt.coins(payout) : "LOSE -" + Fmt.coins(w);
            s.fill(0, 214, 640, 42, Screen.NAVY);
            s.textCentered(msg, 320, 222, 3, payout > w ? Screen.GREEN : payout == w ? Screen.YELLOW : Screen.RED);
        } else legend();
        s.show();
    }

    private void legend() {
        Screen s = screen;
        int y = 226, x = 40;
        byte[] col = {Screen.LIME, Screen.RED, Screen.GREEN, Screen.GOLD, Screen.BLUE};
        String[] name = {"HIT", "STAND", "DEAL", "DOUBLE", "SPLIT"};
        for (int i = 0; i < 5; i++) {
            s.fill(x, y, 14, 14, col[i]);
            x = s.text(name[i], x + 20, y + 3, 1, Screen.WHITE) + 34;
        }
    }

    @Override public void removeHolos() { screen.remove(); }
}
