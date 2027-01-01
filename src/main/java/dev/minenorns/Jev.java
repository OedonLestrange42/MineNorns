package dev.minenorns;

import dev.minenorns.jev.JevClient;
import dev.minenorns.jev.JevConfig;
import net.fabricmc.loader.api.FabricLoader;

/** Shared transport only. All character state belongs to the world's roster. */
final class Jev {
    private static JevClient client;

    private Jev() {}

    static void init() {
        JevConfig config = JevConfig.load(FabricLoader.getInstance().getConfigDir().resolve("minenorns-jev.json"));
        client = new JevClient(config);
    }

    static JevClient client() {
        return client;
    }
}
