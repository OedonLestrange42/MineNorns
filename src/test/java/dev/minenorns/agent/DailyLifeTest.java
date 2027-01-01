package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.jev.JevClient.Tool;
import dev.minenorns.model.Life;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Ritual;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.minenorns.agent.AgentTest.*;
import static dev.minenorns.model.Ritual.When.*;
import static org.junit.jupiter.api.Assertions.*;

class DailyLifeTest {
    private static final Ritual OPEN = new Ritual("Open the bakery", MORNING, SHOP, true);
    private static final Ritual LEARN = new Ritual("Learn a new recipe", ANYTIME, null, false);
    private static final Ritual VISIT = new Ritual("Check the ovens", AFTERNOON, SHOP, false);
    private final Brain brain = new Brain();
    private Norn npc;
    private Agent agent;

    private void create(Ritual... rituals) {
        var life = new Life("Win the baking contest.", "Never share the family recipe.", List.of(rituals));
        npc = new Norn(IRIS.id(), IRIS.name(), "alex", "Woman", HOME, false, 12, List.of(),
                IRIS.dialogue(), true, IRIS.event(), List.of(), IRIS.backstory(), life);
        agent = new Agent(npc, null, () -> {});
    }

    private static Agent.Scene scene(long time, Point point) {
        return new Agent.Scene(time, time, point, false, VISITOR, true);
    }

    private List<String> tools(long time) {
        return agent.role().tools(scene(time, HOME), false, a -> true, true).stream().map(Tool::name).toList();
    }

    private Agent.Decision tick(long time, Point point, Roleplay.World world) {
        return agent.tick(npc, brain, scene(time, point), 3, () -> true, Oracle.NONE, Sense.NONE, world);
    }

    private void reload() {
        var gson = new Gson();
        agent = new Agent(npc, gson.fromJson(gson.toJson(agent.snapshot()), Agent.Snapshot.class), () -> {});
    }

    @Test void requiredVisitUsesRealArrivalAndSurvivesSavesWithoutInference() {
        create(OPEN, LEARN);
        assertEquals(List.of("talk"), tools(0));
        var first = tick(0, HOME, null);
        assertEquals(Agent.Intent.VISIT, first.intent());
        assertEquals(SHOP, first.step().target());
        assertEquals(0, agent.role().completedRituals());
        reload();
        assertEquals(SHOP, tick(10, HOME, null).step().target());
        assertEquals(Brain.Action.IDLE, tick(20, SHOP, null).step().action());
        assertEquals(1, agent.role().completedRituals());
        assertTrue(agent.role().action().contains(OPEN.purpose()));
        reload();
        assertEquals(OPEN.purpose(), agent.role().purpose());
        assertTrue(tools(1000).contains("ritual_1"));
        assertFalse(tools(1000).contains("ritual_0"));
        assertEquals(1, agent.role().completedRituals());
        assertEquals(SHOP, tick(24_000, HOME, null).step().target());
        assertEquals(0, agent.role().completedRituals());
    }

    @Test void choiceIsBoundToThisWindowAndThisCharacter() {
        create(VISIT, new Ritual("Go far away", ANYTIME, new Point(50, 64, 0), false));
        assertFalse(tools(5999).contains("ritual_0"));
        assertFalse(tools(6000).contains("ritual_1"));
        assertTrue(tools(6000).contains("ritual_0"));
        assertFalse(agent.role().accept("ritual_0", scene(12000, HOME), false, a -> true, true));
        assertFalse(agent.role().accept("ritual_9", scene(12000, HOME), false, a -> true, true));
        assertFalse(agent.role().accept("ritual_0", scene(30000, HOME), true, a -> true, true));
        assertTrue(agent.role().accept("ritual_0", scene(30000, HOME), false, a -> true, true));
        assertEquals(SHOP, tick(30005, HOME, null).step().target());
        agent.role().blocked(30005);
        assertFalse(tools(30010).contains("ritual_0"));
        assertTrue(tools(30210).contains("ritual_0"));
        assertEquals(0, agent.role().completedRituals());
    }

