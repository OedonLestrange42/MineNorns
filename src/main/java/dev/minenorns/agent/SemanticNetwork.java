package dev.minenorns.agent;

import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.NetworkEdit.Change;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A sparse feed-forward policy. Its vocabulary is deliberately small: observed
 * scalars, answers to a natural-language question, products, and weighted sums.
 * The saved list of wires IS the program. No executable strings or gradient tape.
 */
public final class SemanticNetwork {
    public enum Act {
        IDLE("Pause and look around"), WANDER("Walk somewhere new nearby"),
        WATCH("Watch the visitor"), APPROACH("Move closer to the visitor"),
        RETREAT("Step away from the visitor"), REST("Rest here"),
        HOME("Return home"), VISIT("Visit a familiar place"),
        EXPLORE("Investigate something in sight"), EAT("Eat from my provisions"),
        WORK("Attend to the workstation"), HORSE("Look at the horse"),
        SPEAK("Greet the visitor"), ATTACK("Strike a hostile monster within reach");

        final String meaning;
        Act(String meaning) { this.meaning = meaning; }
        public String language() { return "jev." + name().toLowerCase(Locale.ROOT); }
        public NetworkView.Node vote(double value) {
            return new NetworkView.Node(language(), "Jev P(" + meaning + " | scene)", value, false);
        }
        public NetworkView.Node output(Double score, int recent) {
            String formula = "sum(w × x) - 0.18 × " + recent + " (last 5)";
            return new NetworkView.Node(name(), score == null ? formula + " [inactive]" : formula,
                    score == null ? 0 : score, false);
        }
    }

    public enum Cue {
        ONE("1"), FATIGUE("fatigue / 100"), HUNGER("hunger / 100"), FEAR("fear / 100"),
        RAIN("raining ? 1 : 0"), EXPOSED("under cover ? 0 : 1"), DANGER("hostile in sight ? 1 : 0"),
        DUSK("clip((dayTick - 11000) / 7000) before sleep, else 0"),
        AWAY("clip(distance(home) / radius)"), COMPANY("visitor visible ? 1 : 0"),
        NEAR("clip(1 - distance(visitor) / 12)"), TRUST("clip((trust + affection - resentment + 50) / 100)"),
        CONTACT("clip(1 - ticks since conversation / 400)"), ANIMALS("clip(animals / 3)"),
        NOVEL("unremembered site in sight ? 1 : 0"), SHELTER("visible dry spot ? 1 : 0"),
        PROMISE("remember a promise about a reachable place ? 1 : 0"),
        CURIOUS("curiosity / 100"), SOCIAL("sociability / 100"),
        PURPOSE("clip(drive + interest + context - distance / 60)"),
        FOCUS("committed ? 0.5 + 0.5 × progress : 0"),
        SOLITUDE("clip(recent contact / 1200 + 0.4 × committed)"),
        VARIETY("clip(ticks since this subject / 2400)"),
        DESTINATION("desired place: known ? 1 : asking directions ? 0.8 : 0");

        final String formula;
        final String id;
        Cue(String formula) {
            this.formula = formula;
            id = name().toLowerCase(Locale.ROOT);
        }
    }

    static final String QUESTION = "Which available action best fits my needs, memories and surroundings now?";
    static final int MAX_EDGES = 76, MAX_TERMS = 15, MAX_TRIALS = 96;
    private static final int FORMAT = 3;
    private static final Wire DESTINATION = new Wire("destination", Act.VISIT, 1.05, 0);
    static final List<Wire> PRESETS = presets();
    private static final Cue[] CUES = Cue.values();
    private static final Map<String, Cue> BY_ID = new LinkedHashMap<>();
    static { for (Cue cue : CUES) BY_ID.put(cue.id, cue); }

    public record Wire(String source, Act to, double weight, int stale) {}
    // Quantized traces keep the complete replay set well below the NBT string limit.
    public record Trial(Act action, List<Integer> inputs, int probability, int reward) {
        public Trial { inputs = List.copyOf(inputs); }
    }
    public record Snapshot(int format, List<Wire> wires, List<Trial> trials, long lastNight,
                           int nights, int grown, int tuned, int pruned, int samples) {
        public Snapshot {
            wires = List.copyOf(wires);
            trials = List.copyOf(trials);
        }
    }
    record Choice(Act action, List<Integer> inputs, int probability) {}

