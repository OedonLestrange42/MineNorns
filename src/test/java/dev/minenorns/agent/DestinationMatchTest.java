package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.Destination;
import dev.minenorns.model.Life;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Stop;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.DoloresTest.HOME;
import static dev.minenorns.agent.DoloresTest.PATH;
import static dev.minenorns.agent.DoloresTest.PROFILE;
import static org.junit.jupiter.api.Assertions.*;

class DestinationMatchTest implements Dolores.Body {
    private static final Point POND = new Point(HOME.x() + 48, HOME.y(), HOME.z());
    private static final Destination KNOWN = new Destination(new UUID(5, 6), "North pond", POND, List.of("垂钓", "写生"));
    private static final Destination RUMOUR = new Destination(KNOWN.id(), KNOWN.name(), null, KNOWN.activities());
    private List<Destination> places = List.of(KNOWN);
    private Surroundings view = Surroundings.EMPTY;
    private List<String> menu;
    private Point roam;
    private boolean informant, hidden;
    private int questions, paintings;
    private CompletableFuture<double[]> response = CompletableFuture.completedFuture(new double[0]);

    private static Norn profile(String goal, int radius, List<Stop> stops) {
        return new Norn(PROFILE.id(), PROFILE.name(), PROFILE.skin(), PROFILE.gender(), HOME, false, radius,
                stops, List.of(), true, PROFILE.event(), List.of(), "Curious artist who loves fishing",
                new Life(goal, "", List.of()));
    }
    private static Agent agent(Norn npc) {
        return new Agent(npc, new Agent.Snapshot(null, 0, 0, null, null,
                new Appetite.Snapshot(30, 0, 0, 0, null, Map.of())), () -> {});
    }
    private static Agent agent(String goal) { return agent(profile(goal, 64, List.of())); }
    private Dolores.Motion tick(Agent a, int t, Point pos) {
        return a.dolores().tick(new Scene(t, t, pos, false, null, true), this, false);
    }

    public Point wander() { return roam; }
    public boolean canAttend(String key) { return false; }
    public boolean attend(String key) { return false; }
    public boolean valid(Place p) { return !hidden; }
    public void meal(String key) { fail(); }
    public boolean canSpeak() { return false; }
    public void greet() { fail(); }
    public List<Destination> destinations() { return places; }
    public boolean askDirections(Destination request) {
        assertEquals(RUMOUR, request);
        questions++;
        if (informant) places = List.of(KNOWN);
        return informant;
    }
    public Surroundings resense() { return view; }
    public CompletableFuture<double[]> ask(String question, List<String> labels) {
        menu = labels;
        return response;
    }
    public Optional<Deeds.Result> perform(Deeds.Kind kind, Place place, boolean keepSeed) {
        assertEquals(Deeds.Kind.PAINT, kind);
        assertTrue(valid(place));
        paintings++;
        return Optional.of(new Deeds.Result(kind, place.point(), "water", 1, false));
    }

    @Test void bilingualAndCustomActivitiesButNotAccidentalSubstringsOrNegatedWishes() {
        var library = new Destination(new UUID(2, 1), "Archive", PATH, List.of("reading", "木雕"));
        var farm = new Destination(new UUID(4, 5), "Patch", PATH, List.of("照料农田", "pottery"));
        for (var desire : List.of("画一幅风景画", "I want to sketch", "想钓鱼", "go fishing"))
            assertNotNull(DestinationMatch.match(desire, KNOWN), desire);
        assertNotNull(DestinationMatch.match("去看书", library));
        assertNotNull(DestinationMatch.match("练习木雕", library));
        assertNotNull(DestinationMatch.match("learn pottery", farm));
        assertNotNull(DestinationMatch.match("Tend my crops", farm));
        assertNull(DestinationMatch.match("我不想画画，只想读书", KNOWN));
        assertNull(DestinationMatch.match("I don't want to fish", KNOWN));
        assertNull(DestinationMatch.match("threading a needle", library));
        assertNull(DestinationMatch.match("I want to bake bread", library));
    }

    @Test void unrelatedPublicPointsCannotReplacePersonalMemoryOrOrdinaryExploration() {
        var local = agent(profile("Find a book to read", 64, List.of(new Stop(22000, PATH, "Orchard"))));
        assertEquals(PATH, tick(local, 0, HOME).goal());
        assertTrue(menu.stream().noneMatch(m -> m.contains(KNOWN.name())));
        var reader = agent("Find a book to read");
        roam = PATH;
        assertEquals(PATH, tick(reader, 0, HOME).goal());
        assertTrue(menu.stream().noneMatch(m -> m.contains(KNOWN.name())));
        assertEquals(0, questions);
    }

