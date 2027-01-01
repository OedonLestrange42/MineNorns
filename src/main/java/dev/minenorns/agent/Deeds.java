package dev.minenorns.agent;

import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Point;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;

/**
 * Private journal of committed world changes. An intention, an observed site
 * and even a line already spoken are never evidence that something was done.
 */
public final class Deeds {
    public enum Kind { PAINT, REAP, SOW, CLEAR, PLANT }
    public record Result(Kind kind, Point at, String item, int count, boolean replanted, boolean savedSeed) {
        public Result(Kind kind, Point at, String item, int count, boolean replanted) {
            this(kind, at, item, count, replanted, false);
        }
        boolean valid() {
            if (kind == null || at == null || item == null || count < 1 || count > 64) return false;
            if (kind != Kind.REAP && (count != 1 || replanted || savedSeed)) return false;
            return switch (kind) {
                case REAP -> switch (item) {
                    case "wheat" -> !savedSeed || replanted;
                    case "carrots", "potatoes", "beetroots" -> !savedSeed;
                    default -> false;
                };
                case PAINT -> switch (item) {
                    case "landscape", "flowers", "trees", "water" -> true;
                    default -> false;
                };
                case PLANT -> item.equals("dandelion");
                case SOW -> item.equals("wheat");
                case CLEAR -> item.equals("short_grass");
            };
        }
    }
    public record Entry(long tick, long day, Result result, int dayCount, UUID donor) {}
    public record Stamp(long day, long tick) {}
    public record Snapshot(List<UUID> flowers, int seeds, List<Entry> entries, Stamp lastDrawing) {
        public Snapshot(List<UUID> flowers, int seeds, List<Entry> entries) {
            this(flowers, seeds, entries, null);
        }
    }

    private static final int POCKET = 4, LIMIT = 24;
    private final List<Entry> entries = new ArrayList<>();
    private final Runnable dirty;
    private final List<UUID> flowers = new ArrayList<>();
    private int seeds;
    // A supply limit, independent of the memories that can be erased.
    private Stamp lastDrawing;

    Deeds(Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        if (saved == null) return;
        if (saved.flowers() != null) saved.flowers().stream()
                .filter(java.util.Objects::nonNull).limit(POCKET).forEach(flowers::add);
        seeds = Math.clamp(saved.seeds(), 0, POCKET);
        if (saved.entries() != null) saved.entries().stream()
                .filter(e -> e != null && e.tick() >= 0 && e.result() != null && e.result().valid())
                .limit(LIMIT).forEach(entries::add);
        lastDrawing = saved.lastDrawing();
        var previous = last(Kind.PAINT);
        if (lastDrawing == null && previous != null) lastDrawing = new Stamp(previous.day(), previous.tick());
    }

    Snapshot snapshot() { return new Snapshot(List.copyOf(flowers), seeds, List.copyOf(entries), lastDrawing); }
    boolean offerFlower(UUID donor) {
        if (donor == null || flowers.size() >= POCKET) return false;
        flowers.add(donor);
        dirty.run();
        return true;
    }
    void forget() {
        entries.clear();
        // The physical supplies remain, but a reset must forget their donors.
        flowers.replaceAll(donor -> new UUID(0, 0));
    }

    String flower(UUID visitor, Agent.Scene s, Point home) {
        if (visitor == null) return "";
        boolean waiting = flowers.contains(visitor);
        for (Entry e : entries.reversed()) if (visitor.equals(e.donor()) && e.result().kind() == Kind.PLANT)
            return (waiting ? "waiting+v1|" : "v1|") + describe(s, home, e);
        return waiting ? "waiting" : "";
    }

    private Entry last(Kind kind) {
        for (var e : entries.reversed()) if (e.result().kind() == kind) return e;
        return null;
    }

    private boolean ready(Kind kind, Agent.Scene s, int delay) {
        var e = last(kind);
        return e == null || s.now() - e.tick() >= delay;
    }

    private boolean canDraw(Agent.Scene s) {
        // A longer simulation interval also handles a server clock set backwards.
        return lastDrawing == null || lastDrawing.day() != day(s) && s.now() - lastDrawing.tick() >= 1200;
    }

