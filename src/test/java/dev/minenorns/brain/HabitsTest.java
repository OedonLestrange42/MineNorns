package dev.minenorns.brain;

import dev.minenorns.jev.Mind;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static dev.minenorns.brain.Brain.Action.*;
import static dev.minenorns.brain.Habits.Interest.*;
import static org.junit.jupiter.api.Assertions.*;

class HabitsTest {
    private static final Point HOME = new Point(10, 64, 10);
    private static final Point RANCH = new Point(10, 64, 76);

    private static Norn character(String story, int radius, ScriptNode... nodes) {
        var tree = List.of(nodes);
        assertEquals("", Scripts.validate(tree));
        return new Norn(new UUID(71, 4), "Reed", "alex", "neutral", HOME, false, radius,
                List.of(), List.of("Morning, friend.", "The horses are in the stable.", "Have a safe trip."),
                true, new Excursion(false, 0, 0, false, HOME, 0), tree, story);
    }

    private static Brain.Step think(Brain brain, Norn npc, long time, Sense sense) {
        return brain.tick(npc, HOME, 1000, time, 4, false, () -> true, Oracle.NONE, null, sense);
    }

    @Test
    void homeRangeContractsInRainAndAtNightButRespectsAuthoredStops() {
        var walker = new Habits(character("A rancher", 100, Scripts.create("sequence", 0, HOME),
                Scripts.create("walk", 1, RANCH), Scripts.create("wait", 1, RANCH)));
        assertEquals(14, walker.radius(0, false));
        assertEquals(5, walker.radius(3000, true));
        assertEquals(3, walker.radius(14000, false));
        assertFalse(walker.inside(RANCH, walker.radius(3000, false)));
        assertTrue(walker.atAllowedStop(new Point(11, 64, 76)));
        assertFalse(walker.atAllowedStop(new Point(11, 64, 65)));
        var guard = new Habits(character("An overnight deputy", 4));
        assertEquals(4, guard.radius(14000, false));
        assertFalse(guard.resting(14000));
        assertEquals(2, new Habits(character("Local", 2)).radius(0, false));
    }

    @Test
    void choicesRequirePerceptionAndVaryWithoutAnOracle() {
        var walker = new Habits(character("An excited guest", 12));
        for (int t = 0; t < 1000; t += 20)
            assertTrue(EnumSet.of(WATCH, REST).contains(walker.choose(t, 1000, false, false, false, false).interest()));
        var observed = EnumSet.noneOf(Habits.Interest.class);
        long greetedAt = -500, visitorAt = -500;
        for (int t = 0; t < 24000; t += 20) {
            var beat = walker.choose(t, 1000, true, true, true, true);
            observed.add(beat.interest());
            assertTrue(beat.ticks() >= 16);
            if (beat.interest() == NEIGHBOUR) {
                assertTrue(t - greetedAt >= 145);
                greetedAt = t;
            } else if (beat.interest() == VISITOR) {
                assertTrue(t - visitorAt >= 125);
                visitorAt = t;
            }
        }
        assertEquals(EnumSet.allOf(Habits.Interest.class), observed);
    }

    @Test
    void everydayWaitsAreDistinctFromScriptedConversations() {
        var h = new Habits(character("A bartender", 10, Scripts.create("priority", 0, HOME),
                Scripts.create("sequence", 1, HOME), Scripts.create("nearby", 2, HOME),
                Scripts.create("wait", 2, HOME), Scripts.create("say", 2, HOME), Scripts.create("listen", 2, HOME),
                Scripts.create("sequence", 1, HOME), Scripts.create("walk", 2, HOME),
                Scripts.create("wait", 2, HOME)));
        assertEquals(Habits.Trade.SERVICE, h.trade());
        assertFalse(h.everyday(3));
        assertFalse(h.everyday(5));
        assertTrue(h.everyday(7));
        assertTrue(h.everyday(8));
        assertTrue(h.everyday(-1));
    }

    @Test
    void offlineWhimVariesErrandsRespectsGuardsAndNeverRerollsMidWalk() {
        Point porch = new Point(14, 64, 11);
        var host = character("A traveller", 8, new ScriptNode("choose", 0, 100, null),
                Scripts.create("sequence", 1, HOME), Scripts.create("rain", 2, HOME),
                Scripts.create("say", 2, HOME), Scripts.create("walk", 1, porch), Scripts.create("walk", 1, RANCH));
        boolean sawPorch = false, sawRanch = false;
        for (int t = 0; t < 500; t += 10) {
            var brain = new Brain();
            var first = think(brain, host, t, Sense.NONE);
            assertEquals(WALK, first.action());
            sawPorch |= first.target().equals(porch);
            sawRanch |= first.target().equals(RANCH);
            assertEquals(first, think(brain, host, t + 5, Sense.NONE));
        }
        assertTrue(sawPorch && sawRanch);
    }

