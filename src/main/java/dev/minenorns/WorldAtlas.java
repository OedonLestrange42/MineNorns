package dev.minenorns;

import dev.minenorns.model.Atlas;
import dev.minenorns.model.Destination;
import dev.minenorns.model.Landmark;
import dev.minenorns.model.Landmark.Link;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Rules;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-owned gazetteer. A pin only exists once. A resident may have heard
 * its name, know the way, or also attach a personal meaning to the same pin.
 * World pins have lifetimes independent of characters and their memories.
 */
final class WorldAtlas {
    enum Source { EDITOR, DISCOVERY, VILLAGER, RESIDENT }
    private record Key(UUID person, UUID pin) {}
    private record Fact(Key key, Link link, Source source, boolean witness, boolean visited) {}
    private record State(Atlas publicMap, List<Fact> bearings) {}
    private static final int MAX_WITNESSES = 512;
    private final Map<Key, Fact> bearings = new LinkedHashMap<>();
    private final Runnable dirty;
    private Atlas publicMap = Atlas.EMPTY;

    WorldAtlas(Runnable dirty) { this.dirty = dirty; }

    List<Landmark> places() { return publicMap.places(); }

    Atlas editor(UUID resident) {
        if (resident == null) return publicMap;
        return new Atlas(publicMap.revision(), places().stream().map(p -> {
            Fact fact = bearings.get(new Key(resident, p.id()));
            return fact == null ? p : p.withKnowledge(true, fact.link());
        }).toList());
    }

    List<Destination> destinations(UUID resident) {
        return editor(resident).places().stream().filter(p -> p.link() == Link.NONE)
                .map(Landmark::destination).toList();
    }

    Source source(UUID resident, UUID place) {
        Fact fact = bearings.get(new Key(resident, place));
        return fact == null ? null : fact.source();
    }

    boolean visited(UUID person, UUID place) {
        var fact = bearings.get(new Key(person, place));
        return fact != null && fact.visited();
    }

    /** A stale profile-only client cannot separate a home from its published pin. */
    String check(Norn resident, Atlas changes) {
        if (changes != null && changes.revision() != publicMap.revision()) return "atlas.stale";
        Atlas projected = changes == null ? editor(resident == null ? null : resident.id()) : changes;
        return Rules.validAtlas(projected, resident) ? "" : "atlas.invalid";
    }

    /** Called after all world checks and any fallible entity creation succeeded. */
    void commit(Norn resident, Atlas changes) {
        if (changes == null) return;
        UUID owner = resident == null ? null : resident.id();
        if (!check(resident, changes).isEmpty()) throw new IllegalArgumentException("Invalid atlas transaction");
        if (changes.equals(editor(owner))) return;
        Map<UUID, Landmark> old = new HashMap<>(), updated = new HashMap<>();
        for (var p : places()) old.put(p.id(), p);
        for (var p : changes.places()) updated.put(p.id(), p.publicEntry());
        // Renames keep directions. Moving a place invalidates the old directions for other residents.
        bearings.keySet().removeIf(k -> !updated.containsKey(k.pin()) ||
                !updated.get(k.pin()).point().equals(old.get(k.pin()).point()));
        if (owner != null) for (var p : changes.places()) {
            var key = new Key(owner, p.id());
            var fact = bearings.get(key);
            if (!p.known()) bearings.remove(key);
            else if (fact == null || fact.link() != p.link())
                bearings.put(key, new Fact(key, p.link(), Source.EDITOR, false, fact != null && fact.visited()));
        }
        publicMap = new Atlas(publicMap.revision() + 1,
                changes.places().stream().map(Landmark::publicEntry).toList());
        dirty.run();
    }

    void forget(UUID person, boolean deleted) {
        if (bearings.values().removeIf(f -> f.key().person().equals(person)
                && (deleted || f.source() != Source.EDITOR))) changed();
        if (!deleted) {
            bearings.replaceAll((key, f) -> key.person().equals(person) && f.visited()
                    ? new Fact(key, f.link(), f.source(), false, false) : f);
            dirty.run();
        }
    }

    private void changed() {
        publicMap = new Atlas(publicMap.revision() + 1, places());
        dirty.run();
    }

    boolean discover(UUID person, UUID place, boolean witness) {
        var key = new Key(person, place);
        var f = bearings.get(key);
        if (f != null && !f.visited()) {
            bearings.put(key, new Fact(key, f.link(), f.source(), f.witness(), true));
            dirty.run();
            return false;
        }
        return learn(person, place, Source.DISCOVERY, witness);
    }

    /** Discovery and conversation confer directions, never an owner's daily habit. */
    boolean ask(UUID listener, UUID guide, UUID place) {
        if (guide == null || guide.equals(listener)) return false;
        Fact answer = bearings.get(new Key(guide, place));
        return answer != null && learn(listener, place, answer.witness() ? Source.VILLAGER : Source.RESIDENT, false);
    }

    private boolean learn(UUID person, UUID place, Source source, boolean witness) {
        Key key = new Key(person, place);
        if (person == null || place == null || bearings.containsKey(key)
                || places().stream().noneMatch(p -> p.id().equals(place))) return false;
        if (witness && bearings.values().stream().filter(Fact::witness).count() >= MAX_WITNESSES) {
            // Bound the number of transient vanilla villagers, never evict a resident.
            var oldest = bearings.values().stream().filter(Fact::witness).findFirst().orElseThrow();
            bearings.remove(oldest.key());
        }
        bearings.put(key, new Fact(key, Link.NONE, source, witness, source == Source.DISCOVERY));
        if (witness) dirty.run();
        else changed();
        return true;
    }

    ByteBuffer save() {
        var state = new State(publicMap, new ArrayList<>(bearings.values()));
        return ByteBuffer.wrap(Packets.JSON.toJson(state).getBytes(StandardCharsets.UTF_8));
    }

    void restore(ByteBuffer buffer) {
        if (!buffer.hasRemaining()) return;
        try {
            var state = Packets.JSON.fromJson(StandardCharsets.UTF_8.decode(buffer.duplicate()).toString(), State.class);
            if (!Rules.validAtlas(state.publicMap(), null)) throw new IllegalArgumentException();
            var valid = state.publicMap().places().stream().map(Landmark::id).toList();
            int witnesses = 0;
            for (var fact : state.bearings()) {
                if (fact == null || fact.key() == null || fact.key().person() == null || fact.key().pin() == null
                        || fact.link() == null || fact.source() == null || !valid.contains(fact.key().pin())
                        || fact.link() != Link.NONE && fact.source() != Source.EDITOR
                        || fact.witness() && (fact.link() != Link.NONE || ++witnesses > MAX_WITNESSES)) continue;
                bearings.put(fact.key(), fact);
            }
            publicMap = state.publicMap();
        } catch (RuntimeException malformed) {
            bearings.clear();
            publicMap = Atlas.EMPTY;
            System.getLogger("minenorns").log(System.Logger.Level.WARNING, "Skipped malformed world atlas", malformed);
        }
    }
}
