package dev.minenorns.client.ui;

import dev.minenorns.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlannerTest {
    private static final Point HOME = new Point(2, 64, 6), LAKE = new Point(-8, 60, 12);
    private NornDraft profile() {
        return new NornDraft(new Norn(UUID.randomUUID(), "Dolores", "alex", "女", HOME, false, 12,
                List.of(), List.of(), true, new Excursion(false, 12000, 8, false, HOME, 200)));
    }

    @Test
    void suggestedNamesCanBeSavedImmediatelyWithoutClashingWithExistingPins() throws Exception {
        var map = new AtlasDraft(profile(), Atlas.EMPTY);
        map.add(LAKE, "Landmark 1", true);
        map.add(HOME, "LANDMARK 3", false);
        var next = map.add(new Point(-6, 60, 10), map.nextName("Landmark"), true);
        assertEquals("Landmark 2", next.name());
        assertEquals("Landmark 4", map.nextName("Landmark"));
        assertTrue(Rules.validAtlas(map.changes(), null));
    }

    @Test
    void anchoredZoomAndPanningKeepNegativeBlockCoordinates() {
        var c = new PlannerCamera();
        c.resize(18, 30, 551, 275);
        c.center(LAKE);
        double x = c.worldX(64), z = c.worldZ(204);
        c.zoom(64, 204, 2);
        assertEquals(x, c.worldX(64), 1e-8);
        assertEquals(z, c.worldZ(204), 1e-8);
        var px = c.screenX(-11);
        c.pan(17, 0);
        assertEquals(px + 17, c.screenX(-11));
        assertEquals(-11, (int)Math.floor(c.worldX(c.screenX(-11))));
    }

    @Test
    void standaloneWorldPlaceCanLaterBecomePersonalAndRetainItsIdentity() throws Exception {
        var draft = profile();
        var map = new AtlasDraft(draft, Atlas.EMPTY);
        var pin = map.add(LAKE, "甜水湖", true);
        pin.tags = "写生，钓鱼";
        var original = map.changes();
        assertTrue(Rules.validAtlas(original, null));
        assertFalse(original.places().getFirst().known());
        assertTrue(draft.build().route().isEmpty());

        map.remember(pin);
        pin.move(new Point(-7, 60, 11));
        pin.name("甜水湖畔");
        var linked = map.changes();
        var norn = draft.build();
        assertTrue(Rules.validAtlas(linked, norn));
        var site = linked.places().getFirst();
        assertEquals(original.places().getFirst().id(), site.id());
        assertEquals(norn.route().getFirst().point(), site.point());
        assertEquals(Landmark.Link.MEMORY, site.link());
        assertEquals(List.of("写生", "钓鱼"), site.activities());
        var again = new AtlasDraft(new NornDraft(norn), linked);
        assertNull(again.changes());
        map.unpublish(pin);
        assertNull(map.changes());
        assertEquals(norn, draft.build());
    }

    @Test
    void unnamedPersonalMarkerIsLocatedForCorrectionInsteadOfBeingDropped() {
        var map = new AtlasDraft(profile(), Atlas.EMPTY);
        var pin = map.add(LAKE, "   ", false);
        var failure = assertThrows(NornDraft.Invalid.class, map::changes);
        assertEquals("place", failure.getMessage());
        assertSame(pin, map.pins.get(failure.row));
        assertEquals(12, map.radius());
    }

    @Test
    void formerHomeSurvivesAsWorldPlaceAndInvalidTagsCannotBeSent() throws Exception {
        var draft = profile();
        var map = new AtlasDraft(draft, Atlas.EMPTY);
        map.home.name("Old house");
        map.publish(map.home);
        var lake = map.add(LAKE, "Lake house", true);
        map.makeHome(lake);
        var places = map.changes().places();
        assertEquals(HOME, places.getFirst().point());
        assertEquals(Landmark.Link.NONE, places.getFirst().link());
        assertEquals(Landmark.Link.HOME, places.getLast().link());
        assertEquals(LAKE, draft.build().home());
        lake.tags = "1,2,3,4,5";
        assertThrows(NornDraft.Invalid.class, map::changes);
        lake.tags = "";
        lake.name("OLD HOUSE");
        assertThrows(NornDraft.Invalid.class, map::changes);
    }
}
