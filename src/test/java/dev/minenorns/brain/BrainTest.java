package dev.minenorns.brain;

import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Stop;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static dev.minenorns.brain.Brain.Action.*;
import static dev.minenorns.brain.Brain.Phase.*;
import static dev.minenorns.brain.Node.Status.*;


public final class BrainTest {
    private static final Point HOME = new Point(0, 64, 0);
    private static final Point WORK = new Point(80, 64, 0);
    private static final Point INN = new Point(80, 64, 30);
    private static final Point LAKE = new Point(0, 64, -60);
    private static final Excursion SPECIAL = new Excursion(true, 5000, 8, true, LAKE, 100);
    private static final Norn DAILY = character(true, new Excursion(false, 0, 0, false, LAKE, 100));
    private static final Norn HOST = character(true, SPECIAL);
    private static final Norn FREE_HOST = character(false, SPECIAL);

    private static Norn character(boolean determined, Excursion event) {
        return new Norn(new UUID(0, 1), "Vale", "alex", "neutral", HOME, determined, 6,
                List.of(new Stop(1000, WORK), new Stop(12000, INN)), List.of("Hi"), true, event);
    }

    @Test
    void reactiveTree() {
        Node<StringBuilder> tree = Node.selector(
                Node.sequence(Node.condition(s -> !s.isEmpty()), s -> { s.append('A'); return SUCCESS; }),
                s -> { s.append('B'); return RUNNING; },
                s -> { throw new AssertionError("Selector continued past RUNNING"); });
        StringBuilder trace = new StringBuilder();
        equal(RUNNING, tree.tick(trace));
        equal(SUCCESS, tree.tick(trace)); // Higher priority action preempts B.
        equal("BA", trace.toString());
        Node<Void> sequence = Node.sequence(v -> RUNNING, v -> { throw new AssertionError("Skipped wait"); });
        equal(RUNNING, sequence.tick(null));
    }

    @Test
    void schedule() {
        equal(HOME, Brain.scheduled(DAILY, 999));
        equal(WORK, Brain.scheduled(DAILY, 1000));
        equal(WORK, Brain.scheduled(DAILY, 11999));
        equal(INN, Brain.scheduled(DAILY, 12000));
        equal(INN, Brain.scheduled(DAILY, 23999));
        equal(HOME, Brain.scheduled(DAILY, 24000));
        equal(INN, Brain.scheduled(DAILY, -1));
        equal(WORK, Brain.scheduled(DAILY, 24_000L * 1_000_000 + 1000));
    }

