package dev.minenorns.brain;

import dev.minenorns.brain.Brain.Frame;
import dev.minenorns.brain.Brain.ScriptState;
import dev.minenorns.brain.Node.Status;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final double HEARD_SEMANTIC_THRESHOLD = 0.55;
    private static final long LISTEN_OFFTOPIC_GRACE_TICKS = 20L;
    private static final List<String> HEARD_OPTIONS = List.of(
            "Yes, the player's reply has that meaning or intent",
            "No, the player's reply means something else"
    );
    private final Frame frame;
    private final List<ScriptNode> tree;
    private final int cursor;
    private long speechAfter;
    private Long consumedHeardTick;
    private final Long listenStartHeardTick;
    private final Long listenHandledHeardTick;
    private final int listenStep;
    private final Map<Integer, Long> cooldowns;
    private Long matchedHeardTick;

    ScriptRunner(Frame frame) {
        this.frame = frame;
        tree = frame.npc.tree();
        cursor = frame.script == null ? -1 : frame.script.index();
        speechAfter = frame.script == null ? 0 : frame.script.speechAfter();
        consumedHeardTick = frame.script == null ? null : frame.script.consumedHeardTick();
        listenStartHeardTick = frame.script == null ? null : frame.script.listenStartHeardTick();
        listenHandledHeardTick = frame.script == null ? null : frame.script.listenHandledHeardTick();
        listenStep = frame.script == null ? 0 : frame.script.listenStep();
        cooldowns = new HashMap<>(frame.script == null ? Map.of() : frame.script.cooldowns());
    }

    Status tick() {
        pruneCooldowns();
        Status result = evaluate(0);
        if (matchedHeardTick != null && result != FAILURE) {
            consumedHeardTick = matchedHeardTick;
            if (result == RUNNING && frame.script != null && !matchedHeardTick.equals(frame.script.consumedHeardTick())) {
                frame.script = new ScriptState(
                        frame.script.index(),
                        frame.script.until(),
                        frame.script.speechAfter(),
                        consumedHeardTick,
                        frame.script.listenStartHeardTick(),
                        frame.script.listenHandledHeardTick(),
                        frame.script.listenStep(),
                        cooldowns);
            }
        }
        if (result != RUNNING) {
            // On failure the engine tries the built-in routine immediately.
            boolean keepMemory = speechAfter > frame.now || consumedHeardTick != null || !cooldowns.isEmpty();
            frame.script = keepMemory
                    ? new ScriptState(-1, 0, speechAfter, consumedHeardTick, null, null, 0, cooldowns)
                    : null;
            if (result == SUCCESS && frame.action == null) frame.hold();
        }
        return result;
    }

    private void pruneCooldowns() {
        Iterator<Map.Entry<Integer, Long>> it = cooldowns.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Long> entry = it.next();
            int idx = entry.getKey();
            long until = entry.getValue();
            if (until <= frame.now || idx < 0 || idx >= tree.size()) {
                it.remove();
                continue;
            }
            if (tree.get(idx).kind().equals("walk") || tree.get(idx).kind().equals("home")) continue;
            if (!tree.get(idx).kind().equals("cooldown")) {
                it.remove();
                continue;
            }
            int resetRadius = Scripts.parseCooldownRadius(tree.get(idx).text());
            if (resetRadius > 0 && frame.nearestPlayerDistance > resetRadius) {
                it.remove();
            }
        }
    }

    private Status evaluate(int index) {
        ScriptNode node = tree.get(index);
        return switch (node.kind()) {
            case "selector" -> composite(index, FAILURE);
            case "priority" -> priority(index);
            case "sequence" -> composite(index, SUCCESS);
            case "choose" -> choose(index, node);
            case "nearby" -> check(frame.nearestPlayerDistance <= node.value());
            case "rain" -> check(frame.raining);
            case "sense" -> sense(index, node);
            case "heard" -> heard(index, node);
            case "player_item" -> check(frame.sense.playerHasItem().test((double) node.value(), node.text()));
            case "cooldown" -> cooldown(index, node);
            case "after" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) >= node.value());
            case "before" -> check(Math.floorMod(frame.dayTime, Brain.DAY_TICKS) < node.value());
            case "walk", "home" -> walk(index, node.kind().equals("home") ? frame.npc.home() : node.point());
            case "wait", "wander" -> timed(index, node);
            case "listen" -> listen(index, node);
            case "say" -> say(index, node.value());
            case "reply" -> reply(index);
            case "hold", "drop" -> effectOnce(index, node.kind(), node.text(), 0);
            case "emote" -> emote(index, node);
            case "mount" -> mount(index, node.value());
            case "dismount" -> !frame.sense.riding() ? SUCCESS : effectOnce(index, "dismount", "", 0);
            case "routine" -> {
                // Delegate just this decision so guards can regain priority on the next tick.
                frame.routine();
                yield SUCCESS;
            }
            default -> FAILURE;
        };
    }

    private Status mount(int index, int radius) {
        if (frame.sense.riding()) return SUCCESS;
        if (frame.sense.nearestHorse() != null) {
            // If the previous attempt did not put us in the saddle, abort the ride.
            if (cursor == index && frame.script.until() == 0) return FAILURE;
            var horse = frame.sense.nearestHorse().apply(radius);
            if (horse == null) return FAILURE;
            if (horse.distance() > 2.2) {
                long deadline = cursor == index ? frame.script.until() : frame.now + 160;
                if (frame.now >= deadline) return FAILURE;
                frame.move(horse.point());
                return running(index, deadline);
            }
        }
        return effectOnce(index, "mount", "", radius);
    }

    private Status walk(int index, Point goal) {
        if (!frame.npc.determined()) {
            // A blocked errand must not pin a Free host in place indefinitely, or run the
            // handoff after a failed walk. Let the next branch run before trying again.
            if (cooldowns.containsKey(index)) return FAILURE;
            Brain.Leg leg = frame.leg;
            double distance = frame.position.distance(goal);
            if (cursor == index && leg != null && goal.equals(leg.target())
                    && distance > (frame.sense.riding() ? 2.2 : 1.0) && distance >= leg.bestDistance()
                    && frame.now - leg.progressTick() > Brain.STALL_TICKS) {
                cooldowns.put(index, frame.now + Brain.STALL_TICKS);
                frame.leg = null;
                return FAILURE;
            }
        }
        return frame.move(goal) == RUNNING ? running(index, 0) : SUCCESS;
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

    private Status priority(int index) {
        int end = Scripts.end(tree, index);
        int child = index + 1;
        while (child < end) {
            int next = Scripts.end(tree, child);
            Status result = evaluate(child);
            if (result != FAILURE) return result;
            child = next;
        }
        return FAILURE;
    }

    private Status cooldown(int index, ScriptNode node) {
        Long until = cooldowns.get(index);
        if (until != null && frame.now < until) return FAILURE;
        cooldowns.put(index, frame.now + node.value());
        return SUCCESS;
    }

    private Status listen(int index, ScriptNode node) {
        Scripts.ListenSpec spec = Scripts.parseListen(node.text());
        if (spec == null) spec = new Scripts.ListenSpec(List.of(), Scripts.DEFAULT_LISTEN_RADIUS);
        if (frame.nearestPlayerDistance > spec.radius()) return FAILURE;

        boolean hasHeard = frame.sense.lastHeardAge() != Long.MAX_VALUE && !frame.sense.lastHeard().isEmpty();
        long currentHeardTick = hasHeard ? frame.now - frame.sense.lastHeardAge() : Long.MIN_VALUE;

        long until;
        Long startHeard;
        Long handledHeard;
        int step;
        if (cursor == index) {
            until = frame.script.until();
            startHeard = listenStartHeardTick;
            handledHeard = listenHandledHeardTick;
            step = listenStep;
        } else {
            until = frame.now + node.value();
            startHeard = hasHeard ? currentHeardTick : null;
            handledHeard = startHeard;
            step = 0;
        }

        boolean newSpeech = hasHeard && frame.sense.addressed()
                && (startHeard == null || currentHeardTick > startHeard)
                && (consumedHeardTick == null || consumedHeardTick != currentHeardTick);
        boolean underPriority = hasPriorityAncestor(index);
        if (!underPriority && newSpeech) return SUCCESS;

        boolean emittedNudge = false;
        if (underPriority && newSpeech
                && (handledHeard == null || currentHeardTick > handledHeard)
                && frame.sense.lastHeardAge() >= LISTEN_OFFTOPIC_GRACE_TICKS) {
            handledHeard = currentHeardTick;
            if (step < spec.lines().size() && frame.now >= speechAfter) {
                emittedNudge = emitLine(spec.lines().get(step));
                if (emittedNudge) step++;
            }
        }

        if (!emittedNudge && !spec.lines().isEmpty() && step < spec.lines().size()) {
            long startTick = until - node.value();
            long interval = Math.max(60L, (long) node.value() / (spec.lines().size() + 1));
            long nextNudgeAt = startTick + interval * (step + 1);
            if (frame.now >= nextNudgeAt && frame.now >= speechAfter) {
                if (emitLine(spec.lines().get(step))) step++;
            }
        }

        if (frame.now >= until) {
            // An unprompted pause inside a sequence can lead to a second line. A
            // terminal or prompted listen times out into the usual fallback.
            int depth = node.depth();
            if (spec.lines().isEmpty() && index + 1 < tree.size() && tree.get(index + 1).depth() == depth) {
                int parent = index - 1;
                while (parent >= 0 && tree.get(parent).depth() >= depth) parent--;
                if (parent >= 0 && tree.get(parent).kind().equals("sequence")) return SUCCESS;
            }
            return FAILURE;
        }

        frame.hold();
        frame.effect = new Brain.Effect("emote", "face", 0);
        Long activeConsumed = matchedHeardTick != null ? matchedHeardTick : consumedHeardTick;
        frame.script = new ScriptState(index, until, speechAfter, activeConsumed, startHeard, handledHeard, step, cooldowns);
        return RUNNING;
    }

    private boolean emitLine(int lineNum) {
        if (lineNum < 1 || lineNum > frame.npc.dialogue().size()) return false;
        frame.line = lineNum;
        speechAfter = frame.now + SPEECH_INTERVAL;
        return true;
    }

    private boolean hasPriorityAncestor(int index) {
        int minDepth = tree.get(index).depth();
        for (int i = index - 1; i >= 0; i--) {
            int d = tree.get(i).depth();
            if (d < minDepth) {
                minDepth = d;
                if ("priority".equals(tree.get(i).kind())) return true;
            }
        }
        return false;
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
        if (p == null || p.length != options.size()) {
            // Whim is editable even when there is no inference server. Rotate the starting
            // child and still test its guards. A running choice resumes above without rerolling.
            if (node.value() == 0) return composite(index, FAILURE);
            SplittableRandom rng = new SplittableRandom(frame.npc.id().getLeastSignificantBits()
                    ^ (frame.now * 0x9E3779B97F4A7C15L) ^ index);
            int start = rng.nextInt(100) < node.value() ? rng.nextInt(children.size()) : 0;
            for (int i = 0; i < children.size(); i++) {
                Status result = evaluate(children.get((i + start) % children.size()));
                if (result != FAILURE) return result;
            }
            return FAILURE;
        }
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
        if (p == null || p.length != options.size()) {
            if (!frame.sense.addressed() || frame.sense.lastHeardAge() > 100) return FAILURE;
            int local = DialogueChoice.pick(frame.sense.lastHeard(), dialogue, frame.sense.lastLine());
            return local < 0 ? FAILURE : say(index, local + 1);
        }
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

    private Status heard(int index, ScriptNode node) {
        if (frame.sense.lastHeardAge() > node.value() || frame.sense.lastHeard().isEmpty()) return FAILURE;
        long heardTick = frame.now - frame.sense.lastHeardAge();
        if (consumedHeardTick != null && consumedHeardTick == heardTick) return FAILURE;
        if (node.text().isEmpty()) {
            // Bystanders still hear authored cues but leave unspecific replies to the addressee.
            if (!frame.sense.addressed()) return FAILURE;
            matchedHeardTick = heardTick;
            return SUCCESS;
        }
        String primary = "";
        for (String raw : node.text().split("\\|", -1)) {
            String seg = raw.strip();
            if (seg.isEmpty()) continue;
            if (primary.isEmpty()) primary = seg;
            if (matchesLexical(frame.sense.lastHeard(), seg)) {
                matchedHeardTick = heardTick;
                return SUCCESS;
            }
        }
        if (primary.isEmpty()) return FAILURE;

        String key = "heard:" + index + ":" + heardTick;
        String question = "Does the player's latest message match the meaning or intent of \"" + primary + "\"?";
        double[] p = frame.oracle.ask(key, question, HEARD_OPTIONS);
        if (p == null) {
            if (cursor >= 0 && cursor != index) return FAILURE;
            long deadline = cursor == index ? frame.script.until() : frame.now + PATIENCE;
            if (frame.now < deadline) {
                frame.hold();
                return running(index, deadline);
            }
            return FAILURE;
        }
        if (p.length != 2) return FAILURE;
        if (p[0] >= HEARD_SEMANTIC_THRESHOLD) {
            matchedHeardTick = heardTick;
            return SUCCESS;
        }
        return FAILURE;
    }

    private static boolean matchesLexical(String heardText, String tokenText) {
        String heard = heardText.toLowerCase(Locale.ROOT);
        String token = tokenText.toLowerCase(Locale.ROOT);
        if (token.length() > 3) return heard.contains(token);
        int from = 0;
        while (from <= heard.length() - token.length()) {
            int pos = heard.indexOf(token, from);
            if (pos < 0) return false;
            boolean leftOk = pos == 0 || !Character.isLetterOrDigit(heard.charAt(pos - 1));
            int end = pos + token.length();
            boolean rightOk = end == heard.length() || !Character.isLetterOrDigit(heard.charAt(end));
            if (leftOk && rightOk) return true;
            from = pos + 1;
        }
        return false;
    }

    private Status effectOnce(int index, String kind, String arg, int value) {
        if (cursor == index && frame.script.until() == 0) return SUCCESS;
        frame.hold();
        frame.effect = new Brain.Effect(kind, arg, value);
        return running(index, 0);
    }

    private Status emote(int index, ScriptNode node) {
        String mode = node.text().toLowerCase(Locale.ROOT);
        if ("approach".equals(mode)) {
            Point target = frame.sense.nearestPlayerPos();
            if (target == null) return FAILURE;
            if (!frame.npc.determined() && frame.npc.home().distance(target) > Math.min(14, frame.npc.tolerance()) + 2.2)
                return FAILURE;
            if (frame.position.distance(target) <= 2.2) {
                frame.hold();
                frame.effect = new Brain.Effect("emote", "face", 0);
                return SUCCESS;
            }
            long until = cursor == index ? frame.script.until() : frame.now + (node.value() > 0 ? node.value() : 200);
            if (frame.now >= until) return SUCCESS;
            frame.move(target);
            frame.effect = new Brain.Effect("emote", "face", 0);
            return running(index, until);
        }
        if (node.value() > 0) {
            long until = cursor == index ? frame.script.until() : frame.now + node.value();
            if (frame.now >= until) return SUCCESS;
            frame.hold();
            frame.effect = new Brain.Effect("emote", mode, node.value());
            return running(index, until);
        }
        return effectOnce(index, "emote", mode, 0);
    }

    private String describe(int childIndex) {
        ScriptNode node = tree.get(childIndex);
        if (Scripts.branch(node.kind()) && !node.text().isBlank()) {
            String custom = node.text();
            return custom.length() <= 160 ? custom : custom.substring(0, 157) + "...";
        }
        String text = switch (node.kind()) {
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
            case "listen" -> "Wait for a reply (" + Math.max(1, node.value() / 20) + "s)";
            case "cooldown" -> "Only once per " + Math.max(1, node.value() / 20) + "s";
            case "wander" -> "Wander around";
            case "routine" -> "Carry on with my usual routine";
            case "reply" -> "Answer whoever is talking to me";
            case "hold" -> "empty".equalsIgnoreCase(node.text()) ? "Put away held item" : "Hold " + node.text();
            case "drop" -> "Toss " + node.text();
            case "emote" -> "Perform action: " + node.text();
            case "mount" -> "Mount a nearby horse";
            case "dismount" -> "Dismount";
            case "nearby" -> "Only if someone is within " + node.value() + " blocks";
            case "rain" -> "Only if it is raining";
            case "sense" -> "Only if: " + node.text();
            case "heard" -> node.text().isBlank() ? "Only if someone just spoke"
                    : "Only if someone mentioned \"" + node.text() + "\"";
            case "player_item" -> "Only if a nearby player has " + node.text();
            case "after" -> "Only after " + ((node.value() / 1000 + 6) % 24) + " o'clock";
            case "before" -> "Only before " + ((node.value() / 1000 + 6) % 24) + " o'clock";
            case "sequence", "selector", "priority", "choose" -> {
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
        };
        return text.length() <= 160 ? text : text.substring(0, 157) + "...";
    }

    private Status running(int index, long until) {
        Long activeConsumed = matchedHeardTick != null ? matchedHeardTick : consumedHeardTick;
        frame.script = new ScriptState(index, until, speechAfter, activeConsumed, null, null, 0, cooldowns);
        return RUNNING;
    }

    private static Status check(boolean value) {
        return value ? SUCCESS : FAILURE;
    }
}
