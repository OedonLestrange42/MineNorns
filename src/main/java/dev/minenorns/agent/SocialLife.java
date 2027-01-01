package dev.minenorns.agent;

import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Memories belong to a profile, not a particular incarnation or display name. */
public final class SocialLife {
    public record Bond(UUID peer, String name, int familiarity, int trust, int affection,
                       String words, String event, long last) {
        public Bond {
            name = Context.inline(name, 40);
            familiarity = Math.clamp(familiarity, 0, 100);
            trust = Math.clamp(trust, -100, 100);
            affection = Math.clamp(affection, 0, 100);
            words = Context.inline(words, 160);
            event = Context.inline(event, 100);
        }

        public String relation() {
            return trust < 0 ? "wary" : affection >= 20 ? "close friends" : trust >= 6 ? "friends" : "acquaintances";
        }
    }

    public record Plan(UUID partner, String activity, Point target, long ready, long expires,
                       Surroundings.Place landmark) {
        public Plan { activity = Context.inline(activity, 72); }
        public boolean matches(UUID me, Plan other) {
            return other != null && me.equals(other.partner) && ready == other.ready && expires == other.expires
                    && activity.equals(other.activity) && target.equals(other.target)
                    && java.util.Objects.equals(landmark, other.landmark);
        }
    }

    public record Snapshot(List<Bond> bonds, Plan plan, long nextTalk) {
        public Snapshot withoutPlan() { return new Snapshot(bonds, null, nextTalk); }
    }

    private final LinkedHashMap<UUID, Bond> bonds = new LinkedHashMap<>();
    private final Runnable dirty;
    private Plan plan;
    private long nextTalk, holdUntil, interruptedUntil;
    private Point walk;

    SocialLife(Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        if (saved == null) return;
        if (saved.bonds() != null) for (var bond : saved.bonds())
            if (bond != null && bond.peer() != null) store(bond);
        var p = saved.plan();
        if (p != null && p.partner() != null && p.target() != null && p.expires() > p.ready()
                && bonds.containsKey(p.partner()) && !p.activity().isEmpty()) plan = p;
        nextTalk = saved.nextTalk();
    }

    Snapshot snapshot() { return new Snapshot(List.copyOf(bonds.values()), plan, nextTalk); }
    public Plan plan() { return plan; }
    public Bond bond(UUID other) { return bonds.get(other); }
    public Bond latest() { return bonds.isEmpty() ? null : bonds.lastEntry().getValue(); }
    public String commitment() {
        if (plan == null) return "";
        return "Meet " + bond(plan.partner()).name() + " at " + plan.activity();
    }

    private void store(Bond b) {
        bonds.putLast(b.peer(), b);
        if (bonds.size() > 12) bonds.pollFirstEntry();
    }

    void reset() {
        bonds.clear();
        plan = null;
        nextTalk = interruptedUntil = holdUntil = 0;
        walk = null;
    }

    void exchanged(Norn peer, String words, String event, Plan accepted, long now) {
        var b = bond(peer.id());
        int warmth = accepted != null ? 3 : event.startsWith("Declined") ? 0 : 1;
        store(new Bond(peer.id(), peer.name(), (b == null ? 0 : b.familiarity()) + 4,
                (b == null ? 0 : b.trust()) + (warmth > 0 ? 1 : 0),
                (b == null ? 0 : b.affection()) + warmth, words, event, now));
        // A later catch-up while waiting for chunks to load cannot replace the agreement.
        if (accepted != null) plan = accepted;
        cooldown(now);
    }

    void end(boolean met, long now) {
        if (plan == null) return;
        var b = bond(plan.partner());
        store(new Bond(b.peer(), b.name(), b.familiarity() + (met ? 3 : 0),
                b.trust() + (met ? 5 : -1), b.affection() + (met ? 4 : 0), b.words(),
                (met ? "Met at " : "Missed meeting at ") + plan.activity(), now));
        plan = null;
        release();
        cooldown(now);
    }

    void cooldown(long now) {
        nextTalk = now + 800 + java.util.concurrent.ThreadLocalRandom.current().nextInt(600);
        dirty.run();
    }

    boolean ready(long now) {
        return now >= nextTalk && !busy(now)
                && (plan == null || now - bond(plan.partner()).last() >= 3600);
    }
    boolean available(long now) { return now >= interruptedUntil; }
    boolean busy(long now) { return now < holdUntil; }
    Point walk() { return walk; }
    void hold(long now, int ticks, Point goal) {
        holdUntil = now + ticks;
        walk = goal;
    }
    void release() {
        holdUntil = 0;
        walk = null;
    }
    public void interrupt(long now) {
        release();
        interruptedUntil = now + 120;
    }
}
