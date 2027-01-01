package dev.minenorns;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.minenorns.agent.Agent;
import dev.minenorns.agent.SemanticNetwork;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Only the overworld can own a running profile. An actor UUID identifies one incarnation. */
final class Roster extends SavedData {
    record Row(Norn norn, UUID actor, Point position, Brain.State state, long revision) {
        NornEntity loaded(ServerLevel level) {
            return actor != null && level.getEntity(actor) instanceof NornEntity entity ? entity : null;
        }

        Entry snapshot(ServerLevel level) {
            var entity = loaded(level);
            String phase = !norn.alive() ? "DEAD" : entity == null ? "UNLOADED" : "FREE";
            var agent = Roster.of(level).agent;
            return new Entry(norn, entity == null ? position : entity.point(), phase, revision, -1,
                    agent == null ? null : agent.networkView());
        }
    }

    // Keep the old memory field readable. A separate UTF-8 byte array lets the graph grow
    // without hitting NBT's 65,535-byte modified-UTF limit for an individual string.
    private record PrivateState(UUID id, Agent.Snapshot state) {}
    private record Graph(UUID id, SemanticNetwork.Snapshot network) {}
    static final Codec<Roster> CODEC = RecordCodecBuilder.create(b -> b.group(
            Codec.STRING.listOf().fieldOf("norns_v1").forGetter(Roster::write),
            Codec.STRING.listOf().optionalFieldOf("agents_v2", List.of()).forGetter(Roster::writeAgents),
            Codec.STRING.listOf().optionalFieldOf("retired_v1", List.of()).forGetter(r -> r.retired),
            Codec.BYTE_BUFFER.lenientOptionalFieldOf("semantic_v1", ByteBuffer.allocate(0)).forGetter(Roster::writeGraph),
            Codec.BYTE_BUFFER.lenientOptionalFieldOf("atlas_v1", ByteBuffer.allocate(0)).forGetter(r -> r.atlas.save())
    ).apply(b, Roster::read));

    private static final class Storage {
        static final SavedDataType<Roster> TYPE = new SavedDataType<>(MineNorns.id("roster"),
                Roster::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
    }

    private Row active;
    private Agent agent;
    final WorldAtlas atlas = new WorldAtlas(this::setDirty);
    dev.minenorns.model.Atlas editorAtlas() { return atlas.editor(active == null ? null : active.norn().id()); }
    // These are inert character sheets, with no actor UUID, tree or running mind.
    private final List<String> retired = new ArrayList<>();

    static Roster of(ServerLevel level) {
        Roster roster = level.getDataStorage().computeIfAbsent(Storage.TYPE);
        if (level.dimension() != Level.OVERWORLD && roster.active != null) {
            roster.retire(roster.active.norn());
            roster.remove(roster.active.norn().id());
        }
        return roster;
    }

    private void retire(Norn norn) {
        retired.add(Packets.JSON.toJson(DoloresProfile.profile(norn).withLife(false)));
        setDirty();
    }

    private static Roster read(List<String> data, List<String> savedAgents, List<String> retired, ByteBuffer graph,
                               ByteBuffer atlas) {
        Roster roster = new Roster();
        roster.atlas.restore(atlas);
        roster.retired.addAll(retired);
        // In a duplicate legacy roster prefer a living Dolores, then retain save order.
        for (String line : data) {
            Row row = Packets.JSON.fromJson(line, Row.class);
            if (!DoloresProfile.matches(row.norn.name()) || roster.active != null
                    && (roster.active.norn.alive() || !row.norn.alive())) {
                roster.retire(row.norn);
                continue;
            }
            if (roster.active != null) roster.retire(roster.active.norn);
            Norn profile = DoloresProfile.profile(row.norn);
            if (!profile.equals(row.norn) || row.state == null || row.state.script() != null || row.state.leg() != null) {
                row = new Row(profile, row.actor, row.position, new Brain().state(), row.revision + 1);
                roster.setDirty();
            }
            roster.active = row;
        }
        if (roster.active == null) return roster;

        Agent.Snapshot memory = null;
        for (String line : savedAgents) {
            try {
                PrivateState saved = Packets.JSON.fromJson(line, PrivateState.class);
                if (saved != null && roster.get(saved.id()) != null && saved.state() != null) {
                    memory = durable(saved.state());
                    break;
                }
            } catch (RuntimeException invalid) {
                System.getLogger("minenorns").log(System.Logger.Level.WARNING, "Skipped a malformed agent record");
            }
        }
        if (graph.hasRemaining()) {
            try {
                Graph saved = Packets.JSON.fromJson(StandardCharsets.UTF_8.decode(graph.duplicate()).toString(), Graph.class);
                if (saved != null && roster.get(saved.id()) != null && saved.network() != null) {
                    if (memory == null) memory = new Agent.Snapshot(null, 0, 0);
                    memory = memory.withNetwork(saved.network());
                }
            } catch (RuntimeException invalid) {
                System.getLogger("minenorns").log(System.Logger.Level.WARNING, "Skipped a malformed semantic graph");
            }
        }
        roster.agent = new Agent(roster.active.norn, memory, roster::setDirty);
        return roster;
    }

    /** Never replay a legacy motor script, stale intention or rendezvous after migration or edits. */
    private static Agent.Snapshot durable(Agent.Snapshot saved) {
        return new Agent.Snapshot(saved.memory(), saved.fatigue(), saved.fear(), null,
                saved.social() == null ? null : saved.social().withoutPlan(), saved.appetite(), null,
                saved.network(), saved.pursuits());
    }

    private List<String> writeAgents() {
        return agent == null ? List.of() : List.of(Packets.JSON.toJson(
                new PrivateState(active.norn.id(), agent.snapshot().withNetwork(null))));
    }

    private ByteBuffer writeGraph() {
        if (agent == null) return ByteBuffer.allocate(0);
        Graph graph = new Graph(active.norn.id(), agent.snapshot().network());
        return ByteBuffer.wrap(Packets.JSON.toJson(graph).getBytes(StandardCharsets.UTF_8));
    }

    Agent agent(UUID id, long clock, long now) {
        if (get(id) == null) throw new IllegalStateException("Unknown profile");
        agent.sync(clock, now);
        return agent;
    }

    private List<String> write() {
        return active == null ? List.of() : List.of(Packets.JSON.toJson(active));
    }

    List<Entry> entries(ServerLevel level) {
        return active == null ? List.of() : List.of(active.snapshot(level));
    }

    int size() { return active == null ? 0 : 1; }
    Row get(UUID id) { return active != null && active.norn.id().equals(id) ? active : null; }

    void put(Row row) {
        if (active == null || active.norn != row.norn) {
            if (!DoloresProfile.matches(row.norn.name()) || active != null && get(row.norn.id()) == null)
                throw new IllegalArgumentException("Only Dolores can own this roster");
            Agent previous = agent;
            if (previous != null) previous.mind().invalidate();
            agent = new Agent(row.norn, previous == null ? null : durable(previous.snapshot()), this::setDirty);
            if (previous != null && previous.mind().frozen()) agent.mind().freeze(previous.mind().impulse().until());
        }
        if (!row.equals(active)) setDirty();
        active = row;
    }

    void remove(UUID id) {
        if (get(id) == null) return;
        atlas.forget(id, true);
        if (agent != null) agent.mind().invalidate();
        active = null;
        agent = null;
        setDirty();
    }
}