    private final List<Wire> wires = new ArrayList<>();
    private final EnumSet<Act> enabled;
    private final List<Trial> trials = new ArrayList<>();
    private final Map<String, Double> values = new LinkedHashMap<>();
    private final Runnable dirty;
    private final EnumMap<Act, Integer> recent = new EnumMap<>(Act.class);
    private Act winner;
    private long lastNight = Long.MIN_VALUE;
    private int nights, grown, tuned, pruned, samples;

    public SemanticNetwork(Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        if (saved != null && (saved.format() == 1 || saved.format() == 2)) saved = upgrade(saved);
        if (saved != null && valid(saved)) {
            wires.addAll(saved.wires());
            trials.addAll(saved.trials());
            lastNight = saved.lastNight();
            nights = saved.nights();
            grown = saved.grown();
            tuned = saved.tuned();
            pruned = saved.pruned();
            samples = saved.samples();
        } else {
            // New powers are opt-in. Existing worlds retain their exact saved membership and weights.
            for (Wire wire : PRESETS) if (wire.to() != Act.ATTACK) wires.add(wire);
        }
        enabled = NetworkRules.outputs(wires);
        trials.removeIf(t -> !enabled.contains(t.action()));
    }

    /** New sensory channels have no evidence in the old traces. Keep all learned weights. */
    private static Snapshot upgrade(Snapshot old) {
        int width = old.format() == 1 ? Cue.PURPOSE.ordinal() : Cue.DESTINATION.ordinal();
        if (old.trials().stream().anyMatch(t -> t.inputs().size() != width)) return null;
        var padded = old.trials().stream().map(t -> {
            var inputs = new ArrayList<>(t.inputs());
            while (inputs.size() < CUES.length) inputs.add(0);
            return new Trial(t.action(), inputs, t.probability(), t.reward());
        }).toList();
        var updated = new ArrayList<>(old.wires());
        var additions = new ArrayList<Wire>();
        if (old.format() == 1) additions.addAll(motivation());
        additions.add(DESTINATION);
        for (Wire w : additions) {
            if (updated.size() >= MAX_EDGES) break;
            if (updated.stream().noneMatch(x -> x.source().equals(w.source()) && x.to() == w.to())) updated.add(w);
        }
        return new Snapshot(FORMAT, updated, padded, old.lastNight(), old.nights(), old.grown(),
                old.tuned(), old.pruned(), old.samples());
    }

    private static List<Wire> motivation() {
        return List.of(new Wire("purpose", Act.EXPLORE, .84, 0),
                new Wire("focus", Act.EXPLORE, .44, 0), new Wire("variety", Act.EXPLORE, .21, 0),
                new Wire("solitude", Act.APPROACH, -.72, 0), new Wire("solitude", Act.WATCH, -.65, 0),
                new Wire("solitude", Act.SPEAK, -.65, 0));
    }

    /** One shared template per action for initial seeding and later additions from the palette. */
    private static List<Wire> presets() {
        var all = new ArrayList<Wire>();
        for (Act act : Act.values()) all.add(new Wire(act.language(), act, .62, 0));
        all.addAll(List.of(
                new Wire("one", Act.IDLE, .10, 0),
                new Wire("curious", Act.WANDER, .58, 0),
                new Wire("company", Act.WATCH, .22, 0),
                new Wire("contact", Act.WATCH, .25, 0),
                new Wire("social", Act.APPROACH, .32, 0),
                new Wire("trust", Act.APPROACH, .24, 0),
                new Wire("fear", Act.RETREAT, 1.15, 0),
                new Wire("danger", Act.HOME, .89, 0),
                new Wire("fatigue", Act.REST, .95, 0),
                new Wire("dusk", Act.HOME, .45, 0),
                new Wire("away", Act.HOME, .27, 0),
                new Wire("promise", Act.VISIT, .63, 0),
                new Wire("curious", Act.VISIT, .48, 0),
                DESTINATION,
                new Wire("novel", Act.EXPLORE, .13, 0),
                new Wire("shelter", Act.EXPLORE, .32, 0),
                new Wire("hunger", Act.EAT, 1.18, 0),
                new Wire("curious", Act.WORK, .59, 0),
                new Wire("animals", Act.HORSE, .37, 0),
                new Wire("social", Act.SPEAK, .60, 0),
                new Wire("danger", Act.ATTACK, 1.45, 0)));
        all.addAll(motivation());
        return List.copyOf(all);
    }

