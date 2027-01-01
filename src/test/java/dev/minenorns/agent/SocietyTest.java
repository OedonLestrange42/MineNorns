package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.agent.Society.Resident;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.JevClient.PeerRequest;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.model.Life;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Ritual;
import dev.minenorns.model.Stop;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.AgentTest.*;
import static org.junit.jupiter.api.Assertions.*;

class SocietyTest implements Society.World {
    private static Norn person(int id, String name, String aim, Ritual... rituals) {
        return new Norn(new UUID(0, id), name, "alex", "Woman", HOME, false, 10,
                List.of(new Stop(1000, SHOP, "Bakery"), new Stop(3000, new Point(15, 64, 0), "The hills")),
                List.of(), true, IRIS.event(), List.of(), "A friendly neighbour", new Life(aim, "", List.of(rituals)));
    }
    private final Norn iris = person(1, "Iris", "Buy bread at the bakery");
    private final Norn rowan = person(2, "Rowan", "Deliver wheat to the bakery");
    private Agent a = new Agent(iris, null, () -> {});
    private Agent b = new Agent(rowan, null, () -> {});
    private Society town = new Society();
    private boolean ticking = true, visible = true, safe = true, offline;
    private final List<PeerRequest> requests = new ArrayList<>();
    private final List<String> spoken = new ArrayList<>();
    private final CompletableFuture<RoleResponse> first = new CompletableFuture<>(), reply = new CompletableFuture<>();

    @Override public boolean visible(Resident a, Resident b) { assertTrue(ticking); return visible; }
    @Override public boolean safe(Resident a, Point p, Surroundings.Place place) { assertTrue(ticking); return safe; }
    @Override public void say(Resident a, Resident b, String line) { assertTrue(ticking); spoken.add(line); }
    @Override public CompletableFuture<RoleResponse> ask(PeerRequest request) {
        requests.add(request);
        return offline ? CompletableFuture.failedFuture(new IllegalStateException())
                : request.message().isEmpty() ? first : reply;
    }
    private Resident resident(Norn npc, Agent mind, Point here, long now) {
        mind.sync(now, now);
        return new Resident(npc, mind, new Agent.Scene(now, now, here, false, null, false), ticking, true);
    }
    private void tick(long now, Point at, Point bt) {
        town.tick(now, List.of(resident(iris, a, at, now), resident(rowan, b, bt, now)), this);
    }
    private void tick(long now) { tick(now, HOME, new Point(1, 64, 0)); }
    private void invite() {
        tick(0);
        first.complete(new RoleResponse("invite_0", "Meet me at the bakery?"));
        tick(10);
    }
    private static Agent reload(Norn npc, Agent agent) {
        var gson = new Gson();
        return new Agent(npc, gson.fromJson(gson.toJson(agent.snapshot()), Agent.Snapshot.class), () -> {});
    }

    @Test void twoSeparateDecisionsWithPrivateGoalsAndPhysicalArrival() {
        b.sync(0, 0);
        b.memory().observe(UUID.randomUUID(), "Visitor", Memory.Event.CHAT, "Secret from a player", 0, 0);
        b.observe(null, "", Memory.Event.VISIT, "Mill", 0);
        invite();
        assertEquals(2, requests.size());
        assertTrue(requests.getFirst().persona().contains(iris.life().goal()));
        assertFalse(requests.getFirst().persona().contains(rowan.life().goal()));
        assertFalse(requests.getFirst().choices().toString().contains("hills"));
        assertTrue(requests.getLast().persona().contains(rowan.life().goal()));
        assertEquals("Meet me at the bakery?", requests.getLast().message());
        assertTrue(requests.getLast().state().contains("Rowan visited Mill."));
        assertFalse(requests.getLast().state().contains("You visited"));
        assertFalse(requests.getLast().state().contains("Secret"));
        assertNull(a.social().plan());
        reply.complete(new RoleResponse("accept", "Count me in."));
        tick(20);
        assertNull(b.social().plan());
        tick(50);
        assertEquals(List.of("Meet me at the bakery?", "Count me in."), spoken);
        assertEquals(SHOP, a.social().plan().target());
        assertTrue(a.social().plan().matches(iris.id(), b.social().plan()));
        assertEquals("Count me in.", a.social().bond(rowan.id()).words());
        assertEquals(1, b.social().bond(iris.id()).trust());
        a = reload(iris, a);
        b = reload(rowan, b);
        town = new Society();
        tick(155, HOME, SHOP);
        var step = a.tick(iris, new Brain(), resident(iris, a, HOME, 160).scene(),
                100, () -> false, Oracle.NONE, Sense.NONE, Roleplay.World.local(false));
        assertEquals(Agent.Intent.SOCIAL, step.intent());
        assertEquals(Brain.Action.WALK, step.step().action());
        assertEquals(SHOP, step.step().target());
        assertNotNull(a.social().plan());
        tick(210, SHOP, SHOP);
        tick(220, SHOP, SHOP);
        assertEquals(6, b.social().bond(iris.id()).trust());
        assertEquals("Met at Bakery", a.social().latest().event());
        assertNull(a.social().plan());
        assertNull(b.social().plan());
        tick(3000, SHOP, SHOP);
        assertTrue(requests.getLast().state().contains("Met at Bakery"));
    }

    @Test void savedNeighboursCanConverseWithoutLoadingOrPretendingToTravel() {
        ticking = false;
        offline = true;
        tick(0);
        tick(10);
        tick(60);
        assertTrue(spoken.isEmpty());
        assertEquals(SHOP, b.social().plan().target());
        tick(3000, SHOP, SHOP);
        assertNotNull(a.social().plan());
        assertFalse(a.social().busy(3000));
        ticking = true;
        tick(3010, SHOP, SHOP);
        assertNull(b.social().plan());
        assertEquals(6, a.social().bond(rowan.id()).trust());
    }

