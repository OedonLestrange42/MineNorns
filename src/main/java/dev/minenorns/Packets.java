package dev.minenorns;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Point;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.List;
import java.util.UUID;

/** Separate size limits in each direction. Serverbound data is one edit, never a whole roster. */
public final class Packets {
    public static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private Packets() {}

    public record Snapshot(List<Entry> entries, UUID selected, String message, boolean rejected) {}

    public record Request(String json) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(MineNorns.id("edit_v1"));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Reply(String json) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(MineNorns.id("roster_v1"));
        @Override public Type<Reply> type() { return TYPE; }
    }

    public record Watch(UUID id) implements CustomPacketPayload {
        public static final Type<Watch> TYPE = new Type<>(MineNorns.id("watch_v1"));
        @Override public Type<Watch> type() { return TYPE; }
    }

    /** Tiny, read-only update. No authored settings are sent while watching a running tree. */
    public record Activity(UUID id, long revision, int activeNode, String phase, Point position)
            implements CustomPacketPayload {
        public static final Type<Activity> TYPE = new Type<>(MineNorns.id("activity_v1"));
        @Override public Type<Activity> type() { return TYPE; }
    }

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUtf(packet.json(), 16_384),
                buffer -> new Request(buffer.readUtf(16_384))));
        PayloadTypeRegistry.clientboundPlay().register(Reply.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUtf(packet.json(), 600_000),
                buffer -> new Reply(buffer.readUtf(600_000))));
        PayloadTypeRegistry.serverboundPlay().register(Watch.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUUID(packet.id()), buffer -> new Watch(buffer.readUUID())));
        PayloadTypeRegistry.clientboundPlay().register(Activity.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> {
                    buffer.writeUUID(packet.id());
                    buffer.writeLong(packet.revision());
                    buffer.writeByte(packet.activeNode());
                    buffer.writeUtf(packet.phase(), 20);
                    buffer.writeInt(packet.position().x());
                    buffer.writeInt(packet.position().y());
                    buffer.writeInt(packet.position().z());
                }, buffer -> new Activity(buffer.readUUID(), buffer.readLong(), buffer.readByte(),
                        buffer.readUtf(20), new Point(buffer.readInt(), buffer.readInt(), buffer.readInt()))));
    }
}
