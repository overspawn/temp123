package club.blockbet.plugin.station;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Rotation;
import org.bukkit.block.Block;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapFont;
import org.bukkit.map.MapPalette;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.map.MinecraftFont;

/**
 * A flat screen in the world: a grid of item frames holding maps, drawn as one pixel canvas.
 * Maps show on every client from 1.8 up, so a game can show a detailed board in a few blocks.
 *
 * The frames are not saved with the world (like holograms) and are put back while players are near.
 * The maps themselves are reused across restarts: their ids are kept in stations.yml.
 */
public final class Screen {
    public static final String TAG = "blockbet-screen";
    public final int cols, rows, width, height;
    private final Station station;
    private final int x0, yTop, z;          // local position of the top-left frame; frames hang at z, the wall is at z + 1
    private final int firstMap;             // index into station.mapIds where this screen's maps start
    private final byte[] px;
    private final byte[] sent;              // what players were last sent, to find the tiles that changed
    private final MapView[] views;
    private final ItemFrame[] frames;
    private volatile int version = 1;

    // palette (as close as the map colours get; old clients get the nearest of their own)
    public static final byte BLACK = c(12, 14, 22), NAVY = c(24, 28, 46), PANEL = c(36, 42, 66), GRID = c(70, 76, 98),
            WHITE = c(240, 240, 240), MUTED = c(150, 156, 176), GOLD = c(250, 196, 40), GREEN = c(70, 200, 90),
            LIME = c(150, 220, 60), YELLOW = c(240, 220, 70), ORANGE = c(240, 140, 40), RED = c(220, 50, 50), BLUE = c(80, 150, 240),
            CYAN = c(90, 220, 230), PURPLE = c(150, 80, 210), PINK = c(240, 120, 170);

    @SuppressWarnings("deprecation")
    private static byte c(int r, int g, int b) { return MapPalette.matchColor(r, g, b); }

    /** cols x rows maps; the top-left frame sits at local (x0, yTop, z) and the screen grows right and down. */
    Screen(Station station, int x0, int yTop, int z, int cols, int rows) {
        this.station = station; this.x0 = x0; this.yTop = yTop; this.z = z; this.cols = cols; this.rows = rows;
        this.width = cols * 128; this.height = rows * 128;
        this.px = new byte[width * height];
        this.sent = new byte[width * height];
        this.firstMap = station.mapIds.size();
        for (int i = 0; i < cols * rows; i++) station.mapIds.add(-1);
        this.views = new MapView[cols * rows];
        this.frames = new ItemFrame[cols * rows];
    }

    /** The wall blocks behind the frames; call from layout(). */
    void layoutWall(Material m) {
        for (int i = 0; i < cols; i++) for (int j = 0; j < rows; j++) station.set(x0 + i, yTop - j, z + 1, m);
    }

    /** Blocks the frames hang in (kept clear by the station). */
    boolean covers(Block b) {
        for (int i = 0; i < cols; i++) for (int j = 0; j < rows; j++) if (station.at(x0 + i, yTop - j, z).equals(b)) return true;
        return false;
    }

    // ------------------------------------------------------------ drawing (main thread)
    public void fill(int x, int y, int w, int h, byte col) {
        int xa = Math.max(0, x), ya = Math.max(0, y), xb = Math.min(width, x + w), yb = Math.min(height, y + h);
        for (int yy = ya; yy < yb; yy++) java.util.Arrays.fill(px, yy * width + xa, Math.max(yy * width + xa, yy * width + xb), col);
    }

    public void dot(int cx, int cy, int r, byte col) {
        for (int dy = -r; dy <= r; dy++) for (int dx = -r; dx <= r; dx++)
            if (dx * dx + dy * dy <= r * r + r) set(cx + dx, cy + dy, col);
    }

    public void set(int x, int y, byte col) { if (x >= 0 && y >= 0 && x < width && y < height) px[y * width + x] = col; }

    public void line(int xa, int ya, int xb, int yb, int thick, byte col) {
        int n = Math.max(Math.abs(xb - xa), Math.abs(yb - ya));
        for (int i = 0; i <= n; i++) {
            int x = xa + (n == 0 ? 0 : (xb - xa) * i / n), y = ya + (n == 0 ? 0 : (yb - ya) * i / n);
            fill(x - thick / 2, y - thick / 2, thick, thick, col);
        }
    }

    public void copyFrom(byte[] src) { System.arraycopy(src, 0, px, 0, px.length); }
    public byte[] snapshot() { return px.clone(); }

    public static int textWidth(String s, int scale) {
        int w = 0;
        for (char ch : s.toCharArray()) { MapFont.CharacterSprite sp = MinecraftFont.Font.getChar(ch); w += ((sp == null ? 4 : sp.getWidth()) + 1) * scale; }
        return Math.max(0, w - scale);
    }

