package dev.minenorns;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Atlas;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Rules;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/** Separate size limits in each direction. Serverbound data is one edit, never a whole roster. */
public final class Packets {
    public static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    // The client submits either an authored profile or a bounded weight delta. Never a full snapshot.
    static final int PROFILE_BYTES = 32_500;
    static final int EDIT_CHARS = 32_767;
    static final int ROSTER_CHARS = 1_048_576;
    static final int ACTIVITY_CHARS = 65_536;
    private Packets() {}

    public static String validate(Norn norn) {
        String error = Rules.validate(norn);
        if (!error.isEmpty()) return error;
        return JSON.toJson(norn).getBytes(StandardCharsets.UTF_8).length > PROFILE_BYTES
                ? "minenorns.msg.tooLarge" : "";
    }

    public static String validate(Edit edit) {
        if (edit.norn() != null) {
            String error = validate(edit.norn());
            if (!error.isEmpty()) return error;
        }
        if (edit.atlas() != null && !Rules.validAtlas(edit.atlas(), edit.norn()))
            return "minenorns.msg.atlas.invalid";
        return JSON.toJson(edit).getBytes(StandardCharsets.UTF_8).length + 3 > EDIT_CHARS
                ? "minenorns.msg.atlas.large" : "";
    }

    public record Snapshot(List<Entry> entries, UUID selected, String message, boolean rejected, Atlas atlas) {
        public Snapshot(List<Entry> entries, UUID selected, String message, boolean rejected) {
            this(entries, selected, message, rejected, Atlas.EMPTY);
        }
    }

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

    /** The graph and optional project travel in the same read-only update for authorized watchers. */
    public record Activity(UUID id, long revision, int activeNode, String phase, Point position, NetworkView network)
            implements CustomPacketPayload {
        public static final Type<Activity> TYPE = new Type<>(MineNorns.id("activity_v2"));
        @Override public Type<Activity> type() { return TYPE; }
    }

    static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUtf(packet.json(), EDIT_CHARS),
                buffer -> new Request(buffer.readUtf(EDIT_CHARS))));
        PayloadTypeRegistry.clientboundPlay().register(Reply.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUtf(packet.json(), ROSTER_CHARS),
                buffer -> new Reply(buffer.readUtf(ROSTER_CHARS))));
        PayloadTypeRegistry.serverboundPlay().register(Watch.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUUID(packet.id()), buffer -> new Watch(buffer.readUUID())));
        PayloadTypeRegistry.clientboundPlay().register(Activity.TYPE, CustomPacketPayload.codec(
                (packet, buffer) -> buffer.writeUtf(JSON.toJson(packet), ACTIVITY_CHARS),
                buffer -> JSON.fromJson(buffer.readUtf(ACTIVITY_CHARS), Activity.class)));
    }
}