    @Test
    void movement() {
        Brain b = new Brain();
        expect(IDLE, HOME, ROUTINE, b.tick(DAILY, HOME, 999, 0, true, true));
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, HOME, 1000, 10, true, true));
        // A legal leg can be much longer than the tolerance. Minor detours are allowed.
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, new Point(35, 64, 6), 1150, 160, true, true));
        expect(IDLE, WORK, ROUTINE, b.tick(DAILY, WORK, 1300, 310, true, true));
        // Long idling is not a stalled path. Resolve a small displacement by walking.
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, new Point(76, 64, 0), 9000, 8010, true, true));
        expect(IDLE, WORK, ROUTINE, b.tick(DAILY, WORK, 9020, 8030, true, true));
        expect(WALK, INN, ROUTINE, b.tick(DAILY, WORK, 12000, 11010, true, true));
        expect(IDLE, INN, ROUTINE, b.tick(DAILY, INN, 12150, 11160, true, true));
        expect(WALK, HOME, ROUTINE, b.tick(DAILY, INN, 24000, 23010, true, true));
        expect(WALK, HOME, ROUTINE, b.tick(DAILY, new Point(40, 64, 15), 24180, 23190, true, true));
    }

    @Test
    void correction() {
        Brain b = new Brain();
        expect(CORRECT, HOME, ROUTINE, b.tick(DAILY, LAKE, 0, 0, false, false));
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, HOME, 1000, 10, false, false));
        expect(CORRECT, WORK, ROUTINE, b.tick(DAILY, new Point(40, 71, 0), 1100, 110, false, false));
        // Once anchored, drifting back along the previous path must also be detected.
        expect(IDLE, WORK, ROUTINE, b.tick(DAILY, WORK, 1110, 120, false, false));
        expect(CORRECT, WORK, ROUTINE, b.tick(DAILY, HOME, 1120, 130, false, false));
        // Repeated small pushes cannot enlarge the radius around a held anchor.
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, new Point(85, 64, 0), 1121, 131, false, false));
        expect(CORRECT, WORK, ROUTINE, b.tick(DAILY, new Point(87, 64, 0), 1122, 132, false, false));
        // Check drift against the previous leg even on a schedule change.
        expect(CORRECT, INN, ROUTINE, b.tick(DAILY, LAKE, 12000, 140, false, false));
        b.reset();
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, HOME, 25000, 150, false, false));
        b.tick(DAILY, new Point(40, 64, 0), 25100, 250, false, false);
        expect(CORRECT, WORK, ROUTINE, b.tick(DAILY, new Point(32, 64, 0), 25110, 260, false, false));
    }

    @Test
    void stalledPath() {
        Brain b = new Brain();
        Point step = new Point(4, 64, 0);
        b.tick(DAILY, HOME, 1000, 0, false, false);
        // Progress on the timeout tick refreshes the deadline even with frozen daylight.
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, step, 1000, 200, false, false));
        b = new Brain(b.state());
        expect(WALK, WORK, ROUTINE, b.tick(DAILY, step, 1000, 399, false, false));
        expect(CORRECT, WORK, ROUTINE, b.tick(DAILY, step, 1000, 400, false, false));
    }

    @Test
    void freeAndDead() {
        Brain b = new Brain();
        expect(WANDER, LAKE, FREE, b.tick(FREE_HOST, LAKE, 5000, 0, true, true));
        expect(WANDER, HOME, FREE, b.tick(FREE_HOST, HOME, 6000, 1000, true, true));
        expect(IDLE, LAKE, DEAD, b.tick(FREE_HOST.withLife(false), LAKE, 7000, 2000, true, true));
        expect(IDLE, LAKE, DEAD, b.tick(HOST.withLife(false), LAKE, 8000, 3000, true, true));
        expect(WALK, LAKE, OUTBOUND, b.tick(HOST, HOME, 9000, 4000, true, true));
        expect(IDLE, HOME, DEAD, b.tick(HOST.withLife(false), HOME, 9010, 4010, true, true));
        expect(WALK, WORK, ROUTINE, b.tick(HOST, HOME, 9020, 4020, true, true));
    }

    @Test
    void gatedEvent() {
        Brain b = new Brain();
        expect(IDLE, WORK, ROUTINE, b.tick(HOST, WORK, 4999, 0, true, true));
        expect(IDLE, WORK, ROUTINE, b.tick(HOST, WORK, 5000, 10, false, true));
        expect(IDLE, WORK, ROUTINE, b.tick(HOST, WORK, 5010, 20, true, false));
        expect(WALK, HOME, TO_HOME, b.tick(HOST, WORK, 5020, 30, true, true));
        equal(0L, b.state().eventDay());
        // Reload every phase. The player leaves, rain clears, the scheduled stop changes.
        b = new Brain(b.state());
        expect(WALK, LAKE, OUTBOUND, b.tick(HOST, HOME, 5400, 410, false, false));
        b = new Brain(b.state());
        expect(IDLE, LAKE, VISIT, b.tick(HOST, LAKE, 5600, 610, false, false));
        b = new Brain(b.state());
        expect(IDLE, LAKE, VISIT, b.tick(HOST, LAKE, 12000, 709, false, false));
        expect(WALK, INN, RETURN, b.tick(HOST, LAKE, 12000, 710, false, false));
        b = new Brain(b.state());
        expect(IDLE, INN, ROUTINE, b.tick(HOST, INN, 12600, 1310, true, true));
        b = new Brain(b.state());
        expect(IDLE, INN, ROUTINE, b.tick(HOST, INN, 12610, 1320, true, true));
        expect(WALK, HOME, TO_HOME, b.tick(HOST, INN, 29000, 1330, true, true));
        equal(1L, b.state().eventDay());
    }

    @Test
    void interruptedEvent() {
        Brain b = new Brain();
        expect(WALK, LAKE, OUTBOUND, b.tick(HOST, HOME, 5000, 0, true, true));
        expect(CORRECT, WORK, ROUTINE, b.tick(HOST, INN, 5010, 10, true, true));
        equal(0L, b.state().visitUntil());
        expect(IDLE, WORK, ROUTINE, b.tick(HOST, WORK, 5020, 20, true, true));
        b.reset();
        equal(null, b.state().leg());
        expect(IDLE, WORK, ROUTINE, b.tick(HOST, WORK, 5030, 30, true, true));
        // A separate NPC must not inherit another NPC's running actions or cooldown.
        Brain second = new Brain();
        expect(WALK, LAKE, OUTBOUND, second.tick(HOST, HOME, 5030, 30, true, true));
        expect(CORRECT, WORK, ROUTINE, second.tick(HOST, HOME, 5230, 230, true, true));
    }

    @Test
    void optionalConditions() {
        Norn noGates = character(true, new Excursion(true, 0, 0, false, LAKE, 0));
        Brain b = new Brain();
        expect(WALK, LAKE, OUTBOUND, b.tick(noGates, HOME, 0, 0, false, false));
        expect(WALK, HOME, RETURN, b.tick(noGates, LAKE, 300, 300, false, false));
        expect(IDLE, HOME, ROUTINE, b.tick(noGates, HOME, 600, 600, false, false));
    }

    @Test
    void impulsesRespectLoopBoundsAndPreserveCursor() {
        Point target = new Point(10, 64, 10);
        // Free APPROACH walks to target.
        Brain free = new Brain();
        expect(WALK, target, FREE, free.tick(FREE_HOST, HOME, 1000, 0, 1, false,
                () -> true, Oracle.NONE, new Brain.Impulse(Brain.Impulse.Kind.APPROACH, target)));

        // Determined NPC beyond tolerance/2 (6/2 = 3) ignores impulse and resumes routine.
        Brain determined = new Brain();
        expect(WALK, WORK, ROUTINE, determined.tick(DAILY, HOME, 1000, 0, 1, false));
        expect(WALK, WORK, ROUTINE, determined.tick(DAILY, new Point(10, 64, 4), 1010, 10, 1, false,
                () -> true, Oracle.NONE, new Brain.Impulse(Brain.Impulse.Kind.APPROACH, target)));

        // offCourse correction beats impulse.
        expect(CORRECT, WORK, ROUTINE, determined.tick(DAILY, new Point(10, 72, 0), 1020, 20, 1, false,
                () -> true, Oracle.NONE, new Brain.Impulse(Brain.Impulse.Kind.PAUSE, null)));

        // Active excursion beats impulse.
        Brain exc = new Brain();
        expect(WALK, HOME, TO_HOME, exc.tick(HOST, WORK, 5020, 30, 0.0, true,
                () -> true, Oracle.NONE, new Brain.Impulse(Brain.Impulse.Kind.PAUSE, null)));

        // PAUSE on determined NPC does not change state().leg(), and impulse preserves script cursor.
        Norn scripted = new Norn(new UUID(0, 2), "Vale", "alex", "neutral", HOME, true, 12,
                List.of(new Stop(1000, WORK)), List.of("Hi"), true,
                new Excursion(false, 0, 0, false, LAKE, 100),
                List.of(new ScriptNode("sequence", 0, 0, null), new ScriptNode("wait", 1, 200, null)));
        Brain sb = new Brain();
        expect(IDLE, HOME, ROUTINE, sb.tick(scripted, HOME, 1000, 0, 1, false));
        equal(1, sb.state().activeNode());
        Brain.Leg legBefore = sb.state().leg();
        expect(IDLE, HOME, ROUTINE, sb.tick(scripted, HOME, 1005, 5, 1, false,
                () -> true, Oracle.NONE, new Brain.Impulse(Brain.Impulse.Kind.PAUSE, null)));
        equal(legBefore, sb.state().leg());
        equal(1, sb.state().activeNode());
    }

    @Test
    void mountedMoveUsesLargerArrivalRadius() {
        Brain b = new Brain();
        Sense riding = new Sense("", Long.MAX_VALUE, null, (r, q) -> false, true);
        Point nearWork = new Point(WORK.x() - 2, WORK.y(), WORK.z());
        expect(IDLE, WORK, ROUTINE, b.tick(DAILY, nearWork, 1000, 0, 10.0, false, () -> true, Oracle.NONE, null, riding));
    }

    private static void expect(Brain.Action action, Point target, Brain.Phase phase, Brain.Step actual) {
        equal(new Brain.Step(action, target, phase), actual);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