    boolean enabled(Act action) { return enabled.contains(action); }

    public Snapshot snapshot() {
        return new Snapshot(FORMAT, wires, trials, lastNight, nights, grown, tuned, pruned, samples);
    }

    void edit(List<Change> changes) {
        edit(new NetworkEdit(null, changes));
    }

    void edit(NetworkEdit edit) {
        var next = NetworkRules.apply(wires, edit.changes(), edit.added(), edit.removed());
        wires.clear();
        wires.addAll(next);
        for (String id : edit.removed()) {
            Act act = Act.valueOf(id);
            enabled.remove(act);
            recent.remove(act);
            trials.removeIf(t -> t.action() == act);
            values.remove(id);
            values.remove(act.language());
        }
        for (String id : edit.added()) enabled.add(Act.valueOf(id));
        // Only the candidates present at the last evaluation have known eligibility.
        winner = null;
        if (!values.isEmpty()) {
            List<Integer> inputs = Arrays.stream(CUES).map(c -> percent(values.get(c.id))).toList();
            values.keySet().removeIf(k -> k.contains("*"));
            for (String term : products()) values.put(term, input(term, inputs, 0));
            double best = Double.NEGATIVE_INFINITY;
            for (Act act : enabled) if (values.containsKey(act.name())) {
                double score = predict(act, inputs, percent(values.get(act.language()))) - .18 * recent.getOrDefault(act, 0);
                values.put(act.name(), score);
                if (score > best) {
                    winner = act;
                    best = score;
                }
            }
        }
        dirty.run();
    }

    private static boolean valid(Snapshot s) {
        if (s.format() != FORMAT || s.nights() < 0 || s.samples() < 0 || s.grown() < 0 || s.tuned() < 0
                || s.pruned() < 0 || s.wires().size() > MAX_EDGES || s.trials().size() > MAX_TRIALS) return false;
        try {
            NetworkRules.check(s.wires());
        } catch (NetworkRules.Invalid invalid) {
            return false;
        }
        return s.trials().stream().allMatch(t -> t.action() != null && t.inputs().size() == CUES.length
                && t.inputs().stream().allMatch(i -> i >= 0 && i <= 100)
                && t.probability() >= -1 && t.probability() <= 100 && Math.abs((long)t.reward()) <= 100);
    }

    private static double unit(double x) { return Double.isFinite(x) ? Math.clamp(x, 0, 1) : 0; }
    private static int percent(double x) { return (int)Math.round(100 * unit(x)); }
    private static double feature(List<Integer> inputs, String key) {
        return inputs.get(BY_ID.get(key).ordinal()) * .01;
    }

    private static double input(String source, List<Integer> inputs, int probability) {
        if (source.startsWith("jev.")) return Math.max(0, probability) * .01;
        int split = source.indexOf('*');
        if (split < 0) return feature(inputs, source);
        return feature(inputs, source.substring(0, split)) * feature(inputs, source.substring(split + 1));
    }

    private double predict(Act action, List<Integer> inputs, int probability) {
        double sum = 0;
        for (Wire wire : wires) if (wire.to() == action)
            sum += wire.weight() * input(wire.source(), inputs, probability);
        return sum;
    }

