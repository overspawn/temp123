package club.blockbet.plugin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Talks to the BlockBet backend. Network calls never run on the main server thread. */
public final class Api {

    /** The backend refused the request; the message is safe to show the player. */
    public static final class ApiException extends RuntimeException {
        public ApiException(String msg) { super(msg); }
    }

    private final Plugin plugin;
    private final String baseUrl;
    private final String key;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public Api(Plugin plugin, String baseUrl, String key) {
        this.plugin = plugin;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.key = key;
    }

    /** GET as this player. query: alternating key, value. */
    public CompletableFuture<JsonObject> get(Player p, String path, String... query) {
        return get(p.getUniqueId(), p.getName(), path, query);
    }

    public CompletableFuture<JsonObject> get(UUID uuid, String name, String path, String... query) {
        return send(HttpRequest.newBuilder(uri(path, uuid, name, query)).GET());
    }

    public CompletableFuture<JsonObject> post(Player p, String path, JsonObject body) {
        return send(HttpRequest.newBuilder(uri(path, p.getUniqueId(), p.getName()))
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())));
    }

    private URI uri(String path, UUID uuid, String name, String... query) {
        StringBuilder sb = new StringBuilder(baseUrl).append(path).append("?uuid=").append(enc(uuid.toString()));
        if (name != null) sb.append("&name=").append(enc(name));
        for (int i = 0; i + 1 < query.length; i += 2) sb.append('&').append(enc(query[i])).append('=').append(enc(query[i + 1]));
        return URI.create(sb.toString());
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private CompletableFuture<JsonObject> send(HttpRequest.Builder req) {
        return http.sendAsync(req.header("x-plugin-key", key).timeout(Duration.ofSeconds(10)).build(),
                        HttpResponse.BodyHandlers.ofString())
                .thenApply(res -> {
                    JsonObject json;
                    try { json = JsonParser.parseString(res.body()).getAsJsonObject(); }
                    catch (RuntimeException e) { throw new ApiException("Unexpected reply from the casino server."); }
                    if (res.statusCode() != 200)
                        throw new ApiException(json.has("error") ? json.get("error").getAsString() : "Request failed.");
                    return json;
                });
    }

    /** Run the callbacks back on the main thread, where it is safe to touch players and inventories. */
    public <T> void then(CompletableFuture<T> f, Consumer<T> ok, Consumer<String> fail) {
        f.whenComplete((v, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (err == null) { ok.accept(v); return; }
            Throwable cause = err instanceof CompletionException && err.getCause() != null ? err.getCause() : err;
            if (cause instanceof ApiException) fail.accept(cause.getMessage());
            else {
                plugin.getLogger().warning("Backend unreachable: " + cause);
                fail.accept("The casino is temporarily unavailable. Try again in a moment.");
            }
        }));
    }

    /** then(), with failures shown to the player in chat. */
    public <T> void then(Player p, CompletableFuture<T> f, Consumer<T> ok) {
        then(f, ok, err -> Theme.send(p, Theme.LOSS.text(p, cap(err))));
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
}