    @Test void optionalRitualIsAContinuingPurposeWithRealChoices() {
        create(LEARN, VISIT);
        assertTrue(agent.role().persona().contains(npc.life().goal()));
        assertTrue(agent.role().persona().contains(npc.life().boundary()));
        var turns = new AtomicInteger();
        var model = new Roleplay.World(false, false, a -> true, options -> {
            int turn = turns.getAndIncrement();
            var names = options.stream().map(Tool::name).toList();
            assertEquals("idle", names.getFirst());
            assertTrue(names.size() <= 10);
            assertEquals(turn == 0, names.contains("ritual_0"));
            assertTrue(names.contains("watch"));
            assertTrue(names.contains("wander"));
            return CompletableFuture.completedFuture(new RoleResponse(turn == 0 ? "ritual_0" : "watch", ""));
        }, text -> fail());
        tick(0, HOME, model);
        assertEquals(Agent.Intent.WATCH, tick(25, HOME, model).intent());
        for (var task : List.of(Context.Task.ACT, Context.Task.ROLE)) {
            String view = Context.compose(task, npc, agent, brain.state(), scene(30, HOME),
                    new Context.Facts("", "", ""), "");
            assertTrue(view.contains("Current purpose: " + LEARN.purpose()), view);
            assertTrue(view.contains("Recent activity: watch"), view);
            assertFalse(view.contains(VISIT.purpose()), view);
        }
        assertFalse(tools(900).contains("ritual_0"));
        assertEquals("", agent.role().purpose());
        assertTrue(tools(24_000).contains("ritual_0"));
    }

    @Test void requiredVisitPreemptsAnUnfinishedPlanAndHonoursFreezeAndRetry() {
        create(new Ritual(OPEN.purpose(), AFTERNOON, SHOP, true));
        var answer = new CompletableFuture<RoleResponse>();
        var world = new Roleplay.World(false, false, a -> true, options -> answer, text -> fail());
        tick(5995, HOME, world);
        assertEquals(SHOP, tick(6000, HOME, world).step().target());
        assertTrue(answer.isCancelled());
        agent.mind().freeze(6020);
        assertEquals(Brain.Action.IDLE, tick(6010, HOME, world).step().action());
        assertEquals(SHOP, tick(6025, HOME, world).step().target());
        agent.role().blocked(6025);
        assertEquals(Brain.Action.WANDER, tick(6030, HOME, world).step().action());
        assertEquals(SHOP, tick(6230, HOME, world).step().target());
        assertEquals(Brain.Action.WANDER, tick(12000, HOME, world).step().action());
        assertEquals(0, agent.role().completedRituals());
    }

    @Test void ambientGesturesRequireTheTargetToStillBePresent() {
        for (boolean stillThere : List.of(true, false)) {
            create();
            var visible = new AtomicBoolean(true);
            var reached = new AtomicBoolean();
            var answer = new CompletableFuture<RoleResponse>();
            var world = new Roleplay.World(false, false, a -> true, options -> {
                assertTrue(options.stream().anyMatch(t -> t.name().equals("work_nearby")));
                assertTrue(options.stream().noneMatch(t -> t.name().equals("watch_horse")));
                return answer;
            }, text -> fail(), key -> visible.get() && key.equals("work_nearby"), key -> {
                reached.set(true);
                return true;
            });
            assertFalse(tools(0).contains("work_nearby"));
            tick(0, HOME, world);
            visible.set(stillThere);
            answer.complete(new RoleResponse("work_nearby", ""));
            var result = tick(10, HOME, world);
            assertEquals(stillThere, reached.get());
            assertEquals(stillThere, result.intent() == Agent.Intent.ATTEND);
        }
    }

    @Test void modelOutageAndEmptyStreetsKeepLocalChoicesAlive() {
        create();
        for (boolean nearby : List.of(false, true)) {
            agent = new Agent(npc, new Agent.Snapshot(null, 99, 0), () -> {});
            var quiet = new Agent.Scene(0, 0, HOME, false, null, nearby);
            var w = new Roleplay.World(false, false, a -> true, options -> {
                assertTrue(nearby);
                return CompletableFuture.failedFuture(new IllegalStateException("offline"));
            }, line -> fail());
            assertEquals(Agent.Intent.REST, agent.tick(npc, brain, quiet, 99, () -> true,
                    Oracle.NONE, Sense.NONE, w).intent());
        }
    }
}
