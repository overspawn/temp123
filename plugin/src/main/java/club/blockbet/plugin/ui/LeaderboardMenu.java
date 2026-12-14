package club.blockbet.plugin.ui;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Fmt;
import club.blockbet.plugin.Theme;
import club.blockbet.plugin.game.CasinoMenu;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * High Scores. Period tabs on top, board tabs below, a podium for the top three and the
 * next seven in a row.
 *
 *   row 1   [ All Time ] [ Last Month ] [ Last Week ] [ Last 24 Hours ]
 *   row 2   Winners Losers Wagers BigWins BigLosses Luckiest      Your ranks
 *   row 3                       #1
 *   row 4                  #2        #3
 *   row 5          #4 #5 #6 #7 #8 #9 #10
 *   row 6   back      ◀  page  ▶                         search player
 */
public final class LeaderboardMenu extends Menu {
    public static final String[] PERIODS = {"all", "month", "week", "day"};
    public static final String[] PERIOD_LABELS = {"All Time", "Last Month", "Last Week", "Last 24 Hours"};
    public static final String[] BOARDS = {"winners", "losers", "wagered", "wins", "losses", "luckiest"};
    static final String[] BOARD_LABELS = {"Biggest Winners", "Biggest Losers", "Top Wagers", "Biggest Wins", "Biggest Losses", "Luckiest Wins"};
    private static final Material[] BOARD_ICONS = {Material.EMERALD, Material.REDSTONE, Material.GOLD_INGOT, Material.DIAMOND, Material.COAL, Material.RABBIT_FOOT};
    private static final int[] PERIOD_SLOTS = {1, 3, 5, 7};
    private static final int[] BOARD_SLOTS = {9, 10, 11, 12, 13, 14};
    private static final int[] ROW_SLOTS = {22, 30, 32, 37, 38, 39, 40, 41, 42, 43};
    private static final int MY_RANKS = 17, BACK = 45, PREV = 48, PAGE = 49, NEXT = 50, SEARCH = 53;

    private final BlockBet plugin;
    private final String board, period;
    private final int page;
    private int pages = 1;

