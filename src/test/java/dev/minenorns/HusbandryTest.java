package dev.minenorns;

import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HusbandryTest {
    private final Point crop = new Point(-16, 64, 15);

    @Test void searchesOnlyTheLocalRowAndAvoidsTheActorAndTheObservedPlant() {
        var here = new Point(-15, 64, 15);
        var targets = Husbandry.nearby(crop, here);
        assertEquals(11, targets.size());
        assertFalse(targets.contains(here));
        assertFalse(targets.contains(crop));
        assertTrue(targets.contains(new Point(-14, 64, 15)));
        assertTrue(targets.contains(new Point(-15, 64, 16)));
        assertTrue(targets.stream().allMatch(p -> p.y() == crop.y() && crop.distance(p) <= 2));
        assertEquals(targets.size(), targets.stream().distinct().count());
    }

    @Test void triesNearbyTilesFirstAndNeverReachesAcrossTheField() {
        var here = new Point(-14, 64, 15);
        var targets = Husbandry.nearby(crop, here);
        assertEquals(new Point(-15, 64, 15), targets.getFirst());
        var distances = targets.stream().map(here::distance).toList();
        assertEquals(distances.stream().sorted().toList(), distances);
        assertTrue(distances.getLast() <= 3);
        assertFalse(targets.contains(new Point(-18, 64, 15)));
        assertTrue(Husbandry.nearby(crop, new Point(-16, 68, 15)).isEmpty());
    }
}
