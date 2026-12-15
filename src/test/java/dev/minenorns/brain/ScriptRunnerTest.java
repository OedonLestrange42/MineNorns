package dev.minenorns.brain;

import com.google.gson.Gson;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;
import dev.minenorns.model.Stop;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static dev.minenorns.brain.Brain.Action.*;
import static dev.minenorns.brain.Brain.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

final class ScriptRunnerTest {
    private static final Point HOME = new Point(0, 64, 0);
    private static final Point WORK = new Point(20, 64, 0);
    private static final Point PARK = new Point(0, 64, 50);
    private static final Point LAKE = new Point(-30, 64, 0);
    private static final Excursion EVENT = new Excursion(true, 5000, 4, true, LAKE, 50);
    private static final Gson GSON = new Gson();

    private static Norn actor(boolean determined, List<ScriptNode> tree) {
        assertEquals("", Scripts.validate(tree));
        return new Norn(new UUID(1, 2), "Vale", "alex", "neutral", HOME, determined, 4,
                List.of(new Stop(1000, WORK)), List.of("Hello", "Goodbye"), true, EVENT, tree);
    }

    private static ScriptNode node(String kind, int depth) {
        return Scripts.create(kind, depth, PARK);
    }

    private static ScriptNode node(String kind, int depth, int value) {
        return new ScriptNode(kind, depth, value, null);
    }

    private static Brain reload(Brain brain) {
        return new Brain(GSON.fromJson(GSON.toJson(brain.state()), Brain.State.class));
    }

    @Test
    void oldSavesAndEmptyScriptsRunTheDefaultTree() {
        var json = GSON.toJsonTree(actor(true, List.of())).getAsJsonObject();
        json.remove("tree");
        Norn old = GSON.fromJson(json, Norn.class);
        Brain b = new Brain(GSON.fromJson("""
                {"phase":"ROUTINE","eventDay":0,"visitUntil":0}
                """, Brain.State.class));
        assertTrue(old.tree().isEmpty());
        assertEquals(-1, b.state().activeNode());
        assertEquals(new Brain.Step(WALK, WORK, ROUTINE), b.tick(old, HOME, 5100, 0, 1.0, true));
    }

    @Test
    void greetingResumesThroughReloadAndFallsBackToRoutine() {
        Norn npc = actor(true, Scripts.example(HOME));
        Brain b = new Brain();
        assertEquals(new Brain.Step(WALK, WORK, ROUTINE), b.tick(npc, HOME, 1000, 0, 8.01, false));
        assertEquals(new Brain.Step(IDLE, HOME, ROUTINE, 1), b.tick(npc, HOME, 1005, 5, 8.0, false));
        assertEquals(3, b.state().activeNode());
        b = reload(b);
        assertEquals(0, b.tick(npc, HOME, 1010, 10, 50.0, false).line());
        assertEquals(4, b.state().activeNode());
        b = reload(b);
        assertEquals(IDLE, b.tick(npc, HOME, 1209, 209, 50.0, false).action());
        assertEquals(4, b.state().activeNode());
        b.tick(npc, HOME, 1210, 210, 50.0, false);
        assertEquals(-1, b.state().activeNode());
        assertEquals(WALK, b.tick(npc, HOME, 1215, 215, 50.0, false).action());
    }

    @Test
    void nestedSelectorsKeepRunningChildAndUseDailyTime() {
        Norn npc = actor(false, List.of(
                node("selector", 0),
                    node("sequence", 1), node("rain", 2), node("say", 2, 2),
                    node("sequence", 1), node("after", 2, 1000), node("before", 2, 1200),
                        node("selector", 2), node("say", 3, 16), node("walk", 3),
                    node("routine", 1)));
        Brain b = new Brain();
        assertEquals(WANDER, b.tick(npc, HOME, 24999, 0, 1, false).action());
        assertEquals(new Brain.Step(WALK, PARK, FREE), b.tick(npc, HOME, 25000, 5, 1, false));
        assertEquals(9, b.state().activeNode());
        // Weather and time guards have changed, but this walk is already in progress.
        assertEquals(new Brain.Step(WALK, PARK, FREE), b.tick(npc, LAKE, 25200, 205, 1, true));
        assertEquals(IDLE, b.tick(npc, PARK, 25205, 210, 1, true).action());
        assertEquals(WANDER, b.tick(npc, PARK, 25210, 215, 1, false).action());
        assertEquals(2, b.tick(npc, PARK, 25215, 220, 1, true).line());
    }

