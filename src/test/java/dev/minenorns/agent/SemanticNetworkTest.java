package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.agent.SemanticNetwork.Cue;
import dev.minenorns.agent.SemanticNetwork.Snapshot;
import dev.minenorns.agent.SemanticNetwork.Wire;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.minenorns.agent.SemanticNetwork.Act.*;
import static dev.minenorns.agent.SemanticNetwork.Cue.*;
import static org.junit.jupiter.api.Assertions.*;

class SemanticNetworkTest {
    private final AtomicInteger saves = new AtomicInteger();
    private final SemanticNetwork graph = new SemanticNetwork(null, saves::incrementAndGet);

    private void outcome(Act act, double reward, Map<Cue, Double> cues) {
        graph.record(graph.choose(cues, List.of(act), new double[0]), reward);
    }

    @Test void addingPlaceMatchPreservesEditedWiresAndPadsEarlierTracesWithZero() {
        outcome(VISIT, .79, Map.of(PROMISE, .61));
        var saved = graph.snapshot();
        var inputs = saved.trials().getFirst().inputs().subList(0, DESTINATION.ordinal());
        var earlier = saved.wires().stream().filter(w -> !w.source().equals("destination")
                && !w.source().equals("purpose")).map(w -> w.source().equals("promise")
                        ? new Wire("promise", VISIT, -.25, 1) : w).toList();
        var prior = new Snapshot(2, earlier, List.of(new SemanticNetwork.Trial(VISIT, inputs, -1, 79)),
                6, 7, 1, 2, 3, 45);
        var next = new SemanticNetwork(prior, () -> {}).snapshot();
        assertEquals(3, next.format());
        assertEquals(saved.trials(), next.trials());
        assertTrue(next.wires().containsAll(earlier));
        assertTrue(next.wires().stream().noneMatch(w -> w.source().equals("purpose")));
        assertTrue(next.wires().stream().anyMatch(w -> w.source().equals("destination") && w.to() == VISIT));
        assertEquals(45, next.samples());
        assertEquals(7, next.nights());
        assertEquals(next, new SemanticNetwork(next, () -> {}).snapshot());
    }

    @Test
    void productsAreDiscoveredFromEvidenceAndChangeAnActualChoice() {
        // IDLE has a fixed starting score of .10. Neither rain nor exposure alone predicts a good result.
        var both = Map.of(RAIN, 1., EXPOSED, 1.);
        var compare = List.of(IDLE, WANDER);
        var visitor = Map.of(RAIN, 1., EXPOSED, 1., CURIOUS, .5);
        assertEquals(WANDER, graph.choose(visitor, compare, new double[0]).action());
        for (var row : List.of(Map.of(RAIN, 1.), Map.of(EXPOSED, 1.), both)) {
            for (int i = 0; i < 2; i++) outcome(IDLE, row == both ? 1 : .10, row);
        }
        // Two further observations trigger the online search.
        for (int i = 0; i < 2; i++) outcome(IDLE, .10, Map.of());
        var view = graph.view("IDLE");
        assertTrue(view.nodes().stream().anyMatch(n -> n.learned() && n.id().equals("rain*exposed")));
        assertTrue(view.edges().stream().anyMatch(w -> w.from().equals("rain*exposed") && w.to().equals("IDLE")));
        assertEquals(8, saves.get());
        assertTrue(graph.consolidate(7));
        assertEquals(IDLE, graph.choose(visitor, compare, new double[0]).action());
        assertEquals(WANDER, graph.choose(Map.of(RAIN, 1., CURIOUS, .5), compare, new double[0]).action());
        assertEquals(1, graph.snapshot().nights());
    }

