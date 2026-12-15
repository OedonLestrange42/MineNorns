package dev.minenorns.brain;

import dev.minenorns.brain.Brain.Frame;
import dev.minenorns.brain.Brain.ScriptState;
import dev.minenorns.brain.Node.Status;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import static dev.minenorns.brain.Node.Status.*;

/**
 * Evaluates a validated visual tree once per decision. Composites remember their
 * running child. Its preorder index identifies the entire path from the root,
 * so each NPC needs only one saved cursor even when composites are nested.
 */
final class ScriptRunner {
    static final int PATIENCE = 60;
    private static final int MAX_OPTIONS = 20;
    private static final int SPEECH_INTERVAL = 40;
    private final Frame frame;
    private final List<ScriptNode> tree;
    private final int cursor;
    private long speechAfter;

    ScriptRunner(Frame frame) {
        this.frame = frame;
        tree = frame.npc.tree();
        cursor = frame.script == null ? -1 : frame.script.index();
        speechAfter = frame.script == null ? 0 : frame.script.speechAfter();
    }

    Status tick() {
        Status result = evaluate(0);
        if (result != RUNNING) {
            // On failure the engine tries the built-in routine immediately.
            frame.script = speechAfter > frame.now ? new ScriptState(-1, 0, speechAfter) : null;
            if (result == SUCCESS && frame.action == null) frame.hold();
        }
        return result;
    }

