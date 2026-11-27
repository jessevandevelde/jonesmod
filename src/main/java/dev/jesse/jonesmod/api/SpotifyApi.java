package dev.jesse.jonesmod.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

public final class SpotifyApi {
    private static final Gson GSON = new Gson();

    private final URI base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    public SpotifyApi(URI base) {
        this.base = base;
    }

    public CompletableFuture<JsonObject> post(String route, String token, Object body) {
        return request(route, token, "POST", HttpRequest.BodyPublishers.ofString(GSON.toJson(body)));
    }

    public CompletableFuture<JsonObject> get(String route, String token) {
        return request(route, token, "GET", HttpRequest.BodyPublishers.noBody());
    }

    public CompletableFuture<JsonObject> delete(String route, String token) {
        return request(route, token, "DELETE", HttpRequest.BodyPublishers.noBody());
    }

    private CompletableFuture<JsonObject> request(String route, String token, String method,
                                                  HttpRequest.BodyPublisher body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve("v1/" + route))
            .timeout(Duration.ofSeconds(18))
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .method(method, body);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }

        return http.sendAsync(request.build(), info -> HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8), 65536))
            .thenApply(response -> {
                if (response.statusCode() != 200) {
                    int retry = response.headers().firstValueAsLong("Retry-After")
                        .stream().mapToInt(value -> (int) Math.clamp(value, 0L, 86400L)).findFirst().orElse(0);
                    throw new ApiFailure(response.statusCode(), retry);
                }
                return GSON.fromJson(response.body(), JsonObject.class);
            });
    }
}