    @Test
    void freeWanderExpiresAndCannotBypassDeterminedSafety() {
        var tree = List.of(node("sequence", 0), node("wander", 1, 50), node("home", 1));
        Norn free = actor(false, tree);
        Brain b = new Brain();
        assertEquals(WANDER, b.tick(free, PARK, 5100, 100, 1, true).action());
        b = reload(b);
        assertEquals(WANDER, b.tick(free, LAKE, 5100, 149, 1, true).action());
        assertEquals(new Brain.Step(WALK, HOME, FREE), b.tick(free, LAKE, 5100, 150, 1, true));
        assertEquals(2, b.state().activeNode());
        assertEquals(DEAD, b.tick(free.withLife(false), LAKE, 5100, 155, 1, true).phase());
        assertEquals(-1, b.state().activeNode());
        Norn fixed = actor(true, tree);
        assertEquals(new Brain.Step(WALK, WORK, ROUTINE), b.tick(fixed, HOME, 1000, 160, 1, false));
    }

    @Test
    void legitimateScriptedWalkAndWaitAreAnchoredAndCorrectable() {
        Norn npc = actor(true, List.of(node("sequence", 0), node("walk", 1),
                node("wait", 1, 300), node("home", 1)));
        Brain b = new Brain();
        assertEquals(new Brain.Step(WALK, PARK, ROUTINE), b.tick(npc, HOME, 1000, 0, 1, false));
        assertEquals(WALK, b.tick(npc, new Point(0, 64, 25), 1125, 125, 1, false).action());
        assertEquals(IDLE, b.tick(npc, PARK, 1250, 250, 1, false).action());
        assertEquals(2, b.state().activeNode());
        assertEquals(IDLE, b.tick(npc, PARK, 1500, 500, 1, false).action());
        assertEquals(new Brain.Step(CORRECT, WORK, ROUTINE), b.tick(npc, HOME, 1510, 510, 1, false));
        assertEquals(-1, b.state().activeNode());
        assertEquals(new Brain.Step(WALK, PARK, ROUTINE), b.tick(npc, WORK, 1520, 520, 1, false));
        assertEquals(1, b.state().activeNode());
        b.reset();
        assertEquals(-1, b.state().activeNode());
    }

    @Test
    void blockedWalkResetsToScheduledStop() {
        Norn npc = actor(true, List.of(node("sequence", 0), node("walk", 1)));
        Brain b = new Brain();
        b.tick(npc, HOME, 1000, 0, 1, false);
        assertEquals(new Brain.Step(CORRECT, WORK, ROUTINE), b.tick(npc, HOME, 1200, 200, 1, false));
        assertEquals(-1, b.state().activeNode());
    }

    @Test
    void eventHookOnlyGatesNewEligibleTripsAndUnlockInterruptsScript() {
        Norn npc = actor(true, List.of(node("sequence", 0), node("wait", 1, 800), node("say", 1)));
        AtomicInteger calls = new AtomicInteger();
        BooleanSupplier hook = () -> calls.incrementAndGet() == 2;
        Brain b = new Brain();
        b.tick(npc, HOME, 4999, 0, 4, true, hook);
        b.tick(npc, HOME, 5000, 5, 4.01, true, hook);
        b.tick(npc, HOME, 5001, 10, 4, false, hook);
        assertEquals(0, calls.get());
        assertEquals(IDLE, b.tick(npc, HOME, 5002, 15, 4, true, hook).action());
        assertEquals(1, b.state().activeNode());
        assertEquals(1, calls.get());
        assertEquals(new Brain.Step(WALK, LAKE, OUTBOUND), b.tick(npc, HOME, 5003, 20, 4, true, hook));
        assertEquals(-1, b.state().activeNode());
        b = reload(b);
        assertEquals(VISIT, b.tick(npc, LAKE, 5200, 215, 4, true, hook).phase());
        assertEquals(RETURN, b.tick(npc, LAKE, 5250, 265, 4, true, hook).phase());
        assertEquals(ROUTINE, b.tick(npc, WORK, 5500, 515, 4, true, hook).phase());
        b.tick(npc, WORK, 5505, 520, 4, true, hook);
        assertEquals(2, calls.get());
        assertEquals(1, b.state().activeNode());
        assertEquals(1320, b.state().script().until());
    }

