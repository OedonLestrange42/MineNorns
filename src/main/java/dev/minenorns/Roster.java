package dev.minenorns;

import com.mojang.serialization.Codec;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-dimension source of truth. The entity UUID changes on revival or moving an unloaded actor. */
final class Roster extends SavedData {
    record Row(Norn norn, UUID actor, Point position, Brain.State state, long revision) {
        NornEntity loaded(ServerLevel level) {
            return actor != null && level.getEntity(actor) instanceof NornEntity entity ? entity : null;
        }

        Entry snapshot(ServerLevel level) {
            var entity = loaded(level);
            String phase = !norn.alive() ? "DEAD" : entity == null ? "UNLOADED"
                    : norn.determined() ? state.phase().name() : "FREE";
            return new Entry(norn, entity == null ? position : entity.point(), phase, revision,
                    entity == null ? -1 : state.activeNode());
        }
    }

    // One string per record stays well below NBT's string length limit, even with multibyte dialogue.
    private static final SavedDataType<Roster> TYPE = new SavedDataType<>(MineNorns.id("roster"),
            Roster::new, Codec.STRING.listOf().fieldOf("norns_v1").codec()
                    .xmap(Roster::read, Roster::write), DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
    private final Map<UUID, Row> rows = new LinkedHashMap<>();

    static Roster of(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    private static Roster read(List<String> data) {
        Roster roster = new Roster();
        for (String line : data) {
            Row row = Packets.JSON.fromJson(line, Row.class);
            roster.rows.put(row.norn.id(), row);
        }
        return roster;
    }

    private List<String> write() {
        return rows.values().stream().map(Packets.JSON::toJson).toList();
    }

    List<Entry> entries(ServerLevel level) {
        return rows.values().stream().map(row -> row.snapshot(level)).toList();
    }

    int size() { return rows.size(); }
    Row get(UUID id) { return rows.get(id); }

    void put(Row row) {
        if (!row.equals(rows.put(row.norn.id(), row))) setDirty();
    }

    void remove(UUID id) {
        rows.remove(id);
        setDirty();
    }
}
