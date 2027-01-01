package dev.minenorns.agent;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.minenorns.agent.Appetite.Food.*;
import static org.junit.jupiter.api.Assertions.*;

class AppetiteTest {
    private final AtomicInteger writes = new AtomicInteger();

    private Appetite hungry(int hunger) {
        return new Appetite(new Appetite.Snapshot(hunger, 0, 0, 0, null, null), writes::incrementAndGet);
    }

    @Test void hungerIncreasesWithActivityAndNewHostsHaveTimeToSettle() {
        var fresh = new Appetite(null, writes::incrementAndGet);
        assertTrue(fresh.hunger() >= 25 && fresh.hunger() < 45);
        assertTrue(fresh.options().isEmpty());
        assertFalse(fresh.eat("eat_bread", 0));
        var resting = hungry(43);
        var walking = hungry(43);
        for (long t = 0; t <= 200; t += 5) {
            resting.tick(t, false);
            walking.tick(t, true);
        }
        assertTrue(resting.options().isEmpty());
        assertEquals(3, walking.options().size());
        assertEquals(2, writes.get());
        assertEquals(45, walking.hunger());
        walking.tick(500_000, true);
        assertEquals(47, walking.hunger(), "No hunger spiral when returning to a loaded chunk");
    }

    @Test void preferenceRespondsToAuthoredTastesAndPreviousMeals() {
        var person = hungry(55);
        assertEquals("eat_apple", person.prefer("", ""));
        assertEquals("eat_carrot", person.prefer("Collect carrots", ""));
        assertEquals("eat_bread", person.prefer("", "喜欢烤面包"));
        assertTrue(person.eat("eat_apple", 0));
        assertTrue(person.describe().contains("apple"));
        assertEquals(15, person.hunger());
        assertEquals("", person.prefer("", ""));
        assertEquals(1, person.snapshot().stock().get(APPLE));
        assertEquals(2, person.snapshot().stock().get(BREAD));
        for (long t = 200; t <= 4000; t += 200) person.tick(t, true);
        assertNotEquals("eat_apple", person.prefer("", ""));
    }

    @Test void foodIsFiniteAndDawnRefillsOnlyMissingRations() {
        var person = hungry(90);
        assertTrue(person.offer(CARROT));
        assertTrue(person.offer(CARROT));
        assertFalse(person.offer(CARROT));
        assertFalse(person.offer(null));
        assertTrue(person.eat("eat_apple", 0));
        person.tick(400, false);
        assertTrue(person.eat("eat_apple", 400));
        for (long t = 600; t <= 4000; t += 200) person.tick(t, true);
        assertTrue(person.options().stream().noneMatch(o -> o.name().equals("eat_apple")));
        assertFalse(person.eat("eat_apple", 4000));
        person.tick(4005, 24000, false);
        assertEquals(2, person.snapshot().stock().get(APPLE));
        assertEquals(4, person.snapshot().stock().get(CARROT));
        assertTrue(person.eat("eat_apple", 4005));
        person.tick(4010, 24000, false);
        assertEquals(1, person.snapshot().stock().get(APPLE));
    }

    @Test void tinySaveRoundTripPreservesCooldownAndRejectsForgedKeys() {
        var person = hungry(100);
        for (String invalid : new String[]{null, "eat_diamond", "bread", "eat_bread(5)", "eat_bread\n"})
            assertFalse(person.eat(invalid, 0));
        assertEquals(0, writes.get());
        assertTrue(person.eat("eat_carrot", 0));
        assertFalse(person.eat("eat_bread", 1));
        var gson = new Gson();
        var reopened = new Appetite(gson.fromJson(gson.toJson(person.snapshot()), Appetite.Snapshot.class),
                writes::incrementAndGet);
        assertEquals(person.snapshot(), reopened.snapshot());
        reopened.tick(399, false);
        assertTrue(reopened.options().isEmpty());
        assertFalse(reopened.eat("eat_apple", 399));
        reopened.tick(400, false);
        assertTrue(reopened.eat("eat_apple", 400));
        var broken = new Appetite(new Appetite.Snapshot(120, 0, 0, 0, null, Map.of(APPLE, -9, CARROT, 100)),
                writes::incrementAndGet);
        assertEquals(100, broken.hunger());
        assertFalse(broken.eat("eat_apple", 0));
        assertEquals(4, broken.snapshot().stock().get(CARROT));
    }

    @Test void anEmptyPantryCanOnlyUseTheDonatedFoodOnce() {
        var empty = Map.of(APPLE, 0, BREAD, 0, CARROT, 0);
        var person = new Appetite(new Appetite.Snapshot(100, 0, 0, 0, null, empty), writes::incrementAndGet);
        assertTrue(person.options().isEmpty());
        assertEquals("", person.prefer("Bake bread", ""));
        assertTrue(person.offer(APPLE));
        assertEquals("eat_apple", person.options().getFirst().name());
        assertEquals("eat_apple", person.prefer("Bake bread", ""));
        assertFalse(person.eat("eat_bread", 0));
        assertTrue(person.eat("eat_apple", 0));
        person.tick(400, false);
        assertFalse(person.eat("eat_apple", 400));
        assertEquals(empty, person.snapshot().stock());
    }
}