    /** Text with its top-left at (x, y); 8 px tall per scale. Returns the x after the text. */
    public int text(String s, int x, int y, int scale, byte col) {
        for (char ch : s.toCharArray()) {
            MapFont.CharacterSprite sp = MinecraftFont.Font.getChar(ch);
            if (sp == null) { x += 5 * scale; continue; }
            for (int r = 0; r < sp.getHeight(); r++) for (int cc = 0; cc < sp.getWidth(); cc++)
                if (sp.get(r, cc)) fill(x + cc * scale, y + r * scale, scale, scale, col);
            x += (sp.getWidth() + 1) * scale;
        }
        return x;
    }

    public void textCentered(String s, int cx, int y, int scale, byte col) { text(s, cx - textWidth(s, scale) / 2, y, scale, col); }

    /**
     * Push the drawing to the maps. Vanilla only refreshes maps in frames twice a second, which is
     * too slow for a falling ball, so the tiles that changed are sent straight to players nearby.
     */
    public void show() {
        version++;
        List<Player> near = null;
        for (int i = 0; i < cols * rows; i++) {
            int tx = (i % cols) * 128, ty = (i / cols) * 128;
            boolean changed = false;
            for (int y = 0; y < 128 && !changed; y++) {
                int o = (ty + y) * width + tx;
                if (!java.util.Arrays.equals(px, o, o + 128, sent, o, o + 128)) changed = true;
            }
            if (!changed) continue;
            for (int y = 0; y < 128; y++) { int o = (ty + y) * width + tx; System.arraycopy(px, o, sent, o, 128); }
            if (views[i] == null || frames[i] == null || !frames[i].isValid()) continue;
            if (near == null) {
                near = new ArrayList<>();
                org.bukkit.Location c = station.loc(0, 2, 1);
                for (Player p : station.world.getPlayers()) if (p.getLocation().distanceSquared(c) < 32 * 32) near.add(p);
            }
            for (Player p : near) p.sendMap(views[i]);
        }
    }

    // ------------------------------------------------------------ frames
    private MapView view(int i) {
        if (views[i] != null) return views[i];
        int id = station.mapIds.get(firstMap + i);
        @SuppressWarnings("deprecation") MapView v = id >= 0 ? Bukkit.getMap(id) : null;
        if (v == null) {
            v = Bukkit.createMap(station.world);
            station.mapIds.set(firstMap + i, v.getId());
            station.plugin.stations().save();
        }
        for (MapRenderer r : new ArrayList<>(v.getRenderers())) v.removeRenderer(r);
        v.setTrackingPosition(false);
        v.setUnlimitedTracking(false);
        v.setScale(MapView.Scale.CLOSEST);
        final int tx = (i % cols) * 128, ty = (i / cols) * 128;
        v.addRenderer(new MapRenderer(false) {
            private int drawn;
            @SuppressWarnings("deprecation")
            @Override public void render(MapView mv, MapCanvas canvas, Player p) {
                int ver = version;
                if (ver == drawn) return;
                drawn = ver;
                for (int y = 0; y < 128; y++) {
                    int row = (ty + y) * width + tx;
                    for (int x = 0; x < 128; x++) canvas.setPixel(x, y, px[row + x]);
                }
            }
        });
        views[i] = v;
        return v;
    }

    /** Hang any missing frames. Called while players are near. */
    void ensure() {
        for (int i = 0; i < frames.length; i++) {
            if (frames[i] != null && frames[i].isValid()) continue;
            Block in = station.at(x0 + i % cols, yTop - i / cols, z);
            if (!in.getChunk().isLoaded()) continue;
            ItemStack map = new ItemStack(Material.FILLED_MAP);
            MapMeta meta = (MapMeta) map.getItemMeta();
            meta.setMapView(view(i));
            map.setItemMeta(meta);
            final int idx = i;
            try {
                frames[i] = in.getWorld().spawn(in.getLocation(), ItemFrame.class, f -> {
                    f.setFacingDirection(station.front(), true);
                    f.setItem(map, false);
                    f.setRotation(Rotation.NONE);
                    f.setFixed(true);
                    f.setVisible(false);
                    f.setInvulnerable(true);
                    f.setSilent(true);
                    f.setPersistent(false);
                    f.addScoreboardTag(TAG);
                    f.addScoreboardTag(TAG + ":" + station.id + ":" + idx);
                });
            } catch (IllegalArgumentException e) {
                station.plugin.getLogger().warning("Station " + station.id + ": could not hang screen frame " + idx + " (" + e.getMessage() + ")");
            }
        }
    }

    void remove() {
        for (int i = 0; i < frames.length; i++) { if (frames[i] != null) frames[i].remove(); frames[i] = null; }
    }

    /** All frames of every screen are tagged with this, so stray ones can be found and cleared. */
    static List<String> tags() { return List.of(TAG); }
}