    private Status evaluate(int index) {
        ScriptNode node = tree.get(index);
        return switch (node.kind()) {
            case "selector" -> composite(index, FAILURE);
            case "sequence" -> composite(index, SUCCESS);
            case "choose" -> choose(index, node);
            case "nearby" -> check(frame.nearestPlayerDistance <= node.value());
            case "rain" -> check(frame.raining);
            case "sense" -> sense(index, node);
            case "after" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) >= node.value());
            case "before" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) < node.value());
            case "walk", "home" -> {
                Status move = frame.move(node.kind().equals("home") ? frame.npc.home() : node.point());
                yield move == RUNNING ? running(index, 0) : SUCCESS;
            }
            case "wait", "wander" -> timed(index, node);
            case "say" -> say(index, node.value());
            case "reply" -> reply(index);
            case "routine" -> {
                // Delegate just this decision so guards can regain priority on the next tick.
                frame.routine();
                yield SUCCESS;
            }
            default -> FAILURE;
        };
    }

    private Status composite(int index, Status continueOn) {
        int end = Scripts.end(tree, index);
        int child = index + 1;
        while (child < end) {
            int next = Scripts.end(tree, child);
            if (cursor < next || cursor >= end) {
                Status result = evaluate(child);
                if (result != continueOn) return result;
            }
            child = next;
        }
        return continueOn;
    }

    private Status timed(int index, ScriptNode node) {
        boolean wander = node.kind().equals("wander");
        if (wander && frame.npc.determined()) return FAILURE;
        long until = cursor == index ? frame.script.until() : frame.now + node.value();
        if (frame.now >= until) return SUCCESS;
        if (wander) frame.wander();
        else frame.hold();
        return running(index, until);
    }

    private Status say(int index, int line) {
        if (line < 1 || line > frame.npc.dialogue().size()) return FAILURE;
        // A zero deadline on this leaf means the previous decision already emitted
        // the line. Advancing now avoids duplicate dialogue after a reload.
        if (cursor == index && frame.script.until() == 0) return SUCCESS;
        frame.hold();
        if (frame.now < speechAfter) return running(index, speechAfter);
        frame.line = line;
        speechAfter = frame.now + SPEECH_INTERVAL;
        return running(index, 0);
    }

    private Status choose(int index, ScriptNode node) {
        int end = Scripts.end(tree, index);
        List<Integer> children = new ArrayList<>();
        int child = index + 1;
        while (child < end && children.size() < MAX_OPTIONS) {
            children.add(child);
            child = Scripts.end(tree, child);
        }
        if (children.isEmpty()) return FAILURE;
        if (cursor > index && cursor < end) {
            for (int c : children) {
                if (cursor >= c && cursor < Scripts.end(tree, c)) return evaluate(c);
            }
        }
        if (children.size() == 1) return evaluate(children.get(0));
        List<String> options = new ArrayList<>(children.size());
        for (int c : children) options.add(describe(c));
        String question = node.text().isBlank() ? "What would you naturally do now?" : node.text();
        long deadline = cursor == index ? frame.script.until() : frame.now + PATIENCE;
        double[] p = frame.oracle.ask("choose:" + index, question, options);
        if (p == null && frame.now < deadline) {
            frame.hold();
            return running(index, deadline);
        }
        if (p == null || p.length != options.size()) return composite(index, FAILURE);
        return evaluate(children.get(pick(node.value(), p)));
    }

    private Status sense(int index, ScriptNode node) {
        long deadline = cursor == index ? frame.script.until() : frame.now + PATIENCE;
        double[] p = frame.oracle.ask("sense:" + index, "Is this true right now? " + node.text(), List.of("yes", "no"));
        if (p == null && frame.now < deadline) {
            frame.hold();
            return running(index, deadline);
        }
        if (p == null || p.length != 2) return FAILURE;
        return check(p[0] * 100 >= node.value());
    }

    private Status reply(int index) {
        List<String> dialogue = frame.npc.dialogue();
        if (dialogue.isEmpty()) return FAILURE;
        if (cursor == index && frame.script.until() == 0) return SUCCESS;
        List<String> options = new ArrayList<>(dialogue.size() + 1);
        options.addAll(dialogue);
        options.add("Say nothing");
        long deadline = cursor == index ? frame.script.until() : frame.now + PATIENCE;
        double[] p = frame.oracle.ask("reply:" + index, "Which line should you say now?", options);
        if (p == null && frame.now < deadline) {
            frame.hold();
            return running(index, deadline);
        }
        if (p == null || p.length != options.size()) return FAILURE;
        int pick = argmax(p);
        if (pick == options.size() - 1) return SUCCESS;
        return say(index, pick + 1);
    }

    private int pick(int whim, double[] p) {
        SplittableRandom rng = new SplittableRandom(
                frame.npc.id().getMostSignificantBits() ^ (frame.now * 0x9E3779B97F4A7C15L));
        if (whim <= 0 || rng.nextInt(100) >= whim) return argmax(p);
        double total = 0;
        for (double v : p) if (v > 0) total += v;
        if (total <= 0) return argmax(p);
        double target = rng.nextDouble() * total;
        double acc = 0;
        for (int i = 0; i < p.length; i++) {
            if (p[i] > 0) {
                acc += p[i];
                if (target <= acc) return i;
            }
        }
        return argmax(p);
    }

    private static int argmax(double[] p) {
        int best = 0;
        for (int i = 1; i < p.length; i++) {
            if (p[i] > p[best]) best = i;
        }
        return best;
    }

    private String describe(int childIndex) {
        ScriptNode node = tree.get(childIndex);
        if ("sense".equals(node.kind())) {
            String desc = "Only if: " + node.text();
            return desc.length() <= 160 ? desc : desc.substring(0, 157) + "...";
        }
        String text = node.text().isBlank() ? switch (node.kind()) {
            case "say" -> {
                int i = node.value() - 1;
                yield i >= 0 && i < frame.npc.dialogue().size()
                        ? "Say \"" + frame.npc.dialogue().get(i) + "\""
                        : "Say line " + node.value();
            }
            case "walk" -> "Walk to the spot at " + node.point().x() + ", " + node.point().y() + ", " + node.point().z()
                    + " (" + Math.round(frame.position.distance(node.point())) + " blocks away)";
            case "home" -> "Go home";
            case "wait" -> "Stand still for " + Math.max(1, node.value() / 20) + " seconds";
            case "wander" -> "Wander around";
            case "routine" -> "Carry on with my usual routine";
            case "reply" -> "Answer whoever is talking to me";
            case "nearby" -> "Only if someone is within " + node.value() + " blocks";
            case "rain" -> "Only if it is raining";
            case "after" -> "Only after " + ((node.value() / 1000 + 6) % 24) + " o'clock";
            case "before" -> "Only before " + ((node.value() / 1000 + 6) % 24) + " o'clock";
            case "sequence", "selector", "choose" -> {
                int end = Scripts.end(tree, childIndex);
                String sep = node.kind().equals("sequence") ? ", then " : " or ";
                StringBuilder sb = new StringBuilder();
                int child = childIndex + 1;
                int count = 0;
                while (child < end && count < 3) {
                    if (count > 0) sb.append(sep);
                    sb.append(describe(child));
                    child = Scripts.end(tree, child);
                    count++;
                }
                yield sb.toString();
            }
            default -> node.kind();
        } : node.text();
        return text.length() <= 160 ? text : text.substring(0, 157) + "...";
    }

    private Status running(int index, long until) {
        frame.script = new ScriptState(index, until, speechAfter);
        return RUNNING;
    }

    private static Status check(boolean value) {
        return value ? SUCCESS : FAILURE;
    }
}
