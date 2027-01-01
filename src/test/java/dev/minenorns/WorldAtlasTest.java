package dev.minenorns;

import dev.minenorns.model.*;
import dev.minenorns.model.Landmark.Link;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WorldAtlasTest {
    static final Point HOME = new Point(8, 64, -21);
    static final Point LAKE = new Point(46, 64, -21);
    final UUID owner = UUID.randomUUID(), guest = UUID.randomUUID(), guide = UUID.randomUUID();
    final Norn npc = new Norn(owner, "Dolores", "alex", "Female", HOME, false, 64,
            List.of(new Stop(0, LAKE, "甜水湖")), List.of(), true, new Excursion(false, 0, 0, false, HOME, 0));
    final Landmark home = new Landmark(UUID.randomUUID(), "Dolores的家", HOME, true, Link.HOME, List.of());
    final Landmark lake = new Landmark(UUID.randomUUID(), "甜水湖", LAKE, false, Link.NONE, List.of("写生", "钓鱼"));
    final WorldAtlas atlas = new WorldAtlas(() -> {});

    @Test void anEmptyWorldCanHaveARegistryAndSurviveRemovingItsOnlyResident() {
        var roster = new Roster();
        roster.atlas.commit(null, new Atlas(0, List.of(lake)));
        roster = reload(roster);
        assertEquals(List.of(lake), roster.editorAtlas().places());
        roster.put(new Roster.Row(npc, null, HOME, new dev.minenorns.brain.Brain().state(), 1));
        roster.atlas.commit(npc, new Atlas(1, List.of(home, lake.withKnowledge(true, Link.MEMORY))));
        roster = reload(roster);
        assertTrue(roster.atlas.destinations(owner).isEmpty());
        assertEquals(HOME, roster.get(owner).norn().home());
        assertEquals("甜水湖", roster.get(owner).norn().route().getFirst().place());
        assertEquals(Link.HOME, roster.editorAtlas().places().getFirst().link());
        assertEquals(2, roster.atlas.destinations(guest).size());
        assertTrue(roster.atlas.destinations(guest).stream().allMatch(p -> p.point() == null));
        assertTrue(roster.atlas.ask(guest, owner, home.id()));
        assertEquals(HOME, roster.atlas.destinations(guest).getFirst().point());
        roster.remove(owner);
        roster = reload(roster);
        assertEquals(0, roster.size());
        assertEquals(2, roster.editorAtlas().places().size());
        assertNull(roster.atlas.source(owner, home.id()));
        assertEquals(WorldAtlas.Source.RESIDENT, roster.atlas.source(guest, home.id()));
        assertEquals(Link.NONE, roster.atlas.editor(guest).places().getFirst().link());
    }

    private Roster reload(Roster roster) {
        var data = Roster.CODEC.encodeStart(NbtOps.INSTANCE, roster).getOrThrow();
        return Roster.CODEC.parse(NbtOps.INSTANCE, data).getOrThrow();
    }

    @Test void aRealWitnessCanGiveDirectionsButCannotCreateADailyMemoryOrAVirtualVisit() {
        atlas.commit(npc, new Atlas(0, List.of(home, lake)));
        assertEquals(List.of("写生", "钓鱼"), atlas.destinations(owner).getFirst().activities());
        assertNull(atlas.destinations(owner).getFirst().point());
        assertFalse(atlas.ask(owner, guide, lake.id()));
        assertFalse(atlas.ask(owner, owner, lake.id()));
        assertTrue(PlaceTalk.reply(atlas, npc, HOME, "你知道甜水湖在哪里吗？", "").contains("不知道"));
        assertTrue(atlas.discover(guide, lake.id(), true));
        assertEquals(1, atlas.editor(owner).revision());
        assertTrue(atlas.ask(owner, guide, lake.id()));
        assertFalse(atlas.ask(owner, guide, lake.id()));
        assertEquals(LAKE, atlas.destinations(owner).getFirst().point());
        String question = "你知道甜水湖在哪里吗？";
        assertTrue(PlaceTalk.reply(atlas, npc, HOME, question, "").contains("东边"));
        assertTrue(PlaceTalk.reply(atlas, npc, HOME, "你怎么知道？", question).contains("村民"));
        String answer = PlaceTalk.reply(atlas, npc, HOME, "去哪里可以写生？", "");
        assertTrue(answer.contains("甜水湖"));
        assertTrue(PlaceTalk.reply(atlas, npc, HOME, "你是怎么知道的？", answer).contains("村民"));
        assertTrue(PlaceTalk.reply(atlas, npc, HOME, "你去过甜水湖吗？", "").contains("不记得"));
        atlas.discover(owner, lake.id(), false);
        assertTrue(atlas.visited(owner, lake.id()));
        assertEquals(WorldAtlas.Source.VILLAGER, atlas.source(owner, lake.id()));
        atlas.forget(owner, false);
        assertNull(atlas.destinations(owner).getFirst().point());
        assertEquals(Link.HOME, atlas.editor(owner).places().getFirst().link());
    }

    @Test void movingDeletesStaleBearingsButChangingANameDoesNot() {
        atlas.commit(null, new Atlas(0, List.of(lake)));
        atlas.discover(guide, lake.id(), true);
        var renamed = new Landmark(lake.id(), "镇外的湖", LAKE, false, Link.NONE, List.of("写生"));
        atlas.commit(null, new Atlas(1, List.of(renamed)));
        assertEquals(WorldAtlas.Source.DISCOVERY, atlas.source(guide, lake.id()));
        var moved = new Landmark(lake.id(), renamed.name(), HOME, false, Link.NONE, renamed.activities());
        atlas.commit(null, new Atlas(2, List.of(moved)));
        assertFalse(atlas.ask(owner, guide, lake.id()));
        assertEquals("atlas.stale", atlas.check(null, new Atlas(1, List.of())));
        assertEquals(List.of(moved), atlas.places());
    }

    @Test void malformedLinksAndOverlappingNamesAreRejectedBeforeMakingChanges() {
        assertFalse(Rules.validAtlas(new Atlas(0, List.of(home)), null));
        assertFalse(Rules.validAtlas(new Atlas(0, List.of(lake.withKnowledge(true, Link.HOME))), npc));
        assertFalse(Rules.validAtlas(new Atlas(0, List.of(lake.withKnowledge(false, Link.MEMORY))), npc));
        assertFalse(Rules.validAtlas(new Atlas(0, List.of(lake,lake)), npc));
        var duplicate = new Landmark(UUID.randomUUID(), lake.name(), HOME, false, Link.NONE, List.of());
        assertFalse(Rules.validAtlas(new Atlas(0, List.of(lake, duplicate)), npc));
        var data = new Atlas(0, List.of(home, lake.withKnowledge(true, Link.MEMORY)));
        Edit edit = new Edit("save", npc, 1).withAtlas(data);
        assertEquals("", Packets.validate(edit));
        assertEquals(edit, Packets.JSON.fromJson(Packets.JSON.toJson(edit), Edit.class));
        var plain = new Norn(owner, npc.name(), "alex", "Female", HOME, false, 64,
                List.of(), List.of(), true, npc.event());
        atlas.commit(npc, data);
        assertEquals("atlas.invalid", atlas.check(plain, null));
        assertEquals("", atlas.check(plain, new Atlas(1, List.of(home, lake))));
    }
}
