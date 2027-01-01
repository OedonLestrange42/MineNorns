package dev.minenorns.agent;

import dev.minenorns.model.Norn;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Compile a creator's tree once per profile. Only the names and hints leave the server. */
public final class Repertoire {
    private static final String RYE = "minecraft:honey_bottle|Rye Whiskey";
    private static final String TIN = "minecraft:iron_nugget|Tin Can";
    private static final Set<String> ROUTE = Set.of("walk", "home", "wait", "hold", "emote");

    public record Action(String name, String description, List<ScriptNode> steps,
                         boolean ambient, boolean conversational, int cooldownTicks, int from, int before) {
        public Action {
            steps = List.copyOf(steps);
        }

        public boolean open(long clock) {
            int tick = Math.floorMod(clock, 24_000);
            return tick >= from && tick < before;
        }

        /** Time checks constrain the start. Finishing an accepted trip is still allowed. */
        private Action route(String key, String label, List<ScriptNode> branch) {
            int start = 0, end = 24_000;
            for (var condition : branch) {
                if (condition.kind().equals("after")) start = Math.max(start, condition.value());
                else if (condition.kind().equals("before")) end = Math.min(end, condition.value());
                else break;
            }
            String hint = label.isBlank() ? description : Context.inline(label + ". " + description, 160);
            return new Action(key, hint, steps, ambient, conversational, cooldownTicks, start, end);
        }
    }

    private final String guidance;
    private final List<Action> actions;

    private Repertoire(Set<String> habits, List<Action> actions) {
        this.guidance = habits.isEmpty() ? "" : Context.inline("Optional habits. " + String.join(" ", habits), 760);
        this.actions = List.copyOf(actions);
    }

    public String guidance() { return guidance; }
    public List<Action> actions() { return actions; }

    public static Repertoire of(Norn npc) {
        var habits = new LinkedHashSet<String>();
        var actions = new ArrayList<Action>();
        List<ScriptNode> tree = npc.tree();
        if (tree.isEmpty() || !Scripts.validate(tree).isEmpty()) return new Repertoire(habits, actions);

        // Creator labels and questions describe intentions, even when an inner branch
        // can't become a callable action. Never use a label as a function name.
        for (var node : tree) {
            if (!Scripts.branch(node.kind()) || node.text().isBlank()) continue;
            String label = node.kind().equals("choose") ? "You sometimes consider" : "A familiar activity is";
            habits.add(label + " “" + Context.inline(node.text(), 72) + "”.");
        }
        // Extract whole alternatives only. A sequence below another sequence may depend
        // on a gate in its parent, so never promote one of its children independently.
        int first = tree.getFirst().kind().equals("sequence") ? 0 : 1;
        for (int i = first; i < tree.size(); i = Scripts.end(tree, i)) {
            int end = Scripts.end(tree, i);
            var branch = tree.subList(i + 1, end);
            if (!tree.get(i).kind().equals("sequence") || branch.stream().anyMatch(n -> Scripts.branch(n.kind()))) {
                describeScene(tree.subList(i, end), habits);
                continue;
            }
            int previousHints = habits.size();
            var cue = branch.getFirst();
            if (cue.kind().equals("heard")) {
                String topic = cue.text().split("\\|", 2)[0].strip();
                if (topic.isEmpty()) habits.add("Acknowledge visitors in your own words.");
                else if (topic.toLowerCase(Locale.ROOT).contains("hunt hector")) {
                    habits.add("Ask for help hunting Hector. Respect refusals.");
                    if (npc.dialogue().stream().anyMatch(line -> line.toLowerCase(Locale.ROOT).contains("five thousand dollars")))
                        habits.add("The bounty is five thousand dollars.");
                } else if (branch.stream().noneMatch(n -> n.kind().equals("mount") || n.kind().equals("drop"))) {
                    habits.add("A visitor might mean “" + Context.inline(topic, 80) + "”.");
                }
            } else if (cue.kind().equals("player_item")) {
                habits.add("You take an interest in " + Context.inline(cue.text(), 40) + ".");
            } else if (cue.kind().equals("nearby") && branch.stream().anyMatch(n -> n.kind().equals("say"))) {
                habits.add("You may strike up a conversation with a passerby.");
            }

            Action action = compile(branch);
            if (action == null && previousHints == habits.size())
                describeScene(branch, habits);
            if (action == null || actions.size() >= 6) continue;
            String key = action.name();
            boolean duplicate = actions.stream().anyMatch(a -> a.name().equals(action.name()));
            String label = tree.get(i).text();
            if (duplicate) {
                // Keep legacy keys stable. Additional, distinct named walking
                // routes can be chosen without exposing labels as function names.
                if (label.isBlank() || !Set.of("walk_route", "work", "evening_rest").contains(key)
                        || actions.stream().anyMatch(a -> a.steps().equals(action.steps()))) continue;
                key += "_" + i;
            }
            actions.add(action.route(key, action.ambient() && !key.equals("carry_supplies") ? label : "", branch));
            habits.add(switch (action.name()) {
                case "ride_home" -> "You may accept an escort home to the ranch by horse, then return to town.";
                case "serve_drink" -> "You serve rye whiskey on request.";
                case "carry_supplies" -> "You sometimes drop a tin can while carrying supplies.";
                case "ride_patrol" -> "You often patrol on horseback.";
                case "evening_rest" -> "You tend to rest in the evening.";
                case "work" -> "You sometimes run an errand" + carrying(action.steps()) + ".";
                default -> "You often walk your route" + carrying(action.steps()) + ".";
            });
        }
        return new Repertoire(habits, actions);
    }

