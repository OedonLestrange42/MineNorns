package dev.minenorns.brain;

import dev.minenorns.brain.Brain.Frame;
import dev.minenorns.brain.Brain.ScriptState;
import dev.minenorns.brain.Node.Status;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;

import java.util.List;

import static dev.minenorns.brain.Node.Status.*;

/**
 * Evaluates a validated visual tree once per decision. Composites remember their
 * running child. Its preorder index identifies the entire path from the root,
 * so each NPC needs only one saved cursor even when composites are nested.
 */
final class ScriptRunner {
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
            case "nearby" -> check(frame.nearestPlayerDistance <= node.value());
            case "rain" -> check(frame.raining);
            case "after" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) >= node.value());
            case "before" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) < node.value());
            case "walk", "home" -> {
                Status move = frame.move(node.kind().equals("home") ? frame.npc.home() : node.point());
                yield move == RUNNING ? running(index, 0) : SUCCESS;
            }
            case "wait", "wander" -> timed(index, node);
            case "say" -> say(index, node.value());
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

    private Status running(int index, long until) {
        frame.script = new ScriptState(index, until, speechAfter);
        return RUNNING;
    }

    private static Status check(boolean value) {
        return value ? SUCCESS : FAILURE;
    }
}
