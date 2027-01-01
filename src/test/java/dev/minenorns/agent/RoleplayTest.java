package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.JevClient;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.AgentTest.*;
import static dev.minenorns.agent.Memory.Event.CHAT;
import static org.junit.jupiter.api.Assertions.*;

class RoleplayTest {
    private static final Point RANCH = new Point(1, 64, 70);
    private static final Norn HOST = new Norn(new UUID(0, 0), "Rancher", "alex", "Female", HOME, false,
            100, List.of(), List.of("An old fixed greeting."), true, IRIS.event(), List.of(
            new ScriptNode("sequence", 0, 0, null),
            new ScriptNode("heard", 1, 600, null, "Escort me home|ride|home"),
            new ScriptNode("say", 1, 1, null),
            new ScriptNode("walk", 1, 0, SHOP),
            new ScriptNode("mount", 1, 8, null),
            new ScriptNode("walk", 1, 0, RANCH),
            new ScriptNode("wait", 1, 40, null),
            new ScriptNode("walk", 1, 0, SHOP),
            new ScriptNode("dismount", 1, 0, null),
            new ScriptNode("walk", 1, 0, HOME)), "An optimistic rancher.");
    private final Brain body = new Brain();
    private Agent agent = new Agent(HOST, null, () -> {});
    private static final Sense MOUNTED = new Sense("", 0, null, (r,s) -> false, true);
    private static final Sense VISIT = new Sense("home", 0, SHOP, (r,s) -> false, false,
            true, -1, radius -> new Sense.Horse(SHOP, 1));
    private static Agent.Scene scene(long now, Point pos) {
        return new Agent.Scene(1200, now, pos, false, VISITOR, true);
    }
    private Brain.Step tick(long now, Point pos, Sense sense) {
        var w = new Roleplay.World(sense.riding(), true, a -> true, tools -> fail(), text -> fail());
        return agent.tick(HOST, body, scene(now, pos), 3, () -> true, Oracle.NONE, sense, w).step();
    }

    @Test void authoredWordsAloneNeverRunASceneAndOnlyOfferedToolsCanStartIt() {
        var s = scene(20, HOME);
        agent.mind().hear(VISITOR.id(), "Steve", "you home", 20);
        assertEquals(0, tick(20, HOME, VISIT).line());
        assertEquals("", agent.role().action());
        assertFalse(agent.role().accept("ride_home", s, false, a -> false, true));
        assertFalse(agent.role().accept("ride_home", s, false, a -> true, false));
        assertFalse(agent.role().accept("walk(999,70,500)", s, false, a -> true, true));
        assertFalse(agent.role().accept("serve_drink", s, false, a -> true, true));
        assertTrue(agent.role().accept("talk", s, false, a -> true, true));
        assertEquals("", agent.role().action());
    }

    @Test void confirmedRideLoadsOnlyMotorStepsAndPersistsThroughReload() {
        assertTrue(agent.role().accept("ride_home", scene(20, HOME), false, a -> true, true));
        assertEquals(SHOP, tick(25, HOME, VISIT).target());
        assertEquals("mount", tick(30, SHOP, VISIT).effect().kind());
        assertEquals(RANCH, tick(35, SHOP, MOUNTED).target());
        assertEquals(Brain.Action.IDLE, tick(420, RANCH, MOUNTED).action());
        assertFalse(agent.role().accept("ride_home", scene(425, RANCH), true, a -> true, true));
        var gson = new Gson();
        agent = new Agent(HOST, gson.fromJson(gson.toJson(agent.snapshot()), Agent.Snapshot.class), () -> {});
        agent.mind().freeze(445);
        assertEquals(Brain.Action.IDLE, tick(435, RANCH, MOUNTED).action());
        assertEquals(SHOP, tick(470, RANCH, MOUNTED).target());
        assertEquals("dismount", tick(800, SHOP, MOUNTED).effect().kind());
        assertEquals(HOME, tick(810, SHOP, VISIT).target());
        tick(850, HOME, VISIT);
        assertEquals("", agent.role().action());
    }

    @Test void oldSaveAtRanchResumesTheReturnWithoutReplayingTheOffer() {
        agent.role().migrate(new Brain.State(Brain.Phase.FREE, 0, 0, null, new Brain.ScriptState(6, 120, 0)), true);
        assertEquals(Brain.Action.IDLE, tick(100, RANCH, MOUNTED).action());
        assertEquals(SHOP, tick(130, RANCH, MOUNTED).target());
    }

    @Test void resumeDuringTheOldMountedGreetingSkipsSpeechAndKeepsTheRide() {
        var nodes = new java.util.ArrayList<>(HOST.tree());
        nodes.add(5, new ScriptNode("say", 1, 1, null));
        nodes.add(6, new ScriptNode("wait", 1, 30, null));
        var old = new Norn(HOST.id(), HOST.name(), HOST.skin(), HOST.gender(), HOME, false, 100,
                HOST.route(), HOST.dialogue(), true, HOST.event(), nodes, HOST.backstory());
        for (int i : List.of(4, 5, 6)) {
            agent = new Agent(old, null, () -> {});
            agent.role().migrate(new Brain.State(Brain.Phase.FREE, 0, 0, null,
                    new Brain.ScriptState(i, 500, 0)), true);
            assertEquals(RANCH, tick(80, SHOP, MOUNTED).target());
        }
    }

    @Test void reloadBeforeFirstStepAndLosingTheHorse() {
        assertTrue(agent.role().accept("ride_home", scene(1, HOME), false, a -> true, true));
        agent = new Agent(HOST, agent.snapshot(), () -> {});
        assertEquals(SHOP, tick(5, HOME, VISIT).target());
        assertEquals("mount", tick(10, SHOP, VISIT).effect().kind());
        assertEquals(RANCH, tick(15, SHOP, MOUNTED).target());
        assertNotEquals(RANCH, tick(20, SHOP, VISIT).target());
        assertEquals("", agent.role().action());
    }

    @Test void unavailableMountFailsClosedInsteadOfWalkingToTheRanch() {
        assertTrue(agent.role().accept("ride_home", scene(1, HOME), false, a -> true, true));
        var noHorse = new Sense("", 0, null, (r,s) -> false, false, true, -1, radius -> null);
        assertNotEquals(RANCH, tick(20, SHOP, noHorse).target());
        assertEquals("", agent.role().action());
    }

    @Test void directInputCancelsAnUnfinishedAutonomousChoice() {
        var answer = new CompletableFuture<JevClient.RoleResponse>();
        var world = new Roleplay.World(false, false, a -> true, tools -> answer, text -> fail());
        agent.tick(HOST, body, scene(20, HOME), 3, () -> true, Oracle.NONE, VISIT, world);
        agent.observe(VISITOR.id(), "Steve", CHAT, "Hold on", 21);
        assertTrue(answer.isCancelled());
        assertEquals("", agent.role().action());
    }

    @Test void planningSelectsARealBodyFunctionWithoutReplayingAConversation() {
        var world = new Roleplay.World(false, false, a -> true, tools -> {
            assertFalse(tools.stream().anyMatch(t -> t.name().equals("ride_home")));
            return CompletableFuture.completedFuture(new JevClient.RoleResponse("approach", ""));
        }, text -> fail());
        var step = agent.tick(HOST, body, scene(20, HOME), 3, () -> true, Oracle.NONE, VISIT, world);
        assertEquals(Agent.Intent.APPROACH, step.intent());
        assertEquals(VISITOR.point(), step.step().target());
    }
}
