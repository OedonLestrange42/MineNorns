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

    @Test
    void physicalActionAndSceneSenseNodesWork() {
        Norn npc = actor(false, List.of(
                node("sequence", 0),
                new ScriptNode("heard", 1, 100, null, "whiskey"),
                new ScriptNode("player_item", 1, 8, null, "Tin Can"),
                new ScriptNode("hold", 1, 0, null, "minecraft:honey_bottle|Rye Whiskey"),
                new ScriptNode("drop", 1, 0, null, "minecraft:iron_nugget|Tin Can"),
                new ScriptNode("emote", 1, 20, null, "crouch"),
                new ScriptNode("emote", 1, 40, null, "approach"),
                new ScriptNode("mount", 1, 6, null, ""),
                new ScriptNode("dismount", 1, 0, null, "")));

        Point playerPos = new Point(5, 64, 0);
        Sense active = new Sense("Got any Rye whiskey?", 10, playerPos, (r, q) -> q.equals("Tin Can") && r >= 8, false);
        Sense stale = new Sense("Got any Rye whiskey?", 101, playerPos, (r, q) -> true, false);
        assertEquals(WANDER, new Brain().tick(npc, HOME, 1000, 0, 1, false, () -> true, Oracle.NONE, null, stale).action());

        Brain b = new Brain();
        // Tick 0: heard & player_item pass -> hold emits effect at node 3.
        Brain.Step s0 = b.tick(npc, HOME, 1000, 0, 1, false, () -> true, Oracle.NONE, null, active);
        assertEquals(new Brain.Effect("hold", "minecraft:honey_bottle|Rye Whiskey", 0), s0.effect());
        assertEquals(3, b.state().activeNode());

        // Tick 5: hold finishes -> drop emits effect at node 4.
        Brain.Step s1 = b.tick(npc, HOME, 1005, 5, 1, false, () -> true, Oracle.NONE, null, active);
        assertEquals(new Brain.Effect("drop", "minecraft:iron_nugget|Tin Can", 0), s1.effect());
        assertEquals(4, b.state().activeNode());

        // Tick 10: drop finishes -> emote crouch holds for 20 ticks (until 30).
        Brain.Step s2 = b.tick(npc, HOME, 1010, 10, 1, false, () -> true, Oracle.NONE, null, active);
        assertEquals(new Brain.Effect("emote", "crouch", 20), s2.effect());
        assertEquals(5, b.state().activeNode());

        // Tick 30: crouch expires -> approach walks toward playerPos (5, 64, 0).
        Brain.Step s3 = b.tick(npc, HOME, 1030, 30, 1, false, () -> true, Oracle.NONE, null, active);
        assertEquals(WALK, s3.action());
        assertEquals(playerPos, s3.target());
        assertEquals(new Brain.Effect("emote", "face", 0), s3.effect());

        // Tick 35: arrived near playerPos (distance <= 2.2) -> approach succeeds -> mount emits effect.
        Brain.Step s4 = b.tick(npc, new Point(4, 64, 0), 1035, 35, 1, false, () -> true, Oracle.NONE, null, active);
        assertEquals(new Brain.Effect("mount", "", 6), s4.effect());

        // Tick 40: now riding=true -> mount succeeds immediately -> dismount emits effect.
        Sense riding = new Sense("Got any Rye whiskey?", 50, playerPos, (r, q) -> true, true);
        Brain.Step s5 = b.tick(npc, new Point(4, 64, 0), 1040, 40, 1, false, () -> true, Oracle.NONE, null, riding);
        assertEquals(new Brain.Effect("dismount", "", 0), s5.effect());
    }

    @Test
    void priorityListenAndCooldownProvideRpgWaitingAndAutonomousReturn() {
        Norn npc = new Norn(new UUID(2, 3), "Sheriff", "alex", "male", HOME, false, 16,
                List.of(),
                List.of("Opening pitch.", "Still waiting.", "Are you in or out?", "Suit yourself."),
                true, EVENT,
                List.of(
                        new ScriptNode("priority", 0, 0, null, ""),
                        new ScriptNode("sequence", 1, 0, null, ""),
                        new ScriptNode("nearby", 2, 8, null, ""),
                        new ScriptNode("cooldown", 2, 1000, null, "12"),
                        new ScriptNode("say", 2, 1, null, ""),
                        new ScriptNode("listen", 2, 300, null, "2,3@10"),
                        new ScriptNode("sequence", 1, 0, null, ""),
                        new ScriptNode("walk", 2, 0, WORK, "")
                ));
        Brain b = new Brain();

        // No player nearby -> autonomous patrol to WORK.
        assertEquals(new Brain.Step(WALK, WORK, FREE), b.tick(npc, HOME, 1000, 0, 20.0, false));

        // Player walks close -> priority preempts patrol and says opening pitch.
        Brain.Step pitch = b.tick(npc, HOME, 1010, 10, 5.0, false);
        assertEquals(1, pitch.line());
        assertEquals(IDLE, pitch.action());

        // Next tick enters listen (faces player, no repeat of line 1).
        Brain.Step wait0 = b.tick(npc, HOME, 1015, 15, 5.0, false);
        assertEquals(0, wait0.line());
        assertEquals(new Brain.Effect("emote", "face", 0), wait0.effect());

        // Off-topic speech triggers nudge line 2 after 20-tick grace window and 40-tick speech cooldown (10 + 40 = 50).
        Sense offTopicBeforeGrace = new Sense("nice weather", 10, WORK, (r, q) -> false, false);
        assertEquals(0, b.tick(npc, HOME, 1030, 30, 5.0, false, () -> true, Oracle.NONE, null, offTopicBeforeGrace).line());
        Sense offTopicAfterGrace = new Sense("nice weather", 30, WORK, (r, q) -> false, false);
        assertEquals(2, b.tick(npc, HOME, 1050, 50, 5.0, false, () -> true, Oracle.NONE, null, offTopicAfterGrace).line());
        // Same off-topic speech does not re-trigger on subsequent tick.
        Sense offTopicLater = new Sense("nice weather", 35, WORK, (r, q) -> false, false);
        assertEquals(0, b.tick(npc, HOME, 1055, 55, 5.0, false, () -> true, Oracle.NONE, null, offTopicLater).line());

        // Scheduled silence nudge emits line 3 at start(15) + 2*(300/3) = 215 (after speechAfter).
        assertEquals(3, b.tick(npc, HOME, 1215, 215, 5.0, false).line());

        // Timeout at 15 + 300 = 315 -> listen fails, cooldown blocks re-pitch, host returns to patrol.
        assertEquals(new Brain.Step(WALK, WORK, FREE), b.tick(npc, HOME, 1315, 315, 5.0, false));

        // Player still nearby at 320 -> cooldown keeps host on patrol instead of repeating line 1.
        assertEquals(new Brain.Step(WALK, WORK, FREE), b.tick(npc, HOME, 1320, 320, 5.0, false));

        // Player walks beyond cooldown reset radius (12) -> cooldown clears; returning re-triggers pitch.
        assertEquals(new Brain.Step(WALK, WORK, FREE), b.tick(npc, HOME, 1325, 325, 13.0, false));
        assertEquals(1, b.tick(npc, HOME, 1330, 330, 5.0, false).line());

        // Player walks beyond listen radius (@10) mid-listen -> immediate return to patrol.
        assertEquals(0, b.tick(npc, HOME, 1335, 335, 5.0, false).line());
        assertEquals(new Brain.Step(WALK, WORK, FREE), b.tick(npc, HOME, 1340, 340, 10.5, false));
    }

    @Test
    void heardMatchesSemanticIntentConsumesUtteranceAndRespectsWordBoundaries() {
        Norn npc = new Norn(new UUID(3, 4), "Pickett", "alex", "male", HOME, false, 16,
                List.of(),
                List.of("Want to hunt Hector?", "Still thinking?", "Suit yourself.", "Good man."),
                true, EVENT,
                List.of(
                        new ScriptNode("priority", 0, 0, null, ""),
                        new ScriptNode("sequence", 1, 0, null, ""),
                        new ScriptNode("heard", 2, 400, null, "Not today, sheriff, apologies|no"),
                        new ScriptNode("say", 2, 3, null, ""),
                        new ScriptNode("wait", 2, 40, null, ""),
                        new ScriptNode("sequence", 1, 0, null, ""),
                        new ScriptNode("nearby", 2, 8, null, ""),
                        new ScriptNode("cooldown", 2, 1000, null, "12"),
                        new ScriptNode("say", 2, 1, null, ""),
                        new ScriptNode("listen", 2, 300, null, "2@10"),
                        new ScriptNode("sequence", 1, 0, null, ""),
                        new ScriptNode("walk", 2, 0, WORK, "")
                ));
        Brain b = new Brain();
        assertEquals(1, b.tick(npc, HOME, 1000, 0, 5.0, false).line());
        assertEquals(0, b.tick(npc, HOME, 1005, 5, 5.0, false).line());
        assertEquals(9, b.state().activeNode());

        // Word boundary: "I know him" must NOT match short lexical "no"; semantic oracle rejects -> keeps listen cursor.
        Oracle rejectSemantic = (k, q, o) -> new double[] {0.2, 0.8};
        Sense knowSpeech = new Sense("I know him", 5, WORK, (r, q) -> false, false);
        assertEquals(0, b.tick(npc, HOME, 1015, 15, 5.0, false, () -> true, rejectSemantic, null, knowSpeech).line());
        assertEquals(9, b.state().activeNode());

        // While oracle is thinking (returns null), listen cursor is NOT clobbered.
        Sense refuseSpeech = new Sense("I will pass, sorry", 0, WORK, (r, q) -> false, false);
        assertEquals(0, b.tick(npc, HOME, 1020, 20, 5.0, false, () -> true, (k, q, o) -> null, null, refuseSpeech).line());
        assertEquals(9, b.state().activeNode());

        // Once semantic oracle confirms (>= 0.55), branch 0 triggers line 3 and consumes the utterance.
        Oracle acceptSemantic = (k, q, o) -> new double[] {0.88, 0.12};
        assertEquals(3, b.tick(npc, HOME, 1045, 45, 5.0, false, () -> true, acceptSemantic, null,
                new Sense("I will pass, sorry", 25, WORK, (r, q) -> false, false)).line());
        assertEquals(3, b.state().activeNode());

        // Next tick advances past say(3) to wait(40) (node 4).
        assertEquals(0, b.tick(npc, HOME, 1050, 50, 5.0, false, () -> true, acceptSemantic, null,
                new Sense("I will pass, sorry", 30, WORK, (r, q) -> false, false)).line());
        assertEquals(4, b.state().activeNode());

        // After branch 0 wait finishes at 50 + 40 = 90, the same consumed utterance cannot re-trigger line 3.
        b.tick(npc, HOME, 1090, 90, 5.0, false, () -> true, acceptSemantic, null,
                new Sense("I will pass, sorry", 70, WORK, (r, q) -> false, false));
        assertEquals(WALK, b.tick(npc, HOME, 1095, 95, 5.0, false, () -> true, acceptSemantic, null,
                new Sense("I will pass, sorry", 75, WORK, (r, q) -> false, false)).action());

        // Legacy ScriptState JSON without new fields deserializes cleanly.
        Brain legacy = new Brain(GSON.fromJson("""
                {"phase":"FREE","eventDay":0,"visitUntil":0,"script":{"index":1,"until":100,"speechAfter":40}}
                """, Brain.State.class));
        assertNull(legacy.state().script().consumedHeardTick());
        assertTrue(legacy.state().script().cooldowns().isEmpty());
    }
}
