package dev.minenorns.client.ui;

import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import dev.minenorns.model.NetworkView.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NetworkLayoutTest {
    private static Node node(String id, double v) { return new Node(id, id, v, id.contains("*")); }

    private static NetworkView view() {
        return new NetworkView("HOME", false, 0, 1, 0, 0, List.of(node("rain", 1),
                node("exposed", .5), node("rain*exposed", .5), node("HOME", .7), node("IDLE", .1),
                node("REST", .4), node("unused", 0), node("result", .7)),
                List.of(new Edge("rain", "rain*exposed", 1), new Edge("exposed", "rain*exposed", 1),
                        new Edge("rain*exposed", "HOME", .85), new Edge("rain", "REST", .4),
                        new Edge("HOME", "result", 1), new Edge("REST", "result", 1), new Edge("IDLE", "result", 1)));
    }

    @Test
    void traceKeepsSharedInputsAndBothBestActions() {
        var layout = new NetworkLayout(view(), false);
        assertEquals("HOME", layout.winner);
        assertEquals(6, layout.positions.size());
        assertFalse(layout.positions.containsKey("IDLE"));
        assertFalse(layout.positions.containsKey("unused"));
        assertEquals(6, layout.links.size());
        for (var edge : layout.links) {
            var a = layout.positions.get(edge.from());
            var b = layout.positions.get(edge.to());
            assertTrue(b.x() > a.x() + NetworkLayout.W);
        }
    }

    @Test
    void fullGraphRetainsDisconnectedSensorsAndHitTestsDraggedCardsOnTop() {
        var view = view();
        var layout = new NetworkLayout(view, true);
        assertEquals(view.nodes().size(), layout.positions.size());
        assertEquals(view.edges().size(), layout.links.size());
        var p = layout.positions.get("HOME");
        assertEquals("HOME", layout.hit(p.x(), p.y()));
        layout.place("rain", p);
        assertEquals("rain", layout.hit(p.x() + 6, p.y() + 7));
        assertNull(layout.hit(-100, -100));
        assertEquals(view, view());
    }

    @Test
    void progressStaysWithinItsTrackAndDoesNotRearrangeTheGraph() {
        var original = view();
        var layout = new NetworkLayout(original, true);
        for (int value : new int[]{-1, 0, 69, 100, 101}) {
            var project = new NetworkView.Project("SKETCH", "OBSERVE", "FLOWERS", value);
            assertEquals(Math.clamp(value, 0, 100), project.percent());
            var updated = new NetworkLayout(original.withProject(project), true);
            assertEquals(layout.positions, updated.positions);
            assertEquals(layout.links, updated.links);
            assertNull(original.project());
        }
    }

    @Test
    void compactHeaderKeepsIntentAndMakesRoomForAnInterruption() {
        int space = 320 - 26 - 53 - 43;
        var active = NetworkPanel.Header.fit(space, 124, 24, 55, 100, true);
        assertEquals(124, active.title());
        assertTrue(active.bar() >= 30);
        assertTrue(active.percentOffset() + 24 <= space);
        assertFalse(active.showAction());
        assertFalse(active.showCounts());

        var paused = NetworkPanel.Header.fit(space, 114, 24, 72, 100, false);
        assertTrue(paused.showAction());
        assertEquals(0, paused.bar());
        assertTrue(paused.percentOffset() + 24 < paused.actionOffset());
        assertTrue(paused.actionOffset() + 72 <= space);
        assertFalse(paused.showCounts());

        var empty = NetworkPanel.Header.fit(space, 0, 24, 72, 100, false);
        assertEquals(0, empty.actionOffset());
        assertTrue(empty.showAction());
        assertTrue(empty.showCounts());

        var wide = NetworkPanel.Header.fit(650, 124, 24, 55, 100, true);
        assertTrue(wide.showAction());
        assertTrue(wide.showCounts());
        assertTrue(wide.actionOffset() + 55 + 12 + 100 <= 650);
    }
}
