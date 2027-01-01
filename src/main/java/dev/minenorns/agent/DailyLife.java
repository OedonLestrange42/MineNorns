package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient.Tool;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Ritual;

import java.util.List;

/**
 * A visit constrains the destination, never the performance. Once there, the
 * purpose stays in the next few decisions, including conversations. A model
 * response can adopt a purpose but cannot claim to have reached its place.
 */
final class DailyLife {
    record Progress(long day, int completed, int current, long until) {}

    private final Norn profile;
    private final List<Ritual> rituals;
    private final Runnable dirty;
    private final long[] retry;
    private static final int FOCUS_TICKS = 800;
    private long day = Long.MIN_VALUE, until;
    private int completed, current = -1;

    DailyLife(Norn profile, Progress saved, Runnable dirty) {
        this.profile = profile;
        this.dirty = dirty;
        rituals = profile.life().rituals();
        retry = new long[rituals.size()];
        if (saved != null) {
            day = saved.day();
            completed = saved.completed();
            if (saved.current() >= 0 && saved.current() < rituals.size()) {
                current = saved.current();
                until = saved.until();
            }
        }
    }

    Progress snapshot() {
        return rituals.isEmpty() ? null : new Progress(day, completed, current, until);
    }

    void sync(Scene scene) {
        if (rituals.isEmpty()) return;
        long today = Math.floorDiv(scene.clock(), Brain.DAY_TICKS);
        if (today != day) {
            day = today;
            completed = 0;
            java.util.Arrays.fill(retry, 0);
            clear();
        }
        if (current < 0) return;
        if (!rituals.get(current).when().includes(scene.clock())) clear();
        else if (scene.now() >= until || traveling() && !withinReach(scene, destination())) {
            if (traveling()) blocked(scene.now());
            else clear();
        }
    }

    private void clear() {
        current = -1;
        until = 0;
        dirty.run();
    }

    void blocked(long now) {
        if (!traveling()) return;
        retry[current] = now + 200;
        clear();
    }

    String purpose() { return current < 0 ? "" : rituals.get(current).purpose(); }
    int currentNumber() { return current + 1; }
    int completedMask() { return completed; }
    boolean traveling() { return current >= 0 && !done(current); }
    private boolean done(int i) { return (completed & (1 << i)) != 0; }
    Point destination() { return rituals.get(current).place(); }
    boolean settling(long now) {
        return current >= 0 && done(current) && destination() != null && now < until - FOCUS_TICKS + 100;
    }

    private boolean withinReach(Scene scene, Point place) {
        return place == null || Agent.inside(profile, scene.clock(), place)
                && Agent.inside(profile, scene.clock(), scene.here());
    }

    private boolean eligible(int i, Scene scene) {
        var r = rituals.get(i);
        return !done(i) && retry[i] <= scene.now() && r.when().includes(scene.clock())
                && withinReach(scene, r.place());
    }

    int due(Scene scene) {
        if (traveling()) return current;
        if (settling(scene.now())) return -1;
        for (int i = 0; i < rituals.size(); i++)
            if (rituals.get(i).required() && eligible(i, scene)) return i;
        return -1;
    }

    void offer(List<Tool> tools, Scene scene) {
        if (current >= 0) return;
        for (int i = 0; i < rituals.size(); i++) {
            var ritual = rituals.get(i);
            if (!ritual.required() && eligible(i, scene)) {
                String verb = ritual.place() == null ? "Focus on this aim: " : "Visit a nearby spot to ";
                tools.add(new Tool("ritual_" + i, verb + Context.inline(ritual.purpose(), Ritual.MAX_PURPOSE)));
            }
        }
    }

    // Called only for an offer that was just rechecked, or a due visit.
    void start(int index, Scene scene) {
        current = index;
        until = scene.now() + Brain.STALL_TICKS;
        dirty.run();
    }

    /** Mark only a real arrival (or adoption of a goal with no destination). */
    boolean arrive(Agent agent, Scene scene) {
        if (!traveling() || destination() != null && destination().distance(scene.here()) > 1) return false;
        completed |= 1 << current;
        until = scene.now() + FOCUS_TICKS;
        agent.mind().remember(scene.now(), (destination() == null ? "I chose to " : "I reached the spot to ") + purpose());
        dirty.run();
        return true;
    }
}
