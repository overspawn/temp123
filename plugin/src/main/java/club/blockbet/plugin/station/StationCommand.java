package club.blockbet.plugin.station;

import club.blockbet.plugin.BlockBet;
import club.blockbet.plugin.Theme;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * /bbstation place <game> [id] | placeat <game> <id> <x> <y> <z> <facing> | remove [id] | rebuild [id] | list
 * Places physical games. It can't touch anyone's coins: rounds live in the backend and settle on
 * their own, so removing a station mid-round still pays or refunds everyone.
 */
public final class StationCommand implements CommandExecutor, TabCompleter {
    private final BlockBet plugin;
    public StationCommand(BlockBet plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(@NotNull CommandSender s, @NotNull Command cmd, @NotNull String label, String @NotNull [] a) {
        if (!(s instanceof Player p)) { s.sendMessage("Run this in game, standing where the station should go."); return true; }
        Stations st = plugin.stations();
        String sub = a.length > 0 ? a[0].toLowerCase() : "help";
        plugin.getLogger().info("[stations] " + p.getName() + " ran /bbstation " + String.join(" ", a));
        switch (sub) {
            case "place" -> {
                if (a.length < 2 || !Stations.TYPES.contains(a[1].toLowerCase())) { usage(p); return true; }
                String type = a[1].toLowerCase();
                String id = a.length > 2 ? a[2].toLowerCase() : st.nextId(type);
                if (!id.matches("[a-z0-9_-]{1,29}")) { Theme.send(p, Theme.LOSS.text(p, "Ids are 1-29 characters: a-z, 0-9, _ or -.")); return true; }
                if (st.get(id) != null) { Theme.send(p, Theme.LOSS.text(p, "There is already a station called " + id + ".")); return true; }
                String err = st.place(p, type, id);
                if (err != null) Theme.send(p, Theme.LOSS.text(p, "Can't place it here: " + err + "."));
                else Theme.send(p, Theme.WIN.text(p, "Placed " + type + " station ").append(Theme.ACCENT.text(p, id))
                        .append(Theme.MUTED.text(p, ". It faces you; players stand where you are.")));
            }
            case "placeat" -> {
                if (a.length < 7 || !Stations.TYPES.contains(a[1].toLowerCase()) || !a[3].matches("-?\\d{1,8}") || !a[4].matches("-?\\d{1,3}")
                        || !a[5].matches("-?\\d{1,8}") || !a[6].matches("(?i)north|south|east|west")) { usage(p); return true; }
                String type = a[1].toLowerCase(), id = a[2].toLowerCase();
                if (!id.matches("[a-z0-9_-]{1,29}")) { Theme.send(p, Theme.LOSS.text(p, "Ids are 1-29 characters: a-z, 0-9, _ or -.")); return true; }
                if (st.get(id) != null) { Theme.send(p, Theme.LOSS.text(p, "There is already a station called " + id + ".")); return true; }
                var origin = new org.bukkit.Location(p.getWorld(), Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5]));
                String err = st.placeAt(type, id, origin, org.bukkit.block.BlockFace.valueOf(a[6].toUpperCase()));
                if (err != null) Theme.send(p, Theme.LOSS.text(p, "Can't place it there: " + err + "."));
                else Theme.send(p, Theme.WIN.text(p, "Placed " + type + " station ").append(Theme.ACCENT.text(p, id)));
            }
            case "row" -> {
                if (a.length < 3 || !Stations.TYPES.contains(a[1].toLowerCase()) || !a[2].matches("\\d{1,2}")) { usage(p); return true; }
                String type = a[1].toLowerCase();
                int count = Integer.parseInt(a[2]);
                if (count < 1 || count > 12) { Theme.send(p, Theme.LOSS.text(p, "A row holds 1 to 12 stations.")); return true; }
                List<String> ids = st.placeRow(p, type, count, err -> Theme.send(p, Theme.LOSS.text(p, "Stopped: " + err + ".")));
                if (!ids.isEmpty()) Theme.send(p, Theme.WIN.text(p, "Placed " + ids.size() + " " + type + " stations to your right: ")
                        .append(Theme.ACCENT.text(p, String.join(", ", ids))));
            }
            case "remove", "rebuild" -> {
                if (sub.equals("rebuild") && a.length > 1 && a[1].equalsIgnoreCase("all")) {
                    for (Station each : st.all()) each.build();
                    Theme.send(p, Theme.MUTED.text(p, "Rebuilt all " + st.all().size() + " stations."));
                    return true;
                }
                Station target = a.length > 1 ? st.get(a[1].toLowerCase()) : st.nearest(p, 12);
                if (target == null) { Theme.send(p, Theme.LOSS.text(p, a.length > 1 ? "No station called " + a[1] + "." : "No station within 12 blocks.")); return true; }
                if (sub.equals("remove")) {
                    st.remove(target);
                    Theme.send(p, Theme.MUTED.text(p, "Removed " + target.id + ". Any round still running settles on its own."));
                } else {
                    target.build();
                    Theme.send(p, Theme.MUTED.text(p, "Rebuilt " + target.id + "."));
                }
            }
            case "fixmap" -> {
                int[] n = plugin.mapRepair().repair(p.getWorld());
                int t;
                try { t = new MapStyle(plugin).fixTrapdoors(p.getWorld()); } catch (java.io.IOException e) { t = 0; }
                Theme.send(p, Theme.WIN.text(p, "Map repaired: " + n[0] + " lamps lit, " + n[1] + " doors fixed, " + t + " trapdoors fixed."));
            }
            case "fixtrapdoors" -> {
                try { Theme.send(p, Theme.WIN.text(p, "Fixed " + new MapStyle(plugin).fixTrapdoors(p.getWorld()) + " trapdoors.")); }
                catch (java.io.IOException e) { Theme.send(p, Theme.LOSS.text(p, "Trapdoors: " + e.getMessage() + ".")); }
            }
            case "restyle" -> {
                String mode = a.length > 1 ? a[1].toLowerCase() : "preview";
                MapStyle ms = new MapStyle(plugin);
                try {
                    switch (mode) {
                        case "preview" -> {
                            var n = ms.preview(p.getWorld());
                            int total = n.values().stream().mapToInt(Integer::intValue).sum();
                            Theme.send(p, Theme.TEXT.text(p, "Restyle would change " + total + " blocks inside the casino" + (ms.applied() ? " (already applied once)" : "") + ":"));
                            n.forEach((k, v) -> p.sendMessage(Theme.MUTED.text(p, "  " + v + " to " + k)));
                            p.sendMessage(Theme.MUTED.text(p, "  /bbstation restyle apply  to do it, /bbstation restyle undo  to put it back"));
                        }
                        case "apply" -> Theme.send(p, Theme.WIN.text(p, "Restyled the casino: " + ms.apply(p.getWorld()) + " blocks changed. /bbstation restyle undo puts them back."));
                        case "undo" -> Theme.send(p, Theme.MUTED.text(p, "Put back " + ms.undo(p.getWorld()) + " blocks."));
                        default -> usage(p);
                    }
                } catch (java.io.IOException e) { Theme.send(p, Theme.LOSS.text(p, "Restyle: " + e.getMessage() + ".")); }
            }
            case "list" -> {
                if (st.all().isEmpty()) { Theme.send(p, Theme.MUTED.text(p, "No stations yet. /bbstation place <game>")); return true; }
                Theme.send(p, Theme.TEXT.text(p, st.all().size() + " station(s):"));
                for (Station x : st.all()) {
                    var l = x.loc(0, 0, 0);
                    p.sendMessage(Theme.MUTED.text(p, "  " + x.id + "  ").append(Theme.TEXT.text(p, x.type))
                            .append(Theme.MUTED.text(p, "  " + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ())));
                }
            }
            default -> usage(p);
        }
        return true;
    }

    private void usage(Player p) {
        Theme.send(p, Theme.TEXT.text(p, "Physical stations"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation place <coinflip|roulette|crash|mines|jackpot|plinko> [id]  builds it in front of you"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation placeat <type> <id> <x> <y> <z> <north|south|east|west>  builds it at exact coordinates"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation row <type> <count>  builds a row of them, going to your right"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation remove [id]   (nearest if no id)"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation rebuild [id|all]  repairs the blocks (all: every station)"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation restyle [preview|apply|undo]  white-and-gold casino inside"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation fixmap  relights the ceiling lamps, puts back the doors and trapdoors like the original map"));
        p.sendMessage(Theme.MUTED.text(p, "  /bbstation list"));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender s, @NotNull Command c, @NotNull String l, String @NotNull [] a) {
        if (a.length == 1) return List.of("place", "placeat", "row", "remove", "rebuild", "restyle", "fixmap", "list");
        if (a.length == 2 && (a[0].equalsIgnoreCase("place") || a[0].equalsIgnoreCase("placeat") || a[0].equalsIgnoreCase("row"))) return Stations.TYPES;
        if (a.length == 2 && a[0].equalsIgnoreCase("restyle")) return List.of("preview", "apply", "undo");
        if (a.length == 3 && a[0].equalsIgnoreCase("row")) return List.of("3", "10");
        if (a.length == 2 && (a[0].equalsIgnoreCase("remove") || a[0].equalsIgnoreCase("rebuild"))) {
            List<String> ids = new ArrayList<>(); plugin.stations().all().forEach(x -> ids.add(x.id)); return ids;
        }
        return List.of();
    }
}
