package dev.minenorns.client.ui;

import dev.minenorns.client.ui.PlannerTerrain.Bounds;
import dev.minenorns.client.ui.PlannerTerrain.Stamp;
import org.junit.jupiter.api.Test;

import static java.lang.Integer.MAX_VALUE;
import static java.lang.Integer.MIN_VALUE;
import static org.junit.jupiter.api.Assertions.*;

class PlannerTerrainTest {
    @Test void boundsCoverWholeVisibleChunksAcrossTheOriginWithoutAnExtraEdge() {
        assertEquals(new Bounds(-1, -1, 0, 0), Bounds.of(0, 0, 16, 16));
        assertEquals(new Bounds(-2, -2, -1, -1), Bounds.of(-16, -16, 16, 16));
        assertEquals(new Bounds(-1, 0, 1, 1), Bounds.of(8, 16, 8.25, 13));
        var west = Bounds.of(-32, 32, 32, 32);
        assertTrue(west.overlaps(-64, 0));
        assertFalse(west.overlaps(0, 0));
        assertFalse(west.overlaps(-128, 0));
        assertFalse(west.overlaps(-64, 64));
    }

    @Test void aTileCanNeverReappearAfterASliceChangeUnloadOrReplacementAtTheSameCoordinates() {
        Object loaded = new Object();
        var cache = new Stamp(loaded, 64, 5);
        assertTrue(cache.matches(loaded, 64));
        assertFalse(cache.matches(loaded, 65));
        assertFalse(cache.matches(loaded, MAX_VALUE));
        assertFalse(cache.matches(null, 64));
        Object replacement = new Object();
        assertFalse(cache.matches(replacement, 64));
        cache.clear();
        assertFalse(cache.matches(loaded, 64));
        assertFalse(cache.matches(null, 64));
        assertTrue(new Stamp(replacement, 64, 6).matches(replacement, 64));
    }

    @Test void inPlaceEditsAreResampledPeriodicallyAndClockRewindsInvalidateFreshness() {
        var cache = new Stamp(new Object(), MAX_VALUE, 900);
        assertFalse(cache.due(900));
        assertFalse(cache.due(939));
        assertTrue(cache.due(940));
        assertTrue(cache.due(899));
    }

    @Test void cutIncludesTheHeadSpaceButSkipsTheRoofAndNeverOverflowsInSurfaceMode() {
        assertEquals(85, PlannerTerrain.ceiling(85, MAX_VALUE));
        assertEquals(65, PlannerTerrain.ceiling(85, 64));
        assertEquals(61, PlannerTerrain.ceiling(61, 64));
        assertEquals(-21, PlannerTerrain.ceiling(80, -22));
    }

    @Test void shadowsContinueAcrossChunksAndNeverDarkenAnUnloadedNeighbour() {
        int flat = PlannerTerrain.shade(0x969696, 65, 65, 65, MAX_VALUE);
        assertEquals(flat, PlannerTerrain.shade(0x969696, 65, MIN_VALUE, MIN_VALUE, MAX_VALUE));
        assertTrue(PlannerTerrain.shade(0x969696, 65, 64, 65, MAX_VALUE) > flat);
        assertTrue(PlannerTerrain.shade(0x969696, 65, 65, 66, MAX_VALUE) < flat);
        assertTrue(PlannerTerrain.shade(0x969696, 65, 65, 65, 65) < flat);
        assertEquals(0xffffffff, PlannerTerrain.shade(0xffffff, 290, -18, -9, MAX_VALUE));
    }
}