    /** Score only currently legal actions. Short-term habituation keeps exploration deterministic. */
    Choice choose(Map<Cue, Double> observations, List<Act> allowed, double[] probabilities) {
        if (allowed.isEmpty()) throw new IllegalArgumentException("No legal actions");
        values.clear();
        List<Integer> inputs = Arrays.stream(CUES)
                .map(cue -> cue == Cue.ONE ? 100 : percent(observations.getOrDefault(cue, 0.0))).toList();
        for (Cue cue : CUES) values.put(cue.id, feature(inputs, cue.id));
        for (String term : products()) values.put(term, input(term, inputs, 0));
        recent.clear();
        for (int i = Math.max(0, trials.size() - 5); i < trials.size(); i++)
            recent.merge(trials.get(i).action(), 1, Integer::sum);
        double best = Double.NEGATIVE_INFINITY;
        Choice result = null;
        for (int i = 0; i < allowed.size(); i++) {
            Act act = allowed.get(i);
            if (!enabled.contains(act)) continue;
            // -1 means no model observation. A missing answer is not evidence against Jev.
            int p = probabilities.length == allowed.size() ? percent(probabilities[i]) : -1;
            values.put(act.language(), Math.max(0, p) * .01);
            double score = predict(act, inputs, p) - .18 * recent.getOrDefault(act, 0);
            values.put(act.name(), score);
            if (score > best) {
                result = new Choice(act, inputs, p);
                best = score;
            }
        }
        if (result == null) return choose(observations, List.of(Act.IDLE), new double[0]);
        winner = result.action();
        return result;
    }

    /** Only the action actually attempted gets credit. Interrupted choices are not successes. */
    void record(Choice choice, double reward) {
        if (!enabled.contains(choice.action())) return;
        if (trials.size() == MAX_TRIALS) trials.removeFirst();
        trials.add(new Trial(choice.action(), choice.inputs(), choice.probability(),
                (int)Math.round(100 * Math.clamp(reward, -1, 1))));
        samples++;
        if (samples % 4 == 0) grow(choice.action());
        dirty.run();
    }

    private Set<String> products() {
        var terms = new LinkedHashSet<String>();
        for (Wire wire : wires) if (wire.source().contains("*")) terms.add(wire.source());
        return terms;
    }

    private List<Trial> examples(Act act) {
        return trials.stream().filter(t -> t.action() == act).toList();
    }

    private record Revision(String source, double delta, double gain) {}

    /**
     * Try one local code edit against recorded outcomes. Fit on alternating trials
     * by a one-dimensional ridge solve. Require reduced squared error on the other
     * trials as well. There is no gradient propagation through the graph or Jev.
     */
    private static Revision propose(String source, double weight, List<Trial> data, double[] residual,
                                    double limit, double complexity) {
        double xy = 0, xx = 0;
        for (int i = 0; i < data.size(); i += 2) {
            Trial t = data.get(i);
            double x = input(source, t.inputs(), t.probability());
            xy += x * residual[i];
            xx += x * x;
        }
        double change = Math.clamp(xy / (xx + .65), -limit, limit);
        double delta = Math.round((Math.clamp(weight + change, -2, 2) - weight) * 1000) * .001;
        if (Math.abs(delta) < .01) return null;
        double gain = 0;
        for (int i = 1; i < data.size(); i += 2) {
            Trial t = data.get(i);
            double dx = delta * input(source, t.inputs(), t.probability());
            gain += dx * (2 * residual[i] - dx);
        }
        gain = gain / (data.size() / 2) - complexity;
        return gain > .0001 ? new Revision(source, delta, gain) : null;
    }

    private double[] errors(List<Trial> data) {
        return data.stream().mapToDouble(t -> t.reward() * .01 - predict(t.action(), t.inputs(), t.probability())).toArray();
    }

    /** Search novel direct connections, shared concepts and pairwise conjunctions. */
    private void grow(Act action) {
        if (wires.size() >= MAX_EDGES) return;
        var data = examples(action);
        if (data.size() < 4) return;
        var used = new HashSet<String>();
        for (Wire wire : wires) if (wire.to() == action) used.add(wire.source());
        var terms = products();
        var candidates = new LinkedHashSet<>(BY_ID.keySet());
        candidates.add(action.language());
        candidates.addAll(terms);
        if (terms.size() < MAX_TERMS) {
            for (Cue a : CUES) for (Cue b : CUES)
                if (a != Cue.ONE && a.ordinal() < b.ordinal()) candidates.add(a.id + "*" + b.id);
        }
        candidates.removeAll(used);
        double[] residual = errors(data);
        Revision best = null;
        for (String key : candidates) {
            double cost = key.contains("*") && !terms.contains(key) ? .012 : .006;
            Revision candidate = propose(key, 0, data, residual, .42, cost);
            if (candidate != null && (best == null || candidate.gain() > best.gain())) best = candidate;
        }
        if (best != null) {
            wires.add(new Wire(best.source(), action, best.delta(), 0));
            grown++;
        }
    }

