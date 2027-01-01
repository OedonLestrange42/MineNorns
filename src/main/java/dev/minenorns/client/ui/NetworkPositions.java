package dev.minenorns.client.ui;

import dev.minenorns.Packets;
import dev.minenorns.client.ui.NetworkLayout.Pos;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Local camera-independent card positions. The server never receives client geometry. */
final class NetworkPositions {
    private record Saved(Map<String, Pos> trace, Map<String, Pos> overview) {}
    private final Path path;
    private final Map<String, Pos> trace = new LinkedHashMap<>(), overview = new LinkedHashMap<>();

    static NetworkPositions open(UUID id) {
        return new NetworkPositions(FabricLoader.getInstance().getConfigDir()
                .resolve("minenorns-layout").resolve(id + ".json"));
    }

    NetworkPositions(Path path) {
        this.path = path;
        try {
            if (!Files.exists(path) || Files.size(path) > 64_000) return;
            var saved = Packets.JSON.fromJson(Files.readString(path), Saved.class);
            restore(trace, saved.trace());
            restore(overview, saved.overview());
        } catch (RuntimeException | IOException invalid) {
            System.getLogger("minenorns").log(System.Logger.Level.WARNING, "Cannot read network layout", invalid);
        }
    }

    private static void restore(Map<String, Pos> dest, Map<String, Pos> source) {
        if (source == null || source.size() > 128) return;
        source.forEach((id, p) -> {
            if (id != null && id.length() < 48 && p != null && Math.abs(p.x()) <= 5000 && Math.abs(p.y()) <= 5000)
                dest.put(id, p);
        });
    }

    Map<String, Pos> forMode(boolean all) { return all ? overview : trace; }

    boolean save() {
        try {
            Files.createDirectories(path.getParent());
            Path next = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(next, Packets.JSON.toJson(new Saved(trace, overview)));
            Files.move(next, path, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (RuntimeException | IOException error) {
            System.getLogger("minenorns").log(System.Logger.Level.WARNING, "Cannot write network layout", error);
            return false;
        }
    }
}