    /** Summarize uncompiled scenes without exposing line text, item effects or coordinates. */
    private static void describeScene(List<ScriptNode> nodes, Set<String> habits) {
        var cues = new LinkedHashSet<String>();
        for (var node : nodes) {
            String hint = switch (node.kind()) {
                case "rain" -> "rain";
                case "nearby" -> "a nearby visitor";
                case "player_item" -> "a visitor carrying " + Context.inline(node.text(), 40);
                case "heard" -> node.text().isBlank() ? "a visitor speaking"
                        : "hearing “" + Context.inline(node.text().split("\\|", 2)[0], 64) + "”";
                case "sense" -> "noticing “" + Context.inline(node.text(), 64) + "”";
                case "before", "after" -> node.kind() + " " + (node.value() / 1000 + 6) % 24 + ":00";
                case "listen", "say", "reply" -> "a conversation in your own words";
                case "walk", "wander" -> "a familiar walk";
                case "home" -> "returning to your usual post";
                case "wait" -> "a short pause";
                default -> "";
            };
            if (!hint.isEmpty()) cues.add(hint);
        }
        if (!cues.isEmpty()) habits.add("A familiar scene can involve " + String.join(", ", cues) + ".");
    }

    private static Action compile(List<ScriptNode> branch) {
        if (branch.getFirst().kind().equals("heard")) return encounter(branch);
        // This is the only ambient item release. Require the complete authored
        // sequence, including its approach and cooldown, even for this known prop.
        if (shape(branch).equals("nearby cooldown hold walk drop hold wait")
                && branch.get(2).text().equals("minecraft:bundle") && branch.get(4).text().equals(TIN)
                && branch.get(5).text().equals("empty")) {
            return action("carry_supplies", "Carry supplies to the store and drop a tin can.",
                    branch.subList(2, branch.size()), true, false, Math.max(1600, branch.get(1).value()));
        }
        int i = 0, cooldown = 0;
        while (i < branch.size() && (branch.get(i).kind().equals("after") || branch.get(i).kind().equals("before"))) i++;
        boolean timed = i > 0;
        if (timed && i < branch.size() && branch.get(i).kind().equals("cooldown")
                && Scripts.parseCooldownRadius(branch.get(i).text()) == 0) cooldown = branch.get(i++).value();
        var steps = branch.subList(i, branch.size());
        if (steps.isEmpty()) return null;
        boolean patrol = steps.getFirst().kind().equals("mount");
        if (steps.subList(patrol ? 1 : 0, steps.size()).stream().anyMatch(n -> !ROUTE.contains(n.kind())
                || n.kind().equals("emote") && n.text().equalsIgnoreCase("approach"))) return null;
        if (steps.stream().noneMatch(n -> n.kind().equals("walk") || n.kind().equals("home"))) return null;
        if (patrol) return action("ride_patrol", "Patrol my route on horseback.", steps, true, true, cooldown);
        if (timed) {
            if (branch.getFirst().kind().equals("after") && branch.getFirst().value() >= 12000
                    && steps.stream().noneMatch(n -> n.kind().equals("hold")))
                return action("evening_rest", "Retire to my usual resting spot for the evening.", steps, true, false, cooldown);
            return action("work", "Run a local errand" + carrying(steps) + ".", steps, true, false, cooldown);
        }
        return action("walk_route", "Walk my usual local route" + carrying(steps) + ".", steps, true, true, cooldown);
    }

    private static Action encounter(List<ScriptNode> branch) {
        String intent = branch.getFirst().text().toLowerCase(Locale.ROOT);
        var steps = new ArrayList<ScriptNode>();
        for (int i = 1; i < branch.size(); i++) {
            var n = branch.get(i);
            if (n.kind().equals("say") || n.kind().equals("wait") && branch.get(i - 1).kind().equals("say")) continue;
            if (n.kind().equals("emote") && n.text().equals("face")) continue;
            steps.add(n);
        }
        String shape = shape(steps);
        if (shape.equals("hold emote drop hold wait") && steps.get(0).text().equals(RYE)
                && steps.get(1).text().equals("swing") && steps.get(2).text().equals(RYE)
                && steps.get(3).text().equals("minecraft:glass_bottle")
                && (intent.contains("whiskey") || intent.contains("威士忌")))
            return action("serve_drink", "Serve the visitor a bottle of rye whiskey.", steps, false, true, 200);
        if (shape.matches("(walk )?mount walk (wait )?(walk )?dismount( walk)?")
                && (intent.contains("home") || intent.contains("ranch") || intent.contains("回家") || intent.contains("牧场")))
            return action("ride_home", "Offer or request to go home ('you home', 'Can I see you home?', '送你回家').",
                    steps, false, true, 0);
        return null;
    }

    private static String shape(List<ScriptNode> steps) {
        return steps.stream().map(ScriptNode::kind).collect(Collectors.joining(" "));
    }

    private static String carrying(List<ScriptNode> steps) {
        for (var n : steps) {
            if (!n.kind().equals("hold") || n.text().equals("empty")) continue;
            String item = n.text().split("\\|", 2)[0].replaceFirst("^.*:", "").replace('_', ' ');
            return " carrying your " + Context.inline(item, 36);
        }
        return "";
    }

    private static Action action(String name, String description, List<ScriptNode> nodes,
                                 boolean ambient, boolean conversational, int cooldown) {
        var steps = nodes.stream().map(n -> new ScriptNode(n.kind(), 1, n.value(), n.point(), n.text())).toList();
        return new Action(name, description, steps, ambient, conversational, cooldown, 0, 24_000);
    }
}
