package club.blockbet.plugin;

import com.google.gson.JsonObject;
import org.bukkit.entity.Player;

/** Tells a player when the house reserve caps a crash or mines round below its usual top (the backend sends the cap). */
public final class HouseLimit {
    private HouseLimit() {}

    public static void tell(Player p, JsonObject r) {
        if (r.has("maxMultiplier") && !r.get("maxMultiplier").isJsonNull()) {
            double m = r.get("maxMultiplier").getAsDouble();
            double auto = r.has("autoCashout") && !r.get("autoCashout").isJsonNull() ? r.get("autoCashout").getAsDouble() : 0;
            if (m < 1000 && (auto <= 0 || m < auto))
                Theme.send(p, Theme.MUTED.text(p, "House limit: this bet cashes out at " + Fmt.mult(m) + " at the latest."));
        }
        if (r.has("maxPicks") && r.has("mines")) {
            int picks = r.get("maxPicks").getAsInt(), safe = 25 - r.get("mines").getAsInt();
            if (picks < safe) Theme.send(p, Theme.MUTED.text(p, "House limit: this round cashes out after " + picks + " safe tile" + (picks == 1 ? "" : "s") + "."));
        }
    }
}
