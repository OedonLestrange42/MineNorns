package dev.minenorns.client.ui;

import dev.minenorns.agent.NetworkRules;
import dev.minenorns.agent.NetworkRules.Invalid;
import dev.minenorns.agent.SemanticNetwork.Wire;
import dev.minenorns.model.NetworkEdit.Change;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import dev.minenorns.model.NetworkView.Node;

import java.util.*;

/** An editable copy of the model's actual coefficients. No samples, scripts or arbitrary expressions. */
final class NetworkDraft {
    final NetworkView original;
    private final List<Wire> base;
    private final List<List<Wire>> history = new ArrayList<>();
    private int cursor;

    NetworkDraft(NetworkView view) {
        original = view;
        base = NetworkRules.read(view);
        history.add(base);
    }

    List<Wire> wires() { return history.get(cursor); }
    List<Change> changes() { return NetworkRules.diff(base, wires()); }
    boolean canUndo() { return cursor > 0; }
    boolean canRedo() { return cursor + 1 < history.size(); }
    void undo() { if (canUndo()) cursor--; }
    void redo() { if (canRedo()) cursor++; }

    Wire find(String from, String to) {
        for (Wire w : wires()) if (w.source().equals(from) && w.to().name().equals(to)) return w;
        return null;
    }

    List<String> products() {
        return wires().stream().map(Wire::source).filter(s -> s.contains("*")).distinct().toList();
    }

    private void update(List<Change> edits) {
        var next = NetworkRules.apply(wires(), edits);
        history.subList(cursor + 1, history.size()).clear();
        history.add(next);
        if (history.size() > 65) history.removeFirst();
        cursor = history.size() - 1;
    }

    void connect(String from, String to, Double weight) {
        var old = find(from, to);
        Double previous = old == null ? null : old.weight();
        if (!Objects.equals(previous, weight)) update(List.of(new Change(from, to, previous, weight)));
    }

    /** Products exist exactly while they have consumers. Change every consumer as a single operation. */
    void replace(String previous, String replacement) {
        if (Objects.equals(previous, replacement)) return;
        if (!products().contains(previous)) throw new Invalid("fixed");
        if (replacement != null && products().contains(replacement)) throw new Invalid("duplicate");
        var changes = new ArrayList<Change>();
        for (Wire w : wires()) if (w.source().equals(previous)) {
            changes.add(new Change(previous, w.to().name(), w.weight(), null));
            if (replacement != null) changes.add(new Change(replacement, w.to().name(), null, w.weight()));
        }
        update(changes);
    }

    /** Evaluate only the difference against the frozen input and eligibility set, retaining habituation. */
    NetworkView preview() {
        if (wires().equals(base)) return original;
        var values = new HashMap<String, Double>();
        var edges = new ArrayList<Edge>();
        var nodes = new ArrayList<Node>();
        var eligible = new LinkedHashSet<String>();
        for (Node n : original.nodes()) values.put(n.id(), n.value());
        for (Edge e : original.edges()) {
            if (NetworkRules.editable(e) || e.to().contains("*")) continue;
            if (e.to().equals("result")) eligible.add(e.from());
            edges.add(e);
        }
        for (String term : products()) {
            var args = term.split("[*]");
            double value = values.get(args[0]) * values.get(args[1]);
            nodes.add(new Node(term, term.replace("*", " × "), value, true));
            values.put(term, value);
            for (String arg : args) edges.add(new Edge(arg, term, 1));
        }
        for (Change c : changes()) if (eligible.contains(c.to())) {
            double delta = (c.after() == null ? 0 : c.after()) - (c.before() == null ? 0 : c.before());
            values.merge(c.to(), values.get(c.from()) * delta, Double::sum);
        }
        String winner = eligible.stream().max(Comparator.comparingDouble(values::get)).orElse(null);
        for (Node n : original.nodes()) if (!n.learned()) {
            if (n.id().equals("result") && winner != null && NetworkRules.actions().contains(winner))
                nodes.add(new Node("result", "argmax(eligible) → " + winner, values.get(winner), false));
            else nodes.add(new Node(n.id(), n.formula(), values.get(n.id()), false));
        }
        for (Wire w : wires()) edges.add(new Edge(w.source(), w.to().name(), w.weight()));
        return new NetworkView(original.action(), original.sleeping(), original.nights(), original.grown(),
                original.tuned(), original.pruned(), nodes, edges, original.project());
    }
}
