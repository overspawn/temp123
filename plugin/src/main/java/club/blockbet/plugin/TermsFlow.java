package club.blockbet.plugin;

import club.blockbet.plugin.ui.Items;
import club.blockbet.plugin.ui.Menu;
import com.google.gson.JsonObject;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * The 18+ / terms gate. Clients 1.21.6+ get Minecraft's dialog screen; older clients get a
 * chest menu with the same text and the same two choices. "I'm under 18" always asks for a
 * second confirmation because it permanently locks the account.
 */
public final class TermsFlow {

    private final BlockBet plugin;
    /** The terms version the backend currently requires, per player being asked. */
    private final Map<UUID, String> pending = new ConcurrentHashMap<>();

    public TermsFlow(BlockBet plugin) { this.plugin = plugin; }

    /** Called shortly after join: ask the backend, and show the popup if needed. */
    public void check(Player p) {
        plugin.api().then(plugin.api().get("/me", p.getUniqueId()), me -> {
            if (!p.isOnline()) return;
            if (me.get("locked").getAsBoolean()) {
                Theme.send(p, Theme.MUTED.text(p, "This account is permanently locked and cannot play."));
                return;
            }
            if (!me.get("attested").getAsBoolean()) show(p, me.get("termsVersion").getAsString());
        }, err -> plugin.getLogger().warning("Could not check terms for " + p.getName() + ": " + err));
    }

