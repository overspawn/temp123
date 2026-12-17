package club.blockbet.donate;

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

/** The BlockBet backend on 127.0.0.1, called as one player. Calls never block the main server thread. */
final class Backend {

    /** The backend refused the request; the message is safe to show the player. */
    static final class Refused extends RuntimeException {
        Refused(String msg) { super(msg); }
    }

    private final String baseUrl;
    private final String key;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    Backend(String baseUrl, String key) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.key = key;
    }

    /** GET as this player. query: alternating key, value. */
    CompletableFuture<JsonObject> get(UUID uuid, String name, String path, String... query) {
        return send(HttpRequest.newBuilder(uri(path, uuid, name, query)).GET());
    }

    CompletableFuture<JsonObject> post(UUID uuid, String name, String path, JsonObject body) {
        return send(HttpRequest.newBuilder(uri(path, uuid, name))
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
                    catch (RuntimeException e) { throw new Refused("Unexpected reply from the casino server."); }
                    if (res.statusCode() != 200)
                        throw new Refused(json.has("error") ? json.get("error").getAsString() : "Request failed.");
                    return json;
                });
    }
}
