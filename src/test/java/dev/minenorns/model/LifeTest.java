package dev.minenorns.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static dev.minenorns.model.Ritual.When.*;
import static org.junit.jupiter.api.Assertions.*;

class LifeTest {
    private static final Point HOME = new Point(3, 70, 5);
    private static final Ritual VISIT = new Ritual("Open the bakery", MORNING, HOME, true);

    @Test
    void periodsCoverEachDayStartingAtDawn() {
        var periods = List.of(MORNING, AFTERNOON, EVENING, NIGHT);
        for (int i = 0; i < periods.size(); i++) {
            for (long day : List.of(-1L, 0L, 4_000_000L)) {
                for (int edge : List.of(0, 5_999)) {
                    long clock = day * 24_000 + i * 6_000 + edge;
                    assertTrue(ANYTIME.includes(clock));
                    assertEquals(List.of(periods.get(i)), periods.stream().filter(w -> w.includes(clock)).toList());
                }
            }
        }
    }

    @Test
    void profileKeepsItsBriefAcrossDeathAndRevival() {
        var rituals = new ArrayList<>(List.of(VISIT, new Ritual("Meet people", ANYTIME, null, false)));
        var npc = profile(new Life("Feed the town", "Never sell stale bread", rituals));
        rituals.clear();
        assertEquals(2, npc.life().rituals().size());
        assertThrows(UnsupportedOperationException.class, () -> npc.life().rituals().clear());
        assertEquals("", Rules.validate(npc));
        assertEquals(npc.life(), npc.withLife(false).life());
        assertEquals(npc, npc.withLife(false).withLife(true));
    }

    @Test
    void validatesBriefAndRitualsFromTheClient() {
        assertEquals("", Rules.validate(profile(Life.EMPTY)));
        for (var life : List.of(
                new Life("a".repeat(Life.MAX_GOAL + 1), "", List.of()),
                new Life("", "a".repeat(Life.MAX_BOUNDARY + 1), List.of()),
                new Life("two\nlines", "", List.of()),
                new Life("", "§a", List.of()),
                new Life("", "", Collections.nCopies(Life.MAX_RITUALS + 1, VISIT)))) {
            assertEquals("minenorns.msg.life", Rules.validate(profile(life)));
        }
        for (var ritual : List.of(
                new Ritual(null, MORNING, HOME, false),
                new Ritual("  ", MORNING, HOME, true),
                new Ritual("x".repeat(Ritual.MAX_PURPOSE + 1), EVENING, HOME, false),
                new Ritual("un\nsafe", MORNING, HOME, true),
                new Ritual("Visit", null, HOME, true),
                new Ritual("Visit", AFTERNOON, null, true))) {
            assertEquals("minenorns.msg.life", Rules.validate(profile(new Life("", "", List.of(ritual)))));
        }
    }

    private static Norn profile(Life life) {
        return new Norn(UUID.randomUUID(), "Iris", "alex", "Female", HOME, false, 12,
                List.of(), List.of(), true, new Excursion(false, 0, 0, false, HOME, 0),
                List.of(), "A baker", life);
    }
}
