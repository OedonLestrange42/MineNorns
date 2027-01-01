package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Life;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Ritual;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Stop;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RosterTest {
    private static final Point HOME = new Point(12, 64, 65);
    private static final Point STORE = new Point(8, 64, 65);

    private static Roster.Row legacy(String name, boolean alive) {
        Norn norn = new Norn(UUID.randomUUID(), name, "alex", "Female", HOME, true, 12,
                List.of(new Stop(100, HOME), new Stop(300, STORE, "杂货店")), List.of("Hello"), alive,
                new Excursion(true, 20, 8, true, STORE, 200), List.of(new ScriptNode("walk", 0, 0, STORE)),
                "A painter", new Life("Collect supplies", "Avoid wolves",
                List.of(new Ritual("Shop", Ritual.When.AFTERNOON, STORE, true))));
        var state = new Brain.State(Brain.Phase.OUTBOUND, 2, 1100, null, new Brain.ScriptState(2, 600, 80));
        return new Roster.Row(norn, alive ? UUID.randomUUID() : null, STORE, state, 3);
    }

    private static CompoundTag legacySave(Roster.Row... rows) {
        var save = new CompoundTag();
        var profiles = new ListTag();
        for (var row : rows) profiles.add(StringTag.valueOf(Packets.JSON.toJson(row)));
        save.put("norns_v1", profiles);
        return save;
    }

    private static Roster load(CompoundTag data) {
        return Roster.CODEC.parse(NbtOps.INSTANCE, data).getOrThrow();
    }

    private static CompoundTag save(Roster roster) {
        return (CompoundTag) Roster.CODEC.encodeStart(NbtOps.INSTANCE, roster).getOrThrow();
    }

    @Test
    void manualGraphChangesSurviveWorldSaveWithoutReplacingTheProfile() {
        var actor = legacy("Dolores", true);
        UUID id = actor.norn().id();
        var roster = load(legacySave(actor));
        var row = roster.get(id);
        var agent = roster.agent(id, 500, 500);
        roster.setDirty(false);
        agent.dolores().editNetwork(new NetworkEdit(id, List.of(
                new NetworkEdit.Change("rain*exposed", "HOME", null, .375),
                new NetworkEdit.Change("danger", "HOME", .89, .725))));
        assertTrue(roster.isDirty());
        var restored = load(save(roster));
        assertEquals(row, restored.get(id));
        assertEquals(agent.snapshot().network(), restored.agent(id, 500, 500).snapshot().network());
    }

    @Test
    void legacyMigrationKeepsOneIncarnationAndClearsAllScriptsOnce() {
        var other = legacy("Dolores II", true);
        var dead = legacy("德洛丽丝", false);
        var actor = legacy("Dolores", true);
        var duplicate = legacy("DOLORES ABERNATHY", true);
        var roster = load(legacySave(other, dead, actor, duplicate));
        assertTrue(roster.isDirty());
        assertEquals(1, roster.size());
        assertNull(roster.get(other.norn().id()));
        var selected = roster.get(actor.norn().id());
        assertEquals(actor.actor(), selected.actor());
        assertEquals(actor.position(), selected.position());
        assertEquals(4, selected.revision());
        assertNull(selected.state().script());
        Norn profile = selected.norn();
        assertEquals(actor.norn().backstory(), profile.backstory());
        assertEquals(actor.norn().life().goal(), profile.life().goal());
        assertEquals(List.of(new Stop(300, STORE, "杂货店")), profile.route());
        assertFalse(profile.determined());
        assertFalse(profile.event().enabled());
        assertTrue(profile.tree().isEmpty());
        assertTrue(profile.life().rituals().isEmpty());
        var data = save(roster);
        var retired = data.getListOrEmpty("retired_v1");
        assertEquals(3, retired.size());
        for (int i = 0; i < retired.size(); i++) {
            var archived = Packets.JSON.fromJson(retired.getString(i).orElseThrow(), Norn.class);
            assertFalse(archived.alive());
            assertTrue(archived.tree().isEmpty());
        }
        var again = load(data);
        assertEquals(selected, again.get(profile.id()));
        assertEquals(3, save(again).getListOrEmpty("retired_v1").size());
    }

    @Test
    void noImplicitResurrectionOrSubstitutionForMissingDolores() {
        var other = legacy("Clara", true);
        var roster = load(legacySave(other));
        assertEquals(0, roster.size());
        assertThrows(IllegalArgumentException.class, () -> roster.put(other));
        var dead = legacy(" Dolores ", false);
        var loaded = load(legacySave(dead));
        assertFalse(loaded.get(dead.norn().id()).norn().alive());
        assertThrows(IllegalArgumentException.class, () -> loaded.put(legacy("Dolores", true)));
        loaded.remove(dead.norn().id());
        assertEquals(0, load(save(loaded)).size());
    }

    @Test
    void legacyMemoryAndGraphSurviveRebindingInSeparateNbtFields() {
        var actor = legacy("Dolores", true);
        UUID id = actor.norn().id();
        var data = legacySave(actor);
        var minds = new ListTag();
        minds.add(StringTag.valueOf("""
                {"id":"%s","state":{"fatigue":42,"fear":11}}
                """.formatted(id)));
        data.put("agents_v2", minds);
        var roster = load(data);
        var agent = roster.agent(id, 100, 100);
        assertEquals(42, agent.fatigue());
        agent.dolores().suspend(18_000, true, false);
        var graph = agent.snapshot().network();
        assertEquals(1, graph.nights());
        roster.put(new Roster.Row(roster.get(id).norn().withLife(false), null, HOME, new Brain().state(), 5));
        var saved = save(roster);
        assertFalse(saved.getListOrEmpty("agents_v2").getString(0).orElseThrow().contains("\"network\""));
        assertTrue(saved.getByteArray("semantic_v1").orElseThrow().length > 0);
        var restored = load(saved).agent(id, 100, 100);
        assertEquals(42, restored.fatigue());
        restored.dolores().suspend(18_100, true, false);
        assertEquals(graph, restored.snapshot().network());
        saved.putByteArray("semantic_v1", new byte[] {'{'});
        assertEquals(42, load(saved).agent(id, 100, 100).fatigue());
    }
}