    @Test void directionsAreNotAVisitAndOnlyTheNextObservationCanUnlockTravel() {
        places = List.of(RUMOUR);
        var a = agent("Go fishing");
        assertNull(tick(a, 0, HOME).goal());
        assertEquals(1, questions);
        assertTrue(menu.stream().anyMatch(m -> m.contains("Ask for directions") && m.contains(KNOWN.name())));
        assertTrue(menu.stream().noneMatch(m -> m.contains("48") || m.contains("49") || m.contains("64")));
        assertFalse(a.memory().remembers(KNOWN.name()));
        for (int i = 5; i < 600; i += 5) tick(a, i, HOME);
        assertEquals(1, questions);
        informant = true;
        for (int i = 600; i < 800 && questions == 1; i += 5) assertNull(tick(a, i, HOME).goal());
        assertEquals(2, questions);
        assertFalse(a.memory().remembers(KNOWN.name()));
        assertEquals(POND, tick(a, 800, HOME).goal());
    }

    @Test void realArrivalAndSustainedObservationAreBothRequiredForAPainting() {
        var a = agent("Go sketching");
        assertEquals(POND, tick(a, 0, HOME).goal());
        assertEquals(POND, tick(a, 225, PATH).goal());
        assertFalse(a.memory().remembers(KNOWN.name()));
        view = new Surroundings(false, false, 0, List.of(new Place(Site.WATER, POND, POND, 0)));
        tick(a, 300, POND);
        assertTrue(a.memory().remembers(KNOWN.name()));
        assertTrue(a.dolores().pursuits().active());
        assertEquals(0, paintings);
        for (int t = 305; t <= 660; t += 5) tick(a, t, POND);
        assertEquals(1, paintings);
        assertEquals(1, a.snapshot().pursuits().notes().size());
        assertFalse(a.dolores().pursuits().active());
    }

    @Test void aLabelCannotManufactureAVisibleSubjectOrACatch() {
        view = new Surroundings(false, false, 0, List.of(new Place(Site.WATER, POND, POND, 0)));
        hidden = true;
        var a = agent("写生");
        tick(a, 0, HOME);
        tick(a, 250, POND);
        assertTrue(a.memory().remembers(KNOWN.name()));
        assertFalse(a.dolores().pursuits().active());
        hidden = false;
        var b = agent("去钓鱼");
        tick(b, 0, HOME);
        tick(b, 250, POND);
        assertTrue(b.dolores().pursuits().surveyingWater());
        var resumed = new Agent(profile("去钓鱼", 64, List.of()), b.snapshot(), () -> {});
        assertTrue(resumed.dolores().pursuits().surveyingWater());
        assertEquals("SCOUT", resumed.networkView().project().kind());
        for (int t = 255; t <= 610; t += 5) tick(resumed, t, POND);
        assertEquals(0, paintings);
        assertEquals(1, resumed.snapshot().pursuits().notes().size());
        assertEquals("SCOUT", resumed.networkView().project().kind());
        assertTrue(resumed.snapshot().pursuits().deeds().entries().isEmpty());
    }

    @Test void editsAndUrgentNeedsInvalidateAProposedTrip() {
        var a = agent("写生");
        response = new CompletableFuture<>();
        tick(a, 0, HOME);
        places = List.of();
        response.complete(new double[0]);
        assertNull(tick(a, 5, HOME).goal());
        assertTrue(a.snapshot().network().trials().isEmpty());
        places = List.of(KNOWN);
        assertEquals(POND, tick(a, 10, HOME).goal());
        a.surroundings(new Surroundings(false, true, 0, List.of()));
        assertNull(tick(a, 15, PATH).goal());
        assertFalse(a.memory().remembers(KNOWN.name()));
    }

    @Test void travelRadiusDoesNotExpandIdleWandering() {
        var profile = profile("想写生", 128, List.of());
        assertTrue(Agent.inside(profile, 0, new Point(129, 64, 1)));
        assertFalse(Agent.inside(profile, 0, new Point(130, 64, 1)));
        assertFalse(Agent.local(profile, 0, POND));
        roam = POND;
        assertNull(tick(agent(profile("想写生", 32, List.of())), 0, HOME).goal());
        assertNull(tick(agent("读书"), 0, HOME).goal());
    }

    @Test void onlyDoloresHasAnIntrinsicDesireToSketchWithoutAnAuthoredGoal() {
        var unnamed = new Norn(PROFILE.id(), "Mabel", PROFILE.skin(), PROFILE.gender(), HOME, false,
                64, List.of(), List.of(), true, PROFILE.event());
        assertNull(tick(agent(unnamed), 0, HOME).goal());
        assertEquals(POND, tick(agent(""), 0, HOME).goal());
    }

    @Test void aSnackCanWaitButAnActualChangeOfMindCancelsTheTrip() {
        var npc = profile("去写生", 64, List.of());
        var a = new Agent(npc, new Agent.Snapshot(null, 0, 0, null, null,
                new Appetite.Snapshot(44, 0, 0, 0, null, Map.of())), () -> {});
        assertEquals(POND, tick(a, 0, HOME).goal());
        a.metabolism(new Scene(200, 200, PATH, false, null, true), false);
        assertFalse(a.appetite().options().isEmpty());
        assertEquals("去写生", a.want(npc));
        assertEquals(POND, tick(a, 205, PATH).goal());
        a.adopt("先去找一本书", 210);
        assertNull(tick(a, 210, PATH).goal());
        assertFalse(a.memory().remembers(KNOWN.name()));
    }
}
