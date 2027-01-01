package dev.minenorns.jev;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public record JevConfig(boolean enabled, String url, int timeoutMs, int maxInFlight, int hearingRadius,
                        boolean improvise) {
    public JevConfig(boolean enabled, String url, int timeoutMs, int maxInFlight, int hearingRadius) {
        this(enabled, url, timeoutMs, maxInFlight, hearingRadius, true);
    }
    public static final JevConfig DEFAULT = new JevConfig(true, "http://127.0.0.1:8765", 3000, 8, 12);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static JevConfig load(Path file) {
        if (file == null) return DEFAULT;
        try {
            if (!Files.exists(file)) {
                Path parent = file.getParent();
                if (parent != null) Files.createDirectories(parent);
                Files.writeString(file, GSON.toJson(DEFAULT));
                return DEFAULT;
            }
            JsonElement parsed = JsonParser.parseString(Files.readString(file));
            if (!parsed.isJsonObject()) return DEFAULT;
            JsonObject obj = parsed.getAsJsonObject();
            boolean enabled = obj.has("enabled") && obj.get("enabled").isJsonPrimitive()
                    ? obj.get("enabled").getAsBoolean()
                    : DEFAULT.enabled();
            String url = obj.has("url") && obj.get("url").isJsonPrimitive()
                    ? obj.get("url").getAsString().strip()
                    : DEFAULT.url();
            if (url.isEmpty()) url = DEFAULT.url();
            int timeoutMs = intOr(obj, "timeoutMs", DEFAULT.timeoutMs(), 200, 30_000);
            int maxInFlight = intOr(obj, "maxInFlight", DEFAULT.maxInFlight(), 1, 64);
            int hearingRadius = intOr(obj, "hearingRadius", DEFAULT.hearingRadius(), 1, 64);
            boolean improvise = !obj.has("improvise") || obj.get("improvise").getAsBoolean();
            return new JevConfig(enabled, url, timeoutMs, maxInFlight, hearingRadius, improvise);
        } catch (IOException | RuntimeException ignored) {
            return DEFAULT;
        }
    }

    private static int intOr(JsonObject obj, String key, int fallback, int min, int max) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return fallback;
        try {
            int v = obj.get(key).getAsInt();
            return v >= min && v <= max ? v : fallback;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }
}
