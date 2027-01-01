package dev.minenorns.client.ui;

import dev.minenorns.model.NetworkView;

import java.util.List;

/** Resolve by node ID after growth or pruning. Indices are only valid for this snapshot. */
record NetworkFocus(int index, List<NetworkView.Edge> links) {
    static NetworkFocus resolve(NetworkView view, String pinned) {
        int index = 0;
        for (int i = 0; i < view.nodes().size(); i++) {
            String id = view.nodes().get(i).id();
            if (id.equals(pinned)) {
                index = i;
                break;
            }
            if (id.equals(view.action())) index = i;
        }
        String id = view.nodes().get(index).id();
        var links = view.edges().stream().filter(e -> e.from().equals(id) || e.to().equals(id)).toList();
        return new NetworkFocus(index, links);
    }
}