    /** /terms: show again on request. */
    public void reopen(Player p) {
        plugin.api().then(plugin.api().get("/me", p.getUniqueId()), me -> {
            if (me.get("locked").getAsBoolean()) {
                Theme.send(p, Theme.MUTED.text(p, "This account is permanently locked."));
            } else if (me.get("attested").getAsBoolean()) {
                Theme.send(p, Theme.WIN.text(p, "You have already accepted the current terms."));
            } else show(p, me.get("termsVersion").getAsString());
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    /** Show the popup now (the backend said this player hasn't accepted the current terms). */
    public void show(Player p, String termsVersion) {
        pending.put(p.getUniqueId(), termsVersion);
        if (ClientVersion.of(p).dialogs()) showDialog(p);
        else new TermsMenu(p).open();
    }

    private List<String> termsLines() { return plugin.getConfig().getStringList("terms"); }

    // ---- actions shared by both UIs ----

    private void accept(Player p) {
        String version = pending.get(p.getUniqueId());
        if (version == null) return;
        JsonObject body = new JsonObject();
        body.addProperty("confirm18", true);
        body.addProperty("termsVersion", version);
        plugin.api().then(plugin.api().post("/attest", p.getUniqueId(), body), ok -> {
            pending.remove(p.getUniqueId());
            p.closeInventory();
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
            Theme.send(p, Theme.WIN.text(p, "You're in. ")
                    .append(Theme.TEXT.text(p, "Use "))
                    .append(Theme.ACCENT.text(p, "/casino"))
                    .append(Theme.TEXT.text(p, " to play and "))
                    .append(Theme.ACCENT.text(p, "/deposit"))
                    .append(Theme.TEXT.text(p, " to add coins.")));
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    private void lockUnder18(Player p) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", "under18");
        plugin.api().then(plugin.api().post("/lock", p.getUniqueId(), body), ok -> {
            pending.remove(p.getUniqueId());
            p.closeInventory();
            Theme.send(p, Theme.MUTED.text(p, "Thanks for being honest. Your account is now permanently locked from the casino."));
        }, err -> Theme.send(p, Theme.LOSS.text(p, err)));
    }

    // ---- modern clients: dialog screen ----

    private void showDialog(Player p) {
        List<DialogBody> body = new ArrayList<>();
        for (String line : termsLines()) body.add(DialogBody.plainMessage(Theme.TEXT.text(p, line), 300));

        Dialog d = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(title(p)).canCloseWithEscape(false).body(body).build())
                .type(DialogType.confirmation(
                        button(p, Theme.WIN, "I'm 18+ and I agree", this::accept),
                        button(p, Theme.LOSS, "I'm under 18", this::confirmUnder18Dialog))));
        p.showDialog(d);
    }

    private void confirmUnder18Dialog(Player p) {
        Dialog d = Dialog.create(b -> b.empty()
                .base(DialogBase.builder(Theme.LOSS.text(p, "Lock your account?")).canCloseWithEscape(false)
                        .body(List.of(DialogBody.plainMessage(Theme.TEXT.text(p,
                                "Players under 18 can't use BlockBet. This permanently locks your account from the casino and cannot be undone."), 300)))
                        .build())
                .type(DialogType.confirmation(
                        button(p, Theme.LOSS, "Yes, I'm under 18", this::lockUnder18),
                        button(p, Theme.MUTED, "Go back", pl -> showDialog(pl)))));
        p.showDialog(d);
    }

    private ActionButton button(Player p, Theme color, String label, Consumer<Player> onClick) {
        return ActionButton.builder(color.text(p, label).decoration(TextDecoration.BOLD, true))
                .width(150)
                .action(DialogAction.customClick((view, audience) -> {
                    if (audience instanceof Player clicker)
                        Bukkit.getScheduler().runTask(plugin, () -> onClick.accept(clicker));
                }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(30)).build()))
                .build();
    }

    private static Component title(Player p) {
        return Component.text().append(Theme.TEXT.text(p, "Block").decoration(TextDecoration.BOLD, true))
                .append(Theme.ACCENT.text(p, "Bet").decoration(TextDecoration.BOLD, true))
                .append(Theme.MUTED.text(p, "  ·  18+ only")).build();
    }

    // ---- older clients: chest menus ----

    private final class TermsMenu extends Menu {
        private boolean chose;

        TermsMenu(Player p) {
            super(p, 3, title(p));
            List<Component> lore = new ArrayList<>();
            for (String line : termsLines()) lore.add(Theme.MUTED.text(p, line));
            inv.setItem(11, Items.of(Material.LIME_WOOL, Theme.WIN.text(p, "I'm 18+ and I agree").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(p, "Click to accept the terms"))));
            inv.setItem(13, Items.of(Material.BOOK, Theme.ACCENT.text(p, "BlockBet Terms").decoration(TextDecoration.BOLD, true), lore));
            inv.setItem(15, Items.of(Material.RED_WOOL, Theme.LOSS.text(p, "I'm under 18").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(p, "Locks your account permanently"))));
            Items.frame(inv);
        }

        @Override public void click(int slot, ClickType type) {
            if (slot == 11) { chose = true; accept(viewer); }
            if (slot == 15) { chose = true; new Under18Menu(viewer).open(); }
        }

        @Override public void onClose() {
            if (!chose) Bukkit.getScheduler().runTask(plugin, () -> Theme.send(viewer,
                    Theme.MUTED.text(viewer, "You need to accept the terms before playing. Type ").append(Theme.ACCENT.text(viewer, "/terms"))));
        }
    }

    private final class Under18Menu extends Menu {
        Under18Menu(Player p) {
            super(p, 3, Theme.LOSS.text(p, "Lock your account?"));
            inv.setItem(11, Items.of(Material.RED_WOOL, Theme.LOSS.text(p, "Yes, I'm under 18").decoration(TextDecoration.BOLD, true),
                    List.of(Theme.MUTED.text(p, "Permanently locks your account."), Theme.MUTED.text(p, "This cannot be undone."))));
            inv.setItem(15, Items.of(Material.ARROW, Theme.TEXT.text(p, "Go back"), List.of()));
            Items.frame(inv);
        }

        @Override public void click(int slot, ClickType type) {
            if (slot == 11) lockUnder18(viewer);
            if (slot == 15) new TermsMenu(viewer).open();
        }
    }
}