    @Test
    void dialogueIsRateLimitedAndMemoryIsPerNpc() {
        Norn npc = actor(false, List.of(node("sequence", 0), node("say", 1), node("say", 1, 2)));
        Brain b = new Brain();
        assertEquals(1, b.tick(npc, HOME, 1000, 0, 1, false).line());
        assertEquals(0, b.tick(npc, HOME, 1005, 5, 1, false).line());
        assertEquals(2, b.state().activeNode());
        b = reload(b);
        assertEquals(0, b.tick(npc, HOME, 1039, 39, 1, false).line());
        assertEquals(2, b.tick(npc, HOME, 1040, 40, 1, false).line());
        assertEquals(0, b.tick(npc, HOME, 1045, 45, 1, false).line());
        assertEquals(-1, b.state().activeNode());
        assertEquals(0, b.tick(npc, HOME, 1050, 50, 1, false).line());
        assertEquals(1, new Brain().tick(npc, HOME, 1050, 50, 1, false).line());
    }

    @Test
    void choosePendingResumesAndFallsBack() {
        Norn npc = actor(false, List.of(
                new ScriptNode("choose", 0, 0, null, "What should you do?"),
                node("sequence", 1), node("rain", 2), node("home", 2),
                node("walk", 1)));
        AtomicInteger calls = new AtomicInteger();
        var pending = new Brain();
        Oracle waitOracle = (k, q, o) -> {
            calls.incrementAndGet();
            return null;
        };
        assertEquals(IDLE, pending.tick(npc, HOME, 1000, 0, 1, false, () -> true, waitOracle, null).action());
        assertEquals(0, pending.state().activeNode());
        assertEquals(IDLE, pending.tick(npc, HOME, 1020, 20, 1, false, () -> true, waitOracle, null).action());
        // Past 60-tick patience: falls back to selector (first child fails because !raining, second child walk runs).
        assertEquals(new Brain.Step(WALK, PARK, FREE),
                pending.tick(npc, HOME, 1060, 60, 1, false, () -> true, waitOracle, null));
        assertEquals(4, pending.state().activeNode());

        // Decisive oracle picks second child (walk), and subsequent ticks resume without asking again.
        calls.set(0);
        var b = new Brain();
        Oracle pickSecond = (k, q, o) -> {
            calls.incrementAndGet();
            return new double[] {0.1, 0.9};
        };
        assertEquals(new Brain.Step(WALK, PARK, FREE),
                b.tick(npc, HOME, 1000, 0, 1, false, () -> true, pickSecond, null));
        assertEquals(1, calls.get());
        assertEquals(4, b.state().activeNode());
        assertEquals(new Brain.Step(WALK, PARK, FREE),
                b.tick(npc, new Point(0, 64, 10), 1005, 5, 1, false, () -> true, pickSecond, null));
        assertEquals(1, calls.get());

        // UNAVAILABLE falls back to selector over children.
        var fallback = new Brain();
        assertEquals(new Brain.Step(WALK, PARK, FREE),
                fallback.tick(npc, HOME, 1000, 0, 1, false, () -> true, Oracle.NONE, null));
    }

    @Test
    void senseAndReplyUseOracleAndThresholds() {
        Norn senseNpc = actor(false, List.of(
                node("sequence", 0),
                new ScriptNode("sense", 1, 60, null, "The player seems friendly"),
                node("walk", 1)));
        assertEquals(new Brain.Step(WALK, PARK, FREE),
                new Brain().tick(senseNpc, HOME, 1000, 0, 1, false, () -> true, (k, q, o) -> new double[] {0.8, 0.2}, null));
        assertEquals(WANDER,
                new Brain().tick(senseNpc, HOME, 1000, 0, 1, false, () -> true, (k, q, o) -> new double[] {0.3, 0.7}, null).action());
        assertEquals(WANDER,
                new Brain().tick(senseNpc, HOME, 1000, 0, 1, false, () -> true, Oracle.NONE, null).action());

        Norn replyNpc = actor(false, List.of(node("sequence", 0), node("reply", 1)));
        assertEquals(2, new Brain().tick(replyNpc, HOME, 1000, 0, 1, false, () -> true,
                (k, q, o) -> new double[] {0.1, 0.8, 0.1}, null).line());
        assertEquals(0, new Brain().tick(replyNpc, HOME, 1000, 0, 1, false, () -> true,
                (k, q, o) -> new double[] {0.1, 0.2, 0.7}, null).line());

        Norn silentNpc = new Norn(new UUID(1, 2), "Vale", "alex", "neutral", HOME, false, 4,
                List.of(), List.of(), true, EVENT, List.of(node("sequence", 0), node("reply", 1)));
        AtomicInteger calls = new AtomicInteger();
        assertEquals(WANDER, new Brain().tick(silentNpc, HOME, 1000, 0, 1, false, () -> true, (k, q, o) -> {
            calls.incrementAndGet();
            return new double[] {1.0};
        }, null).action());
        assertEquals(0, calls.get());
    }
}
