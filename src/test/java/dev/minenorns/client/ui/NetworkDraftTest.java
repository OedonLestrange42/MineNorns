package dev.minenorns.client.ui;

import dev.minenorns.agent.NetworkRules;
import dev.minenorns.agent.SemanticNetwork;
import dev.minenorns.model.NetworkView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NetworkDraftTest {
    private static NetworkDraft draft() {
        var program = new SemanticNetwork(null, () -> {}).snapshot();
        var inputs = List.of(new NetworkView.Node("rain", "rain", 1, false),
                new NetworkView.Node("exposed", "exposed", .5, false),
                new NetworkView.Node("danger", "danger", .2, false),
                new NetworkView.Node("IDLE", "IDLE", .1, false),
                new NetworkView.Node("result", "argmax", .1, false));
        var links = new java.util.ArrayList<>(program.wires().stream().map(w ->
                new NetworkView.Edge(w.source(), w.to().name(), w.weight())).toList());
        links.add(new NetworkView.Edge("IDLE", "result", 1));
        return new NetworkDraft(new NetworkView("IDLE", false, 0, 0, 0, 0, inputs, links));
    }

    @Test
    void previewEditsProductConsumersAndSupportsUndoWithoutTouchingOriginal() {
        var draft = draft();
        var product = NetworkRules.product("exposed", "rain");
        assertEquals("rain*exposed", product);
        draft.connect(product, "IDLE", 1.);
        draft.connect(product, "HOME", -.2);
        assertEquals(.6, draft.preview().nodes().stream().filter(n -> n.id().equals("IDLE"))
                .findFirst().orElseThrow().value(), 1e-8);
        draft.replace(product, "rain*danger");
        assertEquals(2, draft.changes().size());
        assertEquals(-.2, draft.find("rain*danger", "HOME").weight());
        assertNull(draft.find(product, "HOME"));
        draft.replace("rain*danger", null);
        assertTrue(draft.changes().isEmpty());
        draft.undo();
        assertEquals(List.of("rain*danger"), draft.products());
        draft.redo();
        assertTrue(draft.products().isEmpty());
        draft.undo();
        draft.connect("rain*danger", "IDLE", -.25);
        assertFalse(draft.canRedo());
        assertFalse(draft.original.nodes().stream().anyMatch(NetworkView.Node::learned));
    }

    @Test
    void positionsAreIndependentPerModeAndMalformedCoordinatesAreIgnored(@TempDir Path root) throws Exception {
        var path = root.resolve("layout.json");
        var layout = new NetworkPositions(path);
        var p = new NetworkLayout.Pos(75, -132);
        layout.forMode(true).put("rain", p);
        assertTrue(layout.save());
        assertEquals(p, new NetworkPositions(path).forMode(true).get("rain"));
        assertTrue(new NetworkPositions(path).forMode(false).isEmpty());
        Files.writeString(path, "{\"overview\":{\"rain\":{\"x\":99999,\"y\":10}}}");
        assertTrue(new NetworkPositions(path).forMode(true).isEmpty());
    }
}