    public LeaderboardMenu(BlockBet plugin, Player p, String board, String period, int page) {
        super(p, 6, Theme.ACCENT.text(p, "High Scores").decoration(TextDecoration.BOLD, true)
                .append(Theme.MUTED.text(p, "  ·  " + BOARD_LABELS[idx(BOARDS, board)]).decoration(TextDecoration.BOLD, false)));
        this.plugin = plugin;
        this.board = board;
        this.period = period;
        this.page = page;
        for (int i = 0; i < 4; i++) {
            boolean sel = PERIODS[i].equals(period);
            ItemStack it = Items.of(sel ? Material.LIGHT_BLUE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                    (sel ? Theme.ACCENT : Theme.MUTED).text(p, PERIOD_LABELS[i]).decoration(TextDecoration.BOLD, sel), List.of());
            inv.setItem(PERIOD_SLOTS[i], sel ? Items.glow(it) : it);
        }
        for (int i = 0; i < 6; i++) {
            boolean sel = BOARDS[i].equals(board);
            ItemStack it = Items.of(BOARD_ICONS[i], (sel ? Theme.ACCENT : Theme.TEXT).text(p, (sel ? "► " : "") + BOARD_LABELS[i]).decoration(TextDecoration.BOLD, sel),
                    List.of(sel ? Theme.WIN.text(p, "Showing") : Theme.MUTED.text(p, "Click to view")));
            inv.setItem(BOARD_SLOTS[i], sel ? Items.glow(it) : it);
        }
        inv.setItem(MY_RANKS, Items.head(p, Theme.ACCENT.text(p, "Your ranks").decoration(TextDecoration.BOLD, true),
                List.of(Theme.MUTED.text(p, "Where you place on every board"))));
        inv.setItem(BACK, Items.of(Material.ARROW, Theme.TEXT.text(p, "Back"), List.of()));
        inv.setItem(SEARCH, Items.of(Material.NAME_TAG, Theme.TEXT.text(p, "Search player"), List.of(Theme.MUTED.text(p, "See anyone's ranks"), Theme.MUTED.text(p, "or type /lb <name>"))));
        for (int s : ROW_SLOTS) inv.setItem(s, Items.of(Material.GRAY_STAINED_GLASS_PANE, Theme.MUTED.text(p, "Loading..."), List.of()));
        Items.frame(inv);
        plugin.api().then(plugin.api().get(p, "/leaderboard", "board", board, "period", period, "page", String.valueOf(page)), this::render,
                err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    static int idx(String[] arr, String v) { for (int i = 0; i < arr.length; i++) if (arr[i].equals(v)) return i; return 0; }

    static String value(Player p, JsonObject row, boolean multiplier) {
        return multiplier ? Fmt.mult(row.get("value").getAsDouble()) : Fmt.coins(row.get("value").getAsLong()) + " coins";
    }

    private void render(JsonObject r) {
        if (!isOpen()) return;
        pages = r.get("pages").getAsInt();
        boolean mult = r.get("multiplier").getAsBoolean();
        var rows = r.getAsJsonArray("rows");
        for (int i = 0; i < ROW_SLOTS.length; i++) {
            if (i >= rows.size()) {
                inv.setItem(ROW_SLOTS[i], Items.of(Material.GRAY_STAINED_GLASS_PANE, Theme.MUTED.text(viewer, "#" + (page * 10 + i + 1) + "  ·  nobody yet"), List.of()));
                continue;
            }
            JsonObject row = rows.get(i).getAsJsonObject();
            int rank = row.get("rank").getAsInt();
            Theme rankColor = rank == 1 ? Theme.GOLD : rank <= 3 ? Theme.TEXT : Theme.MUTED;
            boolean hidden = row.get("hidden").getAsBoolean();
            String name = hidden ? "Hidden" : row.get("name").isJsonNull() ? "Player" : row.get("name").getAsString();
            var title = rankColor.text(viewer, "#" + rank + "  ").decoration(TextDecoration.BOLD, true)
                    .append(Theme.TEXT.text(viewer, name).decoration(TextDecoration.BOLD, false));
            var lore = List.of((board.equals("losers") || board.equals("losses") ? Theme.LOSS : Theme.WIN).text(viewer, value(viewer, row, mult)));
            ItemStack it = hidden ? Items.of(Material.GRAY_STAINED_GLASS_PANE, title, List.of(Theme.MUTED.text(viewer, "This player keeps it private")))
                    : Items.head(Bukkit.getOfflinePlayer(UUID.fromString(row.get("uuid").getAsString())), title, lore);
            inv.setItem(ROW_SLOTS[i], rank == 1 ? Items.glow(it) : it);
        }
        inv.setItem(PREV, page > 0 ? Items.of(Material.ARROW, Theme.TEXT.text(viewer, "◀ Previous"), List.of()) : Items.filler());
        inv.setItem(PAGE, Items.of(Material.PAPER, Theme.TEXT.text(viewer, "Page " + (page + 1) + " / " + pages), List.of()));
        inv.setItem(NEXT, page + 1 < pages ? Items.of(Material.ARROW, Theme.TEXT.text(viewer, "Next ▶"), List.of()) : Items.filler());
    }

    @Override public void click(int slot, ClickType type) {
        Menu next = null;
        for (int i = 0; i < 4; i++) if (slot == PERIOD_SLOTS[i]) next = new LeaderboardMenu(plugin, viewer, board, PERIODS[i], 0);
        for (int i = 0; i < 6; i++) if (slot == BOARD_SLOTS[i]) next = new LeaderboardMenu(plugin, viewer, BOARDS[i], period, 0);
        if (slot == PREV && page > 0) next = new LeaderboardMenu(plugin, viewer, board, period, page - 1);
        if (slot == NEXT && page + 1 < pages) next = new LeaderboardMenu(plugin, viewer, board, period, page + 1);
        if (slot == MY_RANKS) next = new RanksMenu(plugin, viewer, null, period);
        if (slot == BACK) next = new CasinoMenu(plugin, viewer);
        if (slot == SEARCH) {
            plugin.chatPrompt().ask(viewer, "Whose ranks do you want to see?", name -> new RanksMenu(plugin, viewer, name, period).open());
            return;
        }
        if (next != null) { viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f); next.open(); }
    }
}