    @Test void aRefusalIsRememberedWithoutSchedulingATrip() {
        invite();
        reply.complete(new RoleResponse("decline", "I have other plans."));
        tick(55);
        assertNull(a.social().plan());
        assertNull(b.social().plan());
        assertEquals("I have other plans.", a.social().bond(rowan.id()).words());
        assertEquals(0, b.social().bond(iris.id()).trust());
        tick(200);
        assertEquals(2, requests.size());
    }

    @Test void unloadedPartnersCanKeepTalkingWithoutOverwritingAnAgreement() {
        ticking = false;
        offline = true;
        tick(0);
        tick(10);
        tick(60);
        var plan = a.social().plan();
        assertNotNull(plan);
        tick(3800);
        tick(3810);
        tick(3860);
        assertEquals(4, requests.size());
        assertEquals(2, requests.get(2).choices().size());
        assertEquals(plan, a.social().plan());
        assertTrue(plan.matches(iris.id(), b.social().plan()));
        assertEquals(8, a.social().bond(rowan.id()).familiarity());
        assertTrue(spoken.isEmpty());
    }

    @Test void playerInterruptionCancelsPendingConsentAndReleasesBoth() {
        invite();
        b.observe(VISITOR.id(), "Visitor", Memory.Event.CHAT, "Something else", 15);
        reply.complete(new RoleResponse("accept", "Yes."));
        tick(60);
        assertEquals(1, spoken.size());
        assertFalse(a.social().busy(60));
        assertNull(a.social().latest());
        assertNull(b.social().plan());
    }

    @Test void unofferedChoicesAndDisappearingTargetsHaveNoEffect() {
        tick(0);
        first.complete(new RoleResponse("invite_3", "Far away!"));
        tick(10);
        assertTrue(spoken.isEmpty());
        assertNull(a.social().latest());
        offline = true;
        tick(2000);
        tick(2010);
        safe = false;
        tick(2070);
        assertNull(a.social().plan());
        assertNull(b.social().latest());
    }

    @Test void noPhysicalExchangeThroughWallsOrWhenRequiredElsewhere() {
        visible = false;
        tick(0);
        visible = true;
        tick(60, HOME, new Point(10, 64, 0));
        var busy = person(2, "Rowan", "Work", new Ritual("Start work", Ritual.When.ANYTIME, SHOP, true));
        town.tick(120, List.of(resident(iris, a, HOME, 120), resident(busy, new Agent(busy, null, () -> {}), HOME, 120)), this);
        assertTrue(requests.isEmpty());
    }

    @Test void chatAloneCannotCreateAPlanAndPassStaysSilent() {
        first.complete(new RoleResponse("chat", "Let's go to the bakery."));
        reply.complete(new RoleResponse("reply", "Of course."));
        tick(0);
        tick(10);
        tick(60);
        assertNull(a.social().plan());
        assertEquals("Talked together", b.social().latest().event());
        assertEquals(1, requests.getLast().choices().size());
        first.obtrudeValue(new RoleResponse("pass", ""));
        tick(2000);
        tick(2010);
        assertEquals(2, spoken.size());
    }

    @Test void modelCanFormAnAimFromPerceptionThatExpiresAndCannotDirectMotion() {
        a.surroundings(new Surroundings(true, false, 2, List.of()));
        a.memory().observe(VISITOR.id(), "Player", Memory.Event.CHAT, "private words", 0, 1);
        String wish = "I want to show Rowan the animals near the bakery.";
        var thought = new CompletableFuture<String>();
        town.tick(10, List.of(resident(iris, a, HOME, 10)), this, (persona, state) -> {
            assertTrue(persona.contains(iris.life().goal()));
            assertTrue(state.contains("Bakery"));
            assertTrue(state.contains("animals nearby"));
            assertFalse(state.contains("private words"));
            return thought;
        });
        assertNotEquals(wish, a.want(iris));
        thought.complete(wish);
        town.tick(20, List.of(resident(iris, a, HOME, 20)), this);
        a = reload(iris, a);
        assertEquals(wish, a.want(iris));
        assertEquals(Agent.Intent.ROUTINE, a.intent());
        assertNull(a.social().plan());
        tick(30);
        assertTrue(requests.getFirst().state().contains(wish));
        a.sync(3620, 3620);
        assertEquals(iris.life().goal(), a.want(iris));
    }

    @Test void staleReflectionCannotSurviveAnInterruption() {
        a.surroundings(new Surroundings(false, false, 1, List.of()));
        var pending = new CompletableFuture<String>();
        town.tick(0, List.of(resident(iris, a, HOME, 0)), this, (persona, state) -> pending);
        a.observe(VISITOR.id(), "Visitor", Memory.Event.CHAT, "Hello!", 1);
        pending.complete("I want to meet a friend.");
        town.tick(10, List.of(resident(iris, a, HOME, 10)), this);
        assertNull(a.snapshot().aim());
    }

    @Test void forgottenOrExpiredPlansNeverBecomeMeetings() {
        offline = true;
        tick(0);
        tick(10);
        tick(60);
        a.reset();
        tick(200, SHOP, SHOP);
        assertNull(b.social().plan());
        assertTrue(b.social().latest().event().startsWith("Missed"));
        offline = false;
        first.complete(new RoleResponse("invite_0", "Shall we try again?"));
        reply.complete(new RoleResponse("accept", "Let's do it."));
        tick(2200);
        tick(2210);
        tick(2260);
        assertNotNull(a.social().plan());
        tick(27000, SHOP, SHOP);
        assertNull(b.social().plan());
        assertTrue(a.social().latest().event().startsWith("Missed"));
    }
}