    @Test
    void offlineAnswerUsesTheTopicAndDoesNotRepeatAGreeting() {
        var lines = character("A stable keeper", 8).dialogue();
        assertEquals(1, DialogueChoice.pick("Where is the STABLE?", lines, -1));
        assertEquals(0, DialogueChoice.pick("Hello!", lines, -1));
        assertNotEquals(0, DialogueChoice.pick("Tell me more", lines, 0));
        assertEquals(-1, DialogueChoice.pick("", lines, 0));
        assertEquals(-1, DialogueChoice.pick("Morning", List.of(), -1));
    }

    @Test
    void onlyTheAddresseeAnswersGenericChatButTheCastCanStillHearSpecificCues() {
        Norn host = character("An innkeeper", 12, Scripts.create("sequence", 0, HOME),
                Scripts.create("heard", 1, HOME), new ScriptNode("emote", 1, 0, null, "face"),
                Scripts.create("reply", 1, HOME));
        var overheard = new Sense("Where are the horses?", 0, HOME, null, false, false, -1);
        assertEquals(WANDER, think(new Brain(), host, 100, overheard).action());
        var speaker = new Brain();
        assertEquals("face", think(speaker, host, 100, new Sense("Where are the horses?", 0, HOME, null, false)).effect().arg());
        assertEquals(2, think(speaker, host, 105, new Sense("Where are the horses?", 5, HOME, null, false)).line());
        assertEquals(0, think(speaker, host, 110, new Sense("Where are the horses?", 10, HOME, null, false)).line());
        assertEquals(WANDER, think(speaker, host, 115, new Sense("Where are the horses?", 15, HOME, null, false)).action());
        Norn witness = character("A guard", 12, Scripts.create("sequence", 0, HOME),
                new ScriptNode("heard", 1, 600, null, "horses"), Scripts.create("say", 1, HOME));
        assertEquals(1, think(new Brain(), witness, 100, overheard).line());
    }

    @Test
    void aSilentPauseInASequenceAllowsTheNextQuestionToPlay() {
        Norn host = character("A sheriff", 10, Scripts.create("priority", 0, HOME),
                Scripts.create("sequence", 1, HOME), Scripts.create("nearby", 2, HOME),
                Scripts.create("cooldown", 2, HOME), Scripts.create("say", 2, HOME),
                new ScriptNode("listen", 2, 45, null, "@13"),
                new ScriptNode("say", 2, 2, null), Scripts.create("listen", 2, HOME),
                Scripts.create("routine", 1, HOME));
        Brain brain = new Brain();
        assertEquals(1, think(brain, host, 100, Sense.NONE).line());
        assertEquals(0, think(brain, host, 105, Sense.NONE).line());
        assertEquals(2, think(brain, host, 150, Sense.NONE).line());
        assertEquals(0, think(brain, host, 155, Sense.NONE).line());
        assertEquals(WANDER, think(brain, host, 555, Sense.NONE).action());
    }

    @Test
    void failedErrandSkipsTheHandoffAndRetriesLater() {
        Norn host = character("A rancher", 12, Scripts.create("priority", 0, HOME),
                Scripts.create("sequence", 1, HOME), Scripts.create("walk", 2, RANCH),
                new ScriptNode("drop", 2, 0, null, "minecraft:bundle"), Scripts.create("routine", 1, HOME));
        Brain brain = new Brain();
        assertEquals(WALK, think(brain, host, 10, Sense.NONE).action());
        var blocked = think(brain, host, 215, Sense.NONE);
        assertEquals(WANDER, blocked.action());
        assertNull(blocked.effect());
        brain = new Brain(brain.state());
        assertEquals(WANDER, think(brain, host, 410, Sense.NONE).action());
        assertEquals(WALK, think(brain, host, 415, Sense.NONE).action());
    }

    @Test
    void aMovingPlayerCannotLureAFreeHostAwayFromHome() {
        var host = character("A gentle hostess", 8, Scripts.create("sequence", 0, HOME),
                new ScriptNode("emote", 1, 100, null, "approach"));
        Brain brain = new Brain();
        assertEquals(WALK, think(brain, host, 5,
                new Sense("", Long.MAX_VALUE, new Point(15, 64, 10), null, false)).action());
        assertEquals(WANDER, think(brain, host, 10,
                new Sense("", Long.MAX_VALUE, RANCH, null, false)).action());
    }

    @Test
    void lateResponsesCannotOverrideOperatorFreeze() {
        var mind = new Mind();
        mind.sync(0);
        mind.spoke(2, 100);
        mind.freeze(500);
        mind.setImpulse(new Mind.ImpulseSpec(Brain.Impulse.Kind.APPROACH, UUID.randomUUID(), RANCH, 200));
        assertTrue(mind.frozen());
        assertEquals(500, mind.impulse().until());
        mind.sync(1);
        assertFalse(mind.frozen());
        assertEquals(-1, mind.lastLine());
        assertEquals(0, mind.speechAfter());
    }
}
