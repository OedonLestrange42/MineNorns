package dev.minenorns.agent;

import dev.minenorns.Packets;
import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.model.Edit;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.NetworkEdit.Change;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.minenorns.agent.SemanticNetwork.Act.*;
import static dev.minenorns.agent.SemanticNetwork.Cue.*;
import static org.junit.jupiter.api.Assertions.*;

class NetworkEditTest {
    private final AtomicInteger dirty = new AtomicInteger();
    private final SemanticNetwork model = new SemanticNetwork(null, dirty::incrementAndGet);

    private NetworkEdit remove(Act act) {
        var changes = model.snapshot().wires().stream().filter(w -> w.to() == act)
                .map(w -> new Change(w.source(), act.name(), w.weight(), null)).toList();
        return new NetworkEdit(UUID.randomUUID(), changes, List.of(), List.of(act.name()));
    }

    @Test
    void removingBehaviorPurgesOnlyItsVotesAndTracesAndSurvivesSleepAndReload() {
        var meal = model.choose(Map.of(HUNGER, .9), List.of(EAT, IDLE), new double[]{1, 0});
        model.record(model.choose(Map.of(), List.of(IDLE), new double[0]), .08);
        for (int i = 0; i < 3; i++) model.record(meal, .8);
        assertEquals(EAT, model.choose(Map.of(HUNGER, .9), List.of(EAT, IDLE), new double[]{1, 0}).action());
        model.edit(remove(EAT));
        model.record(meal, 1.);
        assertEquals(List.of(IDLE), model.snapshot().trials().stream().map(SemanticNetwork.Trial::action).toList());
        var view = model.view("IDLE");
        assertTrue(view.nodes().stream().noneMatch(n -> n.id().equals("EAT") || n.id().equals("jev.eat")
                || n.id().equals("result") && n.formula().contains("EAT")));
        assertTrue(view.edges().stream().noneMatch(w -> w.from().equals("EAT") || w.to().equals("EAT")));
        model.consolidate(12);
        var saved = Packets.JSON.toJson(model.snapshot());
        var loaded = new SemanticNetwork(Packets.JSON.fromJson(saved, SemanticNetwork.Snapshot.class), () -> {});
        assertFalse(loaded.enabled(EAT));
        assertEquals(IDLE, loaded.choose(Map.of(HUNGER, 1.), List.of(EAT, IDLE), new double[]{1, 0}).action());
        var restore = NetworkRules.preset("EAT").stream()
                .map(w -> new Change(w.source(), "EAT", null, w.weight())).toList();
        loaded.edit(new NetworkEdit(UUID.randomUUID(), restore, List.of("EAT"), List.of()));
        assertEquals(EAT, loaded.choose(Map.of(HUNGER, .9), List.of(EAT, IDLE), new double[0]).action());
    }

    @Test
    void nodeChangesAreExplicitAtomicAndCannotBypassLearningConflictsOrTheIdleFallback() {
        var removeWork = remove(WORK);
        var original = model.snapshot();
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(removeWork.changes()));
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(remove(IDLE)));
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(List.of(new Change("danger", "ATTACK", null, 1.))));
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(new NetworkEdit(UUID.randomUUID(),
                removeWork.changes(), List.of("INVENTED"), List.of("WORK"))));
        assertEquals(original, model.snapshot());
        model.edit(List.of(new Change("rain", "WORK", null, .4)));
        var learned = model.snapshot();
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(removeWork));
        assertEquals(learned, model.snapshot());
        model.edit(remove(WORK));
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(List.of(new Change("one", "WORK", null, 1.))));
        assertFalse(model.enabled(WORK));
        assertEquals(2, dirty.get());
    }

    @Test
    void editAffectsLegalDecisionsSurvivesReloadAndPreservesReplay() {
        var inputs = Map.of(RAIN, 1., EXPOSED, 1., CURIOUS, .6);
        var choice = model.choose(inputs, List.of(WANDER, IDLE), new double[0]);
        assertEquals(WANDER, choice.action());
        model.record(choice, .45);
        var old = model.snapshot();
        model.edit(List.of(new Change("one", "IDLE", .10, -.2),
                new Change("rain*exposed", "IDLE", null, 1.8)));
        assertEquals(2, dirty.get());
        assertEquals(old.trials(), model.snapshot().trials());
        assertEquals(IDLE, model.choose(inputs, List.of(WANDER, IDLE), new double[0]).action());
        assertEquals(WANDER, model.choose(inputs, List.of(WANDER), new double[0]).action());
        var saved = Packets.JSON.toJson(model.snapshot());
        var restored = new SemanticNetwork(Packets.JSON.fromJson(saved, SemanticNetwork.Snapshot.class), () -> {});
        assertEquals(model.snapshot(), restored.snapshot());
        assertEquals(IDLE, restored.choose(inputs, List.of(WANDER, IDLE), new double[0]).action());
        restored.edit(List.of(new Change("rain*exposed", "IDLE", 1.8, null)));
        assertEquals(WANDER, restored.choose(inputs, List.of(WANDER, IDLE), new double[0]).action());
    }

    @Test
    void malformedOrStaleDeltasLeaveTheWholeProgramUntouched() {
        var base = model.snapshot();
        var first = new Change("one", "IDLE", .1, .8);
        for (Change bad : List.of(first, new Change(null, "HOME", null, .7),
                new Change("rain", null, null, .5), new Change("one", "SLEEP", null, 1.),
                new Change("night", "WORK", null, 1.), new Change("result", "IDLE", null, .1),
                new Change("HOME", "SPEAK", null, .2), new Change("rain*rain", "WATCH", null, 1.),
                new Change("one*rain", "IDLE", null, .45), new Change("rain*0.5", "HOME", null, .7),
                new Change("jev.explore", "HOME", null, .45), new Change("fear", "RETREAT", .1, .3),
                new Change("rain", "HOME", null, Double.NaN), new Change("rain", "HOME", null, 2.01),
                new Change("rain", "HOME", null, Double.NEGATIVE_INFINITY),
                new Change("curious", "WANDER", null, 1.))) {
            assertThrows(NetworkRules.Invalid.class, () -> model.edit(List.of(first, bad)));
            assertEquals(base, model.snapshot());
        }
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(List.of(
                new Change("one", "IDLE", .1, null), new Change("jev.idle", "IDLE", .62, null))));
        assertEquals(0, dirty.get());
    }

    @Test
    void unrelatedLearningMergesButConcurrentWritesToSameWeightAreRejected() {
        var changes = List.of(new Change("one", "IDLE", .1, -.48));
        var edit = Edit.network(5, new NetworkEdit(UUID.randomUUID(), changes));
        var request = Packets.JSON.toJson(edit);
        assertFalse(request.contains("norn"));
        assertFalse(request.contains("trials"));
        assertEquals(edit, Packets.JSON.fromJson(request, Edit.class));
        model.edit(List.of(new Change("rain", "HOME", null, 1.)));
        model.edit(changes);
        assertThrows(NetworkRules.Invalid.class, () -> model.edit(changes));
        assertEquals(2, dirty.get());
        assertTrue(model.snapshot().wires().stream().anyMatch(w -> w.source().equals("rain") && w.to() == Act.HOME));
    }
}
