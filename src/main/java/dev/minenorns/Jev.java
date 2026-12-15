package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient;
import dev.minenorns.jev.JevConfig;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Point;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Shared Jev client and per-NPC minds on the game server. */
final class Jev {
    private static final Map<UUID, Mind> MINDS = new ConcurrentHashMap<>();
    private static volatile JevClient client = new JevClient(JevConfig.DEFAULT);

    private Jev() {}

    static void init() {
        JevConfig config = JevConfig.load(FabricLoader.getInstance().getConfigDir().resolve("minenorns-jev.json"));
        client = new JevClient(config);
    }

    static JevClient client() {
        return client;
    }

    static Mind mind(UUID id) {
        return MINDS.computeIfAbsent(id, k -> new Mind());
    }

    static void clear() {
        MINDS.clear();
    }

    static Brain.Impulse impulse(ServerLevel level, NornEntity entity, Mind mind) {
        Mind.ImpulseSpec spec = mind.impulse();
        if (spec == null) return null;
        if (level.getGameTime() > spec.until()) {
            mind.clearImpulse();
            return null;
        }
        if (spec.kind() == Brain.Impulse.Kind.PAUSE) {
            return new Brain.Impulse(Brain.Impulse.Kind.PAUSE, null);
        }
        if (!(level.getPlayerByUUID(spec.player()) instanceof ServerPlayer player) || !player.isAlive()) {
            mind.clearImpulse();
            return null;
        }
        if (spec.kind() == Brain.Impulse.Kind.APPROACH) {
            var pos = player.blockPosition();
            return new Brain.Impulse(Brain.Impulse.Kind.APPROACH, new Point(pos.getX(), pos.getY(), pos.getZ()));
        }
        return new Brain.Impulse(Brain.Impulse.Kind.AVOID, spec.fixedTarget());
    }
}
