package dev.minenorns.client.ui;

import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import dev.minenorns.model.NetworkView.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetworkFocusTest {
    private static final Node RAIN = new Node("rain", "raining ? 1 : 0", 1, false);
    private static final Node EXPOSED = new Node("exposed", "under cover ? 0 : 1", 1, false);
    private static final Node WET = new Node("rain*exposed", "rain × exposed", 1, true);
    private static final Node HOME = new Node("HOME", "sum(w × x)", .72, false);
    private static final Edge INPUT = new Edge(RAIN.id(), WET.id(), 1);
    private static final Edge SECOND = new Edge(EXPOSED.id(), WET.id(), 1);
    private static final Edge OUTPUT = new Edge(WET.id(), HOME.id(), .9);
    private static final Edge DIRECT = new Edge(RAIN.id(), HOME.id(), -.18);

    @Test
    void followsTheActionOrTracesBothDirectionsOfAPinnedNode() {
        var graph = new NetworkView("HOME", false, 0, 1, 0, 0, List.of(RAIN, EXPOSED, WET, HOME),
                List.of(INPUT, SECOND, OUTPUT, DIRECT));
        assertEquals(new NetworkFocus(3, List.of(OUTPUT, DIRECT)), NetworkFocus.resolve(graph, null));
        assertEquals(new NetworkFocus(2, List.of(INPUT, SECOND, OUTPUT)), NetworkFocus.resolve(graph, WET.id()));
    }

    @Test
    void recoversAfterNightlyPruningWithoutReusingTheOldIndex() {
        var graph = new NetworkView("HOME", false, 1, 1, 0, 1, List.of(RAIN, HOME, EXPOSED), List.of(DIRECT));
        assertEquals(new NetworkFocus(1, List.of(DIRECT)), NetworkFocus.resolve(graph, WET.id()));
        var sleeping = new NetworkView("SLEEP", true, 1, 1, 0, 1, graph.nodes(), graph.edges());
        assertEquals(new NetworkFocus(0, List.of(DIRECT)), NetworkFocus.resolve(sleeping, null));
        assertEquals(new NetworkFocus(2, List.of()), NetworkFocus.resolve(sleeping, EXPOSED.id()));
    }
}
