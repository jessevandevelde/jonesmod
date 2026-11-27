package dev.jesse.jonesmod.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

public final class ArtworkCache {
    private static final int CAPACITY = 64;
    private static final int MAX_DOWNLOADS = 4;
    private static final int MAX_DIMENSION = 640;
    private static final long RETRY_DELAY = TimeUnit.MINUTES.toNanos(1);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final LinkedHashMap<String, Identifier> textures = new LinkedHashMap<>(CAPACITY, 0.75f, true);
    private final LinkedHashMap<String, Long> failures = new LinkedHashMap<>();
    private final Set<String> downloading = new HashSet<>();

    public Identifier get(Minecraft client, String url) {
        if (url.isEmpty()) {
            return null;
        }
        Identifier texture = textures.get(url);
        if (texture == null && downloading.size() < MAX_DOWNLOADS && !downloading.contains(url)
            && System.nanoTime() >= failures.getOrDefault(url, Long.MIN_VALUE)) {
            download(client, url);
        }
        return texture;
    }

    private void download(Minecraft client, String url) {
        downloading.add(url);
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).build();
        http.sendAsync(request, info -> HttpResponse.BodySubscribers.limiting(
                HttpResponse.BodySubscribers.ofByteArray(), 512 * 1024))
            .thenApplyAsync(response -> {
                if (response.statusCode() != 200) {
                    throw new IllegalStateException("Artwork HTTP " + response.statusCode());
                }
                try {
                    return decode(response.body());
                } catch (IOException exception) {
                    throw new CompletionException(exception);
                }
            })
            .whenCompleteAsync((image, error) -> {
                downloading.remove(url);
                if (error == null) {
                    upload(client, url, image);
                } else {
                    failures.put(url, System.nanoTime() + RETRY_DELAY);
                    if (failures.size() > CAPACITY) {
                        failures.pollFirstEntry();
                    }
                }
            }, client);
    }

    private static NativeImage decode(byte[] bytes) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("Unsupported album artwork");
            }

            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width != height || width < 1 || width > MAX_DIMENSION) {
                    throw new IOException("Invalid artwork dimensions");
                }
                var decoded = reader.read(0);
                NativeImage image = new NativeImage(width, height, false);
                for (int y = 0; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        image.setPixel(x, y, decoded.getRGB(x, y));
                    }
                }
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    private void upload(Minecraft client, String url, NativeImage image) {
        String key = url.substring(url.lastIndexOf('/') + 1);
        Identifier id = Identifier.fromNamespaceAndPath("jonesmod", "artwork/" + key);
        client.getTextureManager().register(id, new DynamicTexture(() -> "jonesmod artwork " + key, image));
        failures.remove(url);
        textures.put(url, id);
        if (textures.size() > CAPACITY) {
            client.getTextureManager().release(textures.pollFirstEntry().getValue());
        }
    }
}
