package dev.minenorns.client.ui;

import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import dev.minenorns.model.NetworkView.Node;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Layout in canvas coordinates. Dragging never changes a server-side connection or coefficient. */
final class NetworkLayout {
    static final int W = 102, H = 32, PITCH = 41, STEP = 165;
    record Pos(double x, double y) {}
    final Map<String, Pos> positions = new LinkedHashMap<>();
    final Map<String, Node> nodes = new LinkedHashMap<>();
    final List<Edge> links = new ArrayList<>();
    private final Map<String, List<String>> inputs = new LinkedHashMap<>();
    final String winner;

    NetworkLayout(NetworkView view, boolean all) {
        for (var node : view.nodes()) nodes.put(node.id(), node);
        for (Edge e : view.edges()) {
            if (nodes.containsKey(e.from()) && nodes.containsKey(e.to()))
                inputs.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(e.from());
        }
        var ranked = new ArrayList<>(inputs.getOrDefault("result", List.of()));
        ranked.sort(Comparator.comparingDouble((String id) -> -nodes.get(id).value()));
        winner = ranked.isEmpty() ? view.action() : ranked.getFirst();
        // Trace the actual winner and the strongest alternative. Keep all ancestors, even shared ones.
        var visible = new LinkedHashSet<String>();
        if (all) {
            for (var node : view.nodes()) if (action(node.id())) ancestors(node.id(), visible);
            visible.addAll(nodes.keySet());
        } else if (!ranked.isEmpty()) {
            ranked.stream().limit(2).forEach(id -> ancestors(id, visible));
            visible.add("result");
        } else {
            if (nodes.containsKey(view.action())) ancestors(view.action(), visible);
            if (visible.size() < 2) nodes.keySet().stream().filter(NetworkLayout::action)
                    .filter(inputs::containsKey).limit(2).forEach(id -> ancestors(id, visible));
            if (visible.isEmpty()) visible.addAll(nodes.keySet());
        }
        var sources = new ArrayList<String>();
        var products = new ArrayList<String>();
        var actions = new ArrayList<String>();
        var output = new ArrayList<String>();
        var spare = new ArrayList<String>();
        Set<String> connected = new LinkedHashSet<>();
        for (var edge : view.edges()) {
            if (!visible.contains(edge.from()) || !visible.contains(edge.to())) continue;
            links.add(edge);
            connected.add(edge.from());
            connected.add(edge.to());
        }
        for (String id : visible) {
            if (id.equals("result")) output.add(id);
            else if (action(id)) actions.add(id);
            else if (nodes.get(id).learned()) products.add(id);
            else if (all && !connected.contains(id)) spare.add(id);
            else sources.add(id);
        }
        int x = 0;
        for (var column : List.of(sources, products, actions, output)) {
            if (column.isEmpty()) continue;
            int rows = column.size();
            double pitch = rows < 2 ? 0 : Math.clamp((sources.size() - 1.) * PITCH / (rows - 1.) * .72,
                    PITCH, PITCH * 1.9);
            if (column == sources) pitch = PITCH;
            for (int i = 0; i < rows; i++) positions.put(column.get(i), new Pos(x, (i - (rows - 1.) / 2) * pitch));
            x += STEP;
        }
        double bottom = positions.values().stream().mapToDouble(Pos::y).max().orElse(0) + PITCH + 12;
        for (int i = 0; i < spare.size(); i++)
            positions.put(spare.get(i), new Pos(i % 3 * STEP, bottom + i / 3 * PITCH));
        // Order input sockets vertically so the wires of a single node do not cross.
        links.sort(Comparator.comparingDouble(e -> positions.get(e.from()).y()));
    }

    private void ancestors(String id, Set<String> seen) {
        if (!seen.add(id)) return;
        for (String source : inputs.getOrDefault(id, List.of())) ancestors(source, seen);
    }

    static boolean action(String id) { return !id.isEmpty() && Character.isUpperCase(id.charAt(0)); }

    String hit(double x, double y) {
        String hit = null;
        for (var entry : positions.entrySet()) {
            Pos p = entry.getValue();
            if (x >= p.x - 3 && x <= p.x + W + 3 && y >= p.y && y <= p.y + H) hit = entry.getKey();
        }
        return hit;
    }

    /** Last dragged card also gets drawn last. */
    void place(String id, Pos pos) {
        if (positions.remove(id) != null) positions.put(id, pos);
    }
}