    @Test
    void directConnectionsRequireAgreementOnUnseenExamples() {
        for (int i = 0; i < 4; i++) outcome(IDLE, i % 2 == 0 ? .95 : -.25, Map.of(RAIN, 1.));
        assertEquals(0, graph.snapshot().grown());
        assertTrue(graph.consolidate(1));
        assertEquals(0, graph.snapshot().tuned());
        for (int i = 0; i < 4; i++) outcome(IDLE, .95, Map.of(RAIN, 1.));
        assertTrue(graph.snapshot().wires().stream().anyMatch(w -> w.source().equals("rain") && w.to() == IDLE));
    }

    @Test
    void nightReplayChangesWeightsAndPrunesUnusedConceptsOnlyOnce() {
        var both = Map.of(RAIN, 1., EXPOSED, 1.);
        for (var row : List.of(Map.of(RAIN, 1.), Map.of(EXPOSED, 1.), both, both))
            for (int i = 0; i < 2; i++) outcome(IDLE, row == both ? .95 : .10, row);
        graph.consolidate(0);
        assertTrue(graph.snapshot().tuned() > 0);
        assertTrue(graph.view("SLEEP").nodes().stream().anyMatch(n -> n.learned()));
        for (int day = 1; day <= 3; day++) {
            for (int i = 0; i < 4; i++) outcome(IDLE, .1, Map.of());
            graph.consolidate(day);
            var before = graph.snapshot();
            var gson = new Gson();
            var reloaded = new SemanticNetwork(gson.fromJson(gson.toJson(before), Snapshot.class), () -> {});
            assertFalse(reloaded.consolidate(day));
            assertFalse(reloaded.consolidate(day - 1));
            assertEquals(before, reloaded.snapshot());
        }
        assertTrue(graph.snapshot().pruned() > 0);
        assertFalse(graph.view("SLEEP").nodes().stream().anyMatch(n -> n.learned()));
        assertTrue(graph.snapshot().trials().isEmpty());
        assertEquals(4, graph.snapshot().nights());
    }

    @Test
    void rejectsInvalidProgramsAndBoundsLongRuns() {
        var original = graph.snapshot();
        for (Wire bad : List.of(new Wire("HOME", IDLE, 1, 0), new Wire("rain*rain", IDLE, .5, 0),
                new Wire("rain", IDLE, Double.NaN, 0), new Wire("jev.home", IDLE, .1, 0),
                new Wire("one", IDLE, 1, 0))) {
            var wires = new ArrayList<>(original.wires());
            wires.add(bad);
            var invalid = new Snapshot(1, wires, List.of(), 1, 1, 0, 0, 0, 0);
            assertEquals(original, new SemanticNetwork(invalid, () -> {}).snapshot());
        }
        var random = new java.util.Random(31);
        for (int day = 0; day < 8; day++) {
            for (int i = 0; i < 144; i++)
                outcome(Act.values()[i % Act.values().length], random.nextDouble(-1, 1),
                        Map.of(RAIN, random.nextDouble(), SOCIAL, random.nextDouble(), DUSK, random.nextDouble()));
            var snapshot = graph.snapshot();
            assertEquals(SemanticNetwork.MAX_TRIALS, snapshot.trials().size());
            assertTrue(snapshot.wires().size() <= SemanticNetwork.MAX_EDGES);
            assertTrue(graph.view("IDLE").nodes().stream().filter(n -> n.learned()).count() <= SemanticNetwork.MAX_TERMS);
            assertEquals(snapshot, new SemanticNetwork(snapshot, () -> {}).snapshot());
            graph.consolidate(day);
        }
    }

    @Test
    void languageIsOneNumericVoteAndNeverCreatesAnUnavailableAction() {
        var menu = List.of(IDLE, WANDER);
        var curious = Map.of(CURIOUS, .80);
        assertEquals(WANDER, graph.choose(curious, menu, new double[0]).action());
        assertEquals(IDLE, graph.choose(curious, menu, new double[]{1, 0}).action());
        assertEquals(1., graph.view("IDLE").nodes().stream().filter(n -> n.id().equals("jev.idle")).findFirst().orElseThrow().value());
        assertEquals(WANDER, graph.choose(curious, menu, new double[]{0, 0, 1}).action());
    }
}
