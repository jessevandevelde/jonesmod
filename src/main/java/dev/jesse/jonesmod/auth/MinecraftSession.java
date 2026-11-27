package dev.jesse.jonesmod.auth;

import com.mojang.authlib.exceptions.AuthenticationException;
import dev.jesse.jonesmod.api.SpotifyApi;
import net.minecraft.client.Minecraft;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class MinecraftSession {
    private String token;

    public CompletableFuture<String> get(Minecraft client, SpotifyApi api) {
        if (token != null) {
            return CompletableFuture.completedFuture(token);
        }

        var user = client.getUser();
        var sessionService = client.services().sessionService();

        return api.post("minecraft/challenge", null, Map.of())
            .thenApplyAsync(response -> {
                String challenge = response.get("challenge").getAsString();
                if (!challenge.matches("[a-f0-9]{40}")) {
                    throw new IllegalStateException("Invalid Minecraft session challenge");
                }

                try {
                    sessionService.joinServer(user.getProfileId(), user.getAccessToken(), challenge);
                } catch (AuthenticationException exception) {
                    throw new CompletionException(exception);
                }

                return challenge;
            })
            .thenCompose(challenge -> api.post("minecraft/verify", null,
                Map.of("challenge", challenge, "username", user.getName())))
            .thenApplyAsync(response -> {
                String verified = response.get("token").getAsString();
                if (!verified.matches("[a-f0-9]{64}")) {
                    throw new IllegalStateException("Invalid jonesmod session token");
                }
                token = verified;
                return verified;
            }, client);
    }

    public String existing() {
        return token;
    }

    public void clear() {
        token = null;
    }
}
