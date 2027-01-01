package dev.minenorns.agent;

import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Stop;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.minenorns.agent.Agent.Intent.*;
import static dev.minenorns.agent.Memory.Event.HURT;
import static org.junit.jupiter.api.Assertions.*;

class AgentTest {
    static final Point HOME = new Point(0, 64, 0), SHOP = new Point(5, 64, 0);
    static final Agent.Person VISITOR = new Agent.Person(UUID.randomUUID(), "Steve", new Point(4, 64, 0));
    static final Norn IRIS = new Norn(new UUID(0, 0), "Iris", "alex", "female", HOME, true, 12,
            List.of(new Stop(1000, SHOP, "General Store"), new Stop(2000, new Point(3000, 64, 0), "Far away")),
            List.of("A loaf costs two emeralds."), true, new Excursion(false, 0, 0, false, SHOP, 100),
            List.of(), "A curious, friendly baker.");
    private final Agent agent = new Agent(IRIS, null, () -> {});
    private final Brain body = new Brain();

    private static Oracle pick(String label) {
        return (key, question, choices) -> {
            assertTrue(key.startsWith("plan:"));
            assertFalse(choices.contains("Visit Far away"));
            assertTrue(choices.contains(label), choices.toString());
            double[] p = new double[choices.size()];
            p[choices.indexOf(label)] = 1;
            return p;
        };
    }

    private Agent.Decision tick(long time, Point pos, Agent.Person visitor, Oracle oracle) {
        return agent.tick(IRIS, body, new Agent.Scene(time, time, pos, false, visitor, true),
                visitor == null ? Double.POSITIVE_INFINITY : pos.distance(visitor.point()),
                () -> true, oracle, Sense.NONE);
    }

    @Test
    void autonomousVisitRunsAcrossTicksThenResumesSchedule() {
        assertEquals(VISIT, tick(0, HOME, VISITOR, pick("Visit General Store")).intent());
        assertEquals(SHOP, tick(20, new Point(2, 64, 0), VISITOR, Oracle.NONE).step().target());
        assertFalse(agent.memory().remembers("General Store"));
        assertEquals(Brain.Action.IDLE, tick(50, SHOP, VISITOR, Oracle.NONE).step().action());
        assertTrue(agent.memory().remembers("General Store"));
        assertEquals(HOME, tick(145, SHOP, VISITOR, Oracle.NONE).step().target());
        assertEquals(ROUTINE, agent.intent());
    }

    @Test
    void followingStopsAtTheBoundaryAndDoesNotChangeAuthoredTravel() {
        assertEquals(APPROACH, tick(0, HOME, VISITOR, pick("Go closer to Steve")).intent());
        var far = new Agent.Person(VISITOR.id(), "Steve", new Point(7, 64, 0));
        assertEquals(ROUTINE, tick(10, HOME, far, Oracle.NONE).intent());
        assertEquals(SHOP, tick(1000, HOME, far, Oracle.NONE).step().target());
        assertFalse(Agent.inside(IRIS, 1000, new Point(12, 64, 0)));
    }

    @Test
    void noLateDecisionAfterTargetChangeOrFreeze() {
        AtomicInteger queries = new AtomicInteger();
        Oracle waiting = (k, q, o) -> { queries.incrementAndGet(); return null; };
        assertEquals(ROUTINE, tick(0, HOME, VISITOR, waiting).intent());
        assertEquals(ROUTINE, tick(5, HOME, null, waiting).intent());
        assertEquals(1, queries.get());
        agent.mind().freeze(620);
        assertEquals(Brain.Action.IDLE, tick(500, SHOP, VISITOR, waiting).step().action());
        assertEquals(1, queries.get());
        agent.reset();
        assertTrue(agent.mind().frozen());
        assertEquals(Brain.Action.WALK, tick(625, SHOP, VISITOR, waiting).step().action());
    }

    @Test
    void authoredScenesAndExcursionsPreemptProposals() {
        var scene = new Agent.Scene(0, 1, HOME, false, VISITOR, true);
        for (boolean trip : List.of(false, true)) {
            var scripted = new Norn(IRIS.id(), "Iris", "alex", "female", HOME, true, 12, List.of(),
                    List.of("Welcome"), true, new Excursion(trip, 0, 0, false, SHOP, 100),
                    List.of(new ScriptNode("say", 0, 1, null)));
            var a = new Agent(scripted, null, () -> {});
            var d = a.tick(scripted, new Brain(), scene, 4, () -> true, (k, q, o) -> fail(), Sense.NONE);
            assertEquals(ROUTINE, d.intent());
            if (trip) assertEquals(Brain.Phase.OUTBOUND, d.step().phase());
            else assertEquals(1, d.step().line());
        }
    }

    @Test
    void relationshipAndFearOutrankUnsafeSocialChoice() {
        agent.sync(0, 0);
        agent.observe(VISITOR.id(), "Steve", HURT, "", 10);
        assertEquals(RETREAT, tick(15, HOME, VISITOR, (k, q, o) -> {
            assertFalse(o.contains("Go closer to Steve"));
            return pick("Watch Steve").ask(k, q, o);
        }).intent());
        assertTrue(agent.fear() > 40);
        agent.reset();
        assertTrue(agent.memory().feeling(VISITOR.id()) < 0);
        assertTrue(agent.memory().snapshot().episodes().isEmpty());
        assertEquals(0, agent.fear());
    }

    @Test
    void noAudienceMeansLocalPlanningAndNoHttp() {
        agent.sync(0, 0);
        var action = agent.tick(IRIS, body, new Agent.Scene(10, 10, HOME, false, null, false),
                Double.POSITIVE_INFINITY, () -> true, (k, q, o) -> fail(), Sense.NONE);
        assertEquals(VISIT, action.intent());
        assertEquals(85, agent.traits().curiosity());
        assertEquals(agent.traits(), new Agent(IRIS, agent.snapshot(), () -> {}).traits());
    }

    @Test
    void exhaustionForcesRestWhenTheModelWouldWalk() {
        var tired = new Agent(IRIS, new Agent.Snapshot(null, 98, 0), () -> {});
        var action = tired.tick(IRIS, body, new Agent.Scene(0, 0, HOME, false, VISITOR, true),
                4, () -> true, pick("Go closer to Steve"), Sense.NONE);
        assertEquals(REST, action.intent());
        tired.tick(IRIS, body, new Agent.Scene(100, 100, HOME, false, VISITOR, true),
                4, () -> true, Oracle.NONE, Sense.NONE);
        assertTrue(tired.fatigue() < 98);
    }
}
