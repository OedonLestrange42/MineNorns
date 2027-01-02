package dev.minenorns.client.ui;

import dev.minenorns.Packets;
import dev.minenorns.agent.NetworkRules;
import dev.minenorns.agent.SemanticNetwork;
import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.model.Edit;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.NetworkView;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BehaviorPoolTest {
    /** An observation in which WORK beats IDLE. No other action is currently eligible. */
    private static NetworkDraft draft() {
        var wires = new SemanticNetwork(null, () -> {}).snapshot().wires();
        var nodes = new ArrayList<NetworkView.Node>();
        var edges = new ArrayList<NetworkView.Edge>();
        for (String cue : NetworkRules.cues()) nodes.add(new NetworkView.Node(cue, cue, 1, false));
        for (Act act : NetworkRules.outputs(wires)) {
            boolean eligible = act == Act.IDLE || act == Act.WORK;
            double score = act == Act.WORK ? .59 : .1;
            nodes.add(act.vote(0));
            nodes.add(act.output(eligible ? score : null, 0));
            if (eligible) edges.add(new NetworkView.Edge(act.name(), "result", 1));
        }
        wires.forEach(w -> edges.add(new NetworkView.Edge(w.source(), w.to().name(), w.weight())));
        nodes.add(new NetworkView.Node("result", "argmax(eligible) → WORK", .59, false));
        return new NetworkDraft(new NetworkView("WORK", false, 0, 0, 0, 0, nodes, edges));
    }

    private static NetworkLayout layout(NetworkDraft draft) {
        var view = draft.preview();
        var graph = new NetworkLayout(view, true);
        assertEquals(view.nodes().size(), graph.nodes.size(), "duplicate node ids");
        assertEquals(view.edges().size(), graph.links.size(), "edge with missing endpoint");
        for (Act act : Act.values()) {
            assertEquals(draft.hasAction(act.name()), graph.positions.containsKey(act.name()), act.name());
            assertEquals(draft.hasAction(act.name()), graph.positions.containsKey(act.language()), act.language());
        }
        return graph;
    }

    @Test
    void attackAndItsPresetAreOneUndoStepAndWaitForFreshEligibility() {
        var draft = draft();
        assertFalse(draft.hasAction("ATTACK"));
        draft.addAction("ATTACK");
        var graph = layout(draft);
        assertTrue(graph.positions.containsKey("ATTACK"));
        assertNotNull(draft.find("danger", "ATTACK"));
        assertNotNull(draft.find("jev.attack", "ATTACK"));
        assertFalse(graph.links.stream().anyMatch(e -> e.from().equals("ATTACK") && e.to().equals("result")));
        assertEquals("WORK", graph.winner);
        var added = draft.preview();
        draft.undo();
        assertSame(draft.original, draft.preview());
        assertFalse(draft.canUndo());
        draft.redo();
        assertEquals(added, draft.preview());
        draft.undo();
        draft.removeAction("WORK");
        assertFalse(draft.canRedo());
        assertEquals("IDLE", draft.preview().action());
        assertEquals("IDLE", layout(draft).winner);
        assertFalse(layout(draft).nodes.get("result").formula().contains("WORK"));
    }

    @Test
    void sharedProductSurvivesUntilItsLastConsumerAndUndoRestoresCustomInputs() {
        var draft = draft();
        String product = NetworkRules.product("rain", "exposed");
        draft.connect(product, "WORK", .71);
        draft.connect(product, "EAT", -.21);
        var original = draft.preview();
        draft.removeAction("WORK");
        assertNull(draft.find(product, "WORK"));
        assertEquals(-.21, draft.find(product, "EAT").weight());
        assertTrue(layout(draft).positions.containsKey(product));
        draft.removeAction("EAT");
        assertFalse(layout(draft).positions.containsKey(product));
        assertTrue(draft.products().isEmpty());
        draft.undo();
        draft.undo();
        assertEquals(original, draft.preview());
        draft.redo();
        assertEquals(-.21, draft.find(product, "EAT").weight());
    }

    @Test
    void submissionContainsOnlyFinalMembershipAndWeights() {
        var draft = draft();
        UUID id = UUID.randomUUID();
        draft.addAction("ATTACK");
        draft.removeAction("ATTACK");
        draft.removeAction("EAT");
        draft.addAction("EAT");
        assertEquals(new NetworkEdit(id, List.of()), draft.edit(id));
        draft.addAction("ATTACK");
        draft.connect("danger", "ATTACK", .81);
        draft.connect("danger", "ATTACK", 1.17);
        draft.removeAction("EXPLORE");
        var submission = Edit.network(8, draft.edit(id));
        var received = Packets.JSON.fromJson(Packets.JSON.toJson(submission), Edit.class);
        assertEquals(submission, received);
        var edit = received.network();
        assertEquals(id, edit.id());
        assertEquals(List.of("ATTACK"), edit.added());
        assertEquals(List.of("EXPLORE"), edit.removed());
        assertEquals(NetworkRules.preset("ATTACK").size() + NetworkRules.preset("EXPLORE").size(),
                edit.changes().size());
        assertTrue(edit.changes().contains(new NetworkEdit.Change("danger", "ATTACK", null, 1.17)));
        var applied = NetworkRules.apply(NetworkRules.read(draft.original), edit.changes(), edit.added(), edit.removed());
        assertTrue(NetworkRules.diff(applied, NetworkRules.read(draft.preview())).isEmpty());
    }

    @Test
    void rejectedEditsLeaveHistoryAndMembershipIntact() {
        var draft = draft();
        assertThrows(NetworkRules.Invalid.class, () -> draft.removeAction("IDLE"));
        assertThrows(NetworkRules.Invalid.class, () -> draft.addAction("SLEEP"));
        assertThrows(NetworkRules.Invalid.class, () -> draft.addAction("EAT"));
        assertThrows(NetworkRules.Invalid.class, () -> draft.removeAction("ATTACK"));
        assertThrows(NetworkRules.Invalid.class, () -> draft.connect("danger", "ATTACK", .5));
        assertFalse(draft.canUndo());
        assertSame(draft.original, draft.preview());
    }
}