    private static long day(Agent.Scene s) { return Math.floorDiv(s.clock(), Brain.DAY_TICKS); }

    /** A useful task raises the bid for a site. It still competes with the
     * other projects and with the graph's eat, sleep and social actions. */
    double incentive(Site site, Agent.Scene s) {
        return switch (site) {
            case CROPS -> ready(Kind.REAP, s, 300) ? .38 : 0;
            case FIELD -> (!flowers.isEmpty() || seeds > 0) ? .23 : .05;
            case TREES, FLOWERS, WATER, OUTLOOK -> canDraw(s) ? .24 : 0;
            default -> 0;
        };
    }

    /** Try at most one successful change after uninterrupted, validated work.
     * A failed check consumes neither supplies nor the daily drawing. */
    boolean finish(Agent.Scene s, Place p, Dolores.Body body) {
        if (p == null || s.here().distance(p.point()) > 1) return false;
        var choices = new ArrayList<Kind>();
        Site site = p.site();
        if (site == Site.CROPS && ready(Kind.REAP, s, 300)) choices.add(Kind.REAP);
        if ((site == Site.FIELD || site == Site.CROPS || site == Site.FLOWERS) && !flowers.isEmpty())
            choices.add(Kind.PLANT);
        if (site == Site.CROPS || site == Site.FIELD) {
            if (seeds > 0) choices.add(Kind.SOW);
            if (ready(Kind.CLEAR, s, 1200)) choices.add(Kind.CLEAR);
        }
        if ((site == Site.FLOWERS || site == Site.TREES || site == Site.WATER || site == Site.OUTLOOK)
                && canDraw(s)) choices.add(Kind.PAINT);
        for (var kind : choices) {
            var changed = body.perform(kind, p, seeds < POCKET);
            if (changed.isEmpty()) continue;
            Result r = changed.get();
            if (r.kind() != kind || !r.valid()) return false;
            if (kind == Kind.PAINT) lastDrawing = new Stamp(day(s), s.now());
            if (kind == Kind.SOW) seeds--;
            UUID donor = kind == Kind.PLANT ? flowers.removeFirst() : null;
            if (r.savedSeed()) seeds = Math.min(POCKET, seeds + 1);
            int total = r.count();
            for (var old : entries.reversed()) {
                if (old.day() == day(s) && old.result().kind() == kind && old.result().item().equals(r.item())) {
                    total += Math.clamp(old.dayCount(), old.result().count(), 99999);
                    break;
                }
            }
            if (entries.size() == LIMIT) {
                // Retain each activity's most recent evidence even on a large farm.
                for (int i = 0; i < entries.size(); i++) {
                    var old = entries.get(i);
                    if (entries.subList(i + 1, entries.size()).stream().anyMatch(e ->
                            e.result().kind() == old.result().kind() && e.result().item().equals(old.result().item()))) {
                        entries.remove(i);
                        break;
                    }
                }
            }
            entries.add(new Entry(s.now(), day(s), r, total, donor));
            dirty.run();
            return true;
        }
        return false;
    }

    /** Only pass validated vocabulary, day offsets and bearings to the voice.
     * The saved position remains local. Order is newest first. */
    String evidence(Agent.Scene s, Point home, boolean yesterday) {
        var seen = new HashSet<String>();
        var out = new StringJoiner("|", "v1|", "");
        for (Entry e : entries.reversed()) {
            Result r = e.result();
            if (yesterday && day(s) - e.day() != 1) continue;
            if (!seen.add(r.kind() == Kind.REAP ? r.item() : r.kind().name())) continue;
            out.add(describe(s, home, e));
        }
        return out.toString();
    }

    private static String describe(Agent.Scene s, Point home, Entry e) {
        Result r = e.result();
        long days = Math.clamp(day(s) - e.day(), -1, 99);
        long x = (long)r.at().x() - home.x(), z = (long)r.at().z() - home.z();
        String side = (z < -1 ? "N" : z > 1 ? "S" : "") + (x < -1 ? "W" : x > 1 ? "E" : "");
        return r.kind() + "," + days + "," + r.item() + "," + r.count() + ","
                + (r.replanted() ? 1 : 0) + "," + (side.isEmpty() ? "H" : side) + "," + e.dayCount();
    }
}
