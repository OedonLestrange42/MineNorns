package dev.minenorns.agent;

import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.agent.SemanticNetwork.Cue;
import dev.minenorns.agent.SemanticNetwork.Wire;
import dev.minenorns.model.NetworkEdit.Change;
import dev.minenorns.model.NetworkView;

import java.util.*;

/** The same grammar governs saved programs, local previews and atomic server-side edits. */
public final class NetworkRules {
    private NetworkRules() {}

    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String reason) { super("minenorns.msg.network." + reason); }
    }

    private record Key(String source, Act action) {}
    private static final Map<String, Act> ACTIONS = new LinkedHashMap<>();
    private static final Map<String, Cue> CUES = new LinkedHashMap<>();
    static {
        for (Act action : Act.values()) ACTIONS.put(action.name(), action);
        for (Cue cue : Cue.values()) CUES.put(cue.id, cue);
    }
    public static List<String> actions() { return List.copyOf(ACTIONS.keySet()); }
    public static List<String> cues() { return List.copyOf(CUES.keySet()); }
    public static boolean editable(NetworkView.Edge edge) { return ACTIONS.containsKey(edge.to()); }

    public static String product(String left, String right) {
        var a = CUES.get(left);
        var b = CUES.get(right);
        if (a == null || b == null || a == b || a == Cue.ONE || b == Cue.ONE) throw new Invalid("factors");
        return a.ordinal() < b.ordinal() ? left + "*" + right : right + "*" + left;
    }

    private static Key key(String source, Act action) {
        if (action == null || source == null || source.length() > 48) throw new Invalid("fixed");
        if (source.startsWith("jev.") && !source.equals(action.language())) throw new Invalid("vote");
        if (!source.equals(action.language()) && !CUES.containsKey(source)) {
            int star = source.indexOf('*');
            if (star < 1 || !source.equals(product(source.substring(0, star), source.substring(star + 1))))
                throw new Invalid("fixed");
        }
        return new Key(source, action);
    }

    private static void weight(double value) {
        if (!Double.isFinite(value) || Math.abs(value) > 2) throw new Invalid("weight");
    }

    static void check(List<Wire> wires) {
        if (wires.size() > SemanticNetwork.MAX_EDGES) throw new Invalid("limit");
        var seen = new HashSet<Key>();
        var products = new HashSet<String>();
        var outputs = EnumSet.noneOf(Act.class);
        for (Wire w : wires) {
            if (!seen.add(key(w.source(), w.to()))) throw new Invalid("duplicate");
            weight(w.weight());
            outputs.add(w.to());
            if (w.source().contains("*")) products.add(w.source());
            if (w.stale() < 0 || w.stale() > 3) throw new Invalid("fixed");
        }
        if (outputs.size() != ACTIONS.size()) throw new Invalid("last");
        if (products.size() > SemanticNetwork.MAX_TERMS) throw new Invalid("limit");
    }

    public static List<Wire> read(NetworkView view) {
        return view.edges().stream().filter(NetworkRules::editable)
                .map(e -> new Wire(e.from(), ACTIONS.get(e.to()), e.weight(), 0)).toList();
    }

    private static Map<Key, Wire> index(List<Wire> wires) {
        var result = new LinkedHashMap<Key, Wire>();
        for (Wire w : wires) result.put(new Key(w.source(), w.to()), w);
        return result;
    }

    public static List<Change> diff(List<Wire> before, List<Wire> after) {
        var old = index(before);
        var next = index(after);
        var keys = new LinkedHashSet<>(old.keySet());
        keys.addAll(next.keySet());
        var result = new ArrayList<Change>();
        for (Key k : keys) {
            Double a = old.containsKey(k) ? old.get(k).weight() : null;
            Double b = next.containsKey(k) ? next.get(k).weight() : null;
            if (!Objects.equals(a, b)) result.add(new Change(k.source, k.action.name(), a, b));
        }
        return List.copyOf(result);
    }

    /** Unrelated learning may continue while the user edits a frozen forward pass. */
    public static List<Wire> apply(List<Wire> current, List<Change> changes) {
        if (changes == null || changes.isEmpty() || changes.size() > 2 * SemanticNetwork.MAX_EDGES)
            throw new Invalid("limit");
        var next = index(current);
        var touched = new HashSet<Key>();
        for (var change : changes) {
            if (change == null || Objects.equals(change.before(), change.after())) throw new Invalid("duplicate");
            var k = key(change.from(), ACTIONS.get(change.to()));
            if (!touched.add(k)) throw new Invalid("duplicate");
            if (change.before() != null) weight(change.before());
            if (change.after() != null) weight(change.after());
            Wire old = next.get(k);
            if (!Objects.equals(old == null ? null : old.weight(), change.before())) throw new Invalid("stale");
            if (change.after() == null) next.remove(k);
            else next.put(k, new Wire(k.source, k.action, change.after(), 0));
        }
        var result = List.copyOf(next.values());
        check(result);
        return result;
    }
}
