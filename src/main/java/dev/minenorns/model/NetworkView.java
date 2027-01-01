package dev.minenorns.model;

import java.util.List;

/** Read-only forward pass for an authorized observer. Excludes private memories and training samples. */
public record NetworkView(String action, boolean sleeping, int nights, int grown, int tuned, int pruned,
                          List<Node> nodes, List<Edge> edges, Project project) {
    public record Node(String id, String formula, double value, boolean learned) {}
    public record Edge(String from, String to, double weight) {}

    /** Stable names for client translation. Target is a site type, never a position or memory. */
    public record Project(String kind, String stage, String target, int percent) {
        public Project {
            percent = Math.clamp(percent, 0, 100);
        }
    }

    public NetworkView(String action, boolean sleeping, int nights, int grown, int tuned, int pruned,
                       List<Node> nodes, List<Edge> edges) {
        this(action, sleeping, nights, grown, tuned, pruned, nodes, edges, null);
    }

    public NetworkView {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    public NetworkView withProject(Project project) {
        return new NetworkView(action, sleeping, nights, grown, tuned, pruned, nodes, edges, project);
    }
}