    /** Exactly once per actual sleeping night, even across save/reload or a backwards clock change. */
    public boolean consolidate(long day) {
        if (day <= lastNight) return false;
        lastNight = day;
        nights++;
        tuned = pruned = 0;
        for (Act act : enabled) {
            List<Trial> data = examples(act);
            if (data.size() < 2) continue;
            int count = (int)wires.stream().filter(w -> w.to() == act).count();
            for (int i = wires.size() - 1; i >= 0; i--) {
                Wire old = wires.get(i);
                if (old.to() != act) continue;
                if (old.source().equals(act.language()) && data.stream().noneMatch(t -> t.probability() >= 0)) continue;
                double[] residual = errors(data);
                var edit = propose(old.source(), old.weight(), data, residual, .18, .0002);
                double weight = old.weight();
                if (edit != null) {
                    weight = Math.clamp(weight + edit.delta(), -2, 2);
                    tuned++;
                }
                double harm = 0;
                for (int j = 0; j < data.size(); j++) {
                    Trial t = data.get(j);
                    double x = input(old.source(), t.inputs(), t.probability());
                    double without = residual[j] + old.weight() * x;
                    harm += weight * x * (2 * without - weight * x);
                }
                int stale = harm / data.size() < .001 ? old.stale() + 1 : 0;
                if (count > 1 && (stale >= 3 || Math.abs(weight) < .025)) {
                    wires.remove(i);
                    count--;
                    pruned++;
                } else wires.set(i, new Wire(old.source(), act, weight, Math.min(stale, 3)));
            }
            grow(act);
        }
        trials.clear();
        values.clear();
        recent.clear();
        winner = null;
        dirty.run();
        return true;
    }

    NetworkView view(String action) {
        var nodes = new ArrayList<NetworkView.Node>();
        var edges = new ArrayList<NetworkView.Edge>();
        for (Cue c : CUES) nodes.add(node(c.id, c.formula, false));
        for (Act act : enabled) nodes.add(act.vote(values.getOrDefault(act.language(), 0.)));
        for (String term : products()) {
            nodes.add(node(term, term.replace("*", " × "), true));
            for (String arg : term.split("[*]")) edges.add(new NetworkView.Edge(arg, term, 1));
        }
        for (Act act : enabled) nodes.add(act.output(values.get(act.name()), recent.getOrDefault(act, 0)));
        boolean bed = action.equals("SEEK_BED"), asleep = action.equals("SLEEP");
        nodes.add(new NetworkView.Node("night", "(18000 ≤ t < 23000) × safe to sleep", bed || asleep ? 1 : 0, false));
        nodes.add(new NetworkView.Node("lying", "pose == sleeping", asleep ? 1 : 0, false));
        nodes.add(new NetworkView.Node("SEEK_BED", "night × (1 - lying)", bed ? 1 : 0, false));
        nodes.add(new NetworkView.Node("SLEEP", "night × lying", asleep ? 1 : 0, false));
        for (String out : List.of("SEEK_BED", "SLEEP")) {
            edges.add(new NetworkView.Edge("night", out, 1));
            edges.add(new NetworkView.Edge("lying", out, out.equals("SLEEP") ? 1 : -1));
        }
        String result = bed || asleep ? action : winner == null ? "" : winner.name();
        nodes.add(new NetworkView.Node("result", (asleep || bed ? "night gate" : "argmax(eligible)") +
                (result.isEmpty() ? "" : " → " + result), asleep || bed ? 1 : values.getOrDefault(result, 0.), false));
        if (asleep || bed) edges.add(new NetworkView.Edge(action, "result", 1));
        else for (Act act : enabled) if (values.containsKey(act.name()))
            edges.add(new NetworkView.Edge(act.name(), "result", 1));
        for (Wire wire : wires) edges.add(new NetworkView.Edge(wire.source(), wire.to().name(), wire.weight()));
        return new NetworkView(action, action.equals("SLEEP"), nights, grown, tuned, pruned, nodes, edges);
    }

    private NetworkView.Node node(String key, String formula, boolean learned) {
        return new NetworkView.Node(key, formula, values.getOrDefault(key, key.equals("one") ? 1.0 : 0.0), learned);
    }
}
