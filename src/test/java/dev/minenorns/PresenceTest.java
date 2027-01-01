package dev.minenorns;

import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.Point;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PresenceTest {
    private final Point stand = new Point(0, 64, 0);
    private final Vec3 eyes = new Vec3(.5, 65.6, .5);

    @Test void panoramaLooksBothWaysWithoutTurningAwayFromTheChosenView() {
        var landscape = new Place(Site.OUTLOOK, new Point(0, 65, -1), stand, 0);
        var left = Presence.gaze(landscape, eyes, Vec3.ZERO, 33);
        var right = Presence.gaze(landscape, eyes, Vec3.ZERO, 99);
        assertTrue(left.z < eyes.z && right.z < eyes.z);
        assertTrue((left.x - eyes.x) * (right.x - eyes.x) < 0);
        assertTrue(left.distanceTo(right) > 5);
    }

    @Test void studyKeepsTheGazeInsideTheTargetBlockEvenLookingStraightDown() {
        var place = new Place(Site.FLOWERS, new Point(1, 64, 0), stand, 1);
        for (var target : new Vec3[]{new Vec3(1.5, 64.5, .5), new Vec3(.5, 64.5, .5)}) {
            for (int age = 0; age < 360; age++) {
                Vec3 aim = Presence.gaze(place, eyes, target, age);
                assertTrue(aim.distanceTo(target) < .5);
            }
        }
    }
}
