package dev.minenorns.client.ui;

import dev.minenorns.client.ui.NornDraft.Coordinates;
import dev.minenorns.client.ui.NornDraft.Invalid;
import dev.minenorns.client.ui.NornDraft.Tab;
import dev.minenorns.client.ui.NornDraft.Waypoint;
import dev.minenorns.model.Atlas;
import dev.minenorns.model.Landmark;
import dev.minenorns.model.Landmark.Link;
import dev.minenorns.model.Point;

import java.util.*;

/** Bound map markers share the profile's actual coordinate and name fields. */
final class AtlasDraft {
    static final class Pin {
        private UUID id;
        private boolean home;
        private Waypoint memory;
        private Coordinates position;
        private String name = "";
        boolean known;
        String tags = "";

        private Pin(Coordinates position) { this.position = position; }
        boolean home() { return home; }
        boolean world() { return id != null; }
        boolean personal() { return home || memory != null; }
        String name() { return memory == null ? name : memory.place; }
        void name(String next) {
            if (memory == null) name = next;
            else memory.place = next;
        }

        Point point() {
            try {
                return position.parse(Tab.ROUTE, 0);
            } catch (Invalid incomplete) {
                return null;
            }
        }

        void move(Point point) { position.set(point); }
        List<String> activities() {
            return Arrays.stream(tags.split("[,，、;；]")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
        }
    }

    private final NornDraft draft;
    private final Atlas initial;
    private final Map<UUID, Pin> catalog = new LinkedHashMap<>();
    final List<Pin> pins = new ArrayList<>();
    Pin home;

    AtlasDraft(NornDraft draft, Atlas atlas) {
        this.draft = draft;
        initial = atlas;
        home = new Pin(draft.home);
        home.home = true;
        pins.add(home);
        draft.route.forEach(this::memory);
        for (var site : atlas.places()) {
            Pin pin = switch (site.link()) {
                case HOME -> home;
                case MEMORY -> pins.stream().filter(p -> p.memory != null && !p.world()
                        && site.name().equals(p.name()) && site.point().equals(p.point())).findFirst().orElse(null);
                case NONE -> null;
            };
            if (pin == null) {
                pin = new Pin(new Coordinates(site.point()));
                pins.add(pin);
            }
            pin.id = site.id();
            pin.name(site.name());
            pin.tags = String.join(", ", site.activities());
            pin.known = site.known();
            catalog.put(pin.id, pin);
        }
    }

    private Pin memory(Waypoint stop) {
        var pin = new Pin(stop.position);
        pin.memory = stop;
        pins.add(pin);
        return pin;
    }

    boolean canPublish() { return catalog.size() < Atlas.LIMIT; }
    boolean canRemember() { return draft.route.size() < 32; }

    /** A click produces a savable pin even before its suggested name is edited. */
    String nextName(String prefix) {
        var taken = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (Pin p : pins) taken.add(p.name().strip());
        int suffix = 1;
        while (taken.contains(prefix + " " + suffix)) suffix++;
        return prefix + " " + suffix;
    }

    int radius() {
        try {
            return Math.clamp(Integer.parseInt(draft.tolerance.strip()), 2, 128);
        } catch (NumberFormatException incomplete) {
            return 0;
        }
    }

    Pin add(Point at, String name, boolean world) {
        var pin = new Pin(new Coordinates(at));
        pin.name(name);
        pins.add(pin);
        if (world) publish(pin);
        else remember(pin);
        return pin;
    }

    void publish(Pin pin) {
        if (pin.world()) return;
        pin.id = UUID.randomUUID();
        pin.known = pin.personal();
        catalog.put(pin.id, pin);
    }

    void unpublish(Pin pin) {
        catalog.remove(pin.id);
        pin.id = null;
        pin.tags = "";
        if (!pin.personal()) pins.remove(pin);
    }

    void remember(Pin pin) {
        if (pin.personal()) return;
        draft.addStop(pin.point());
        pin.memory = draft.route.getLast();
        pin.memory.place = pin.name;
        pin.position = pin.memory.position;
        pin.known = true;
    }

    void forget(Pin pin) {
        if (pin.memory == null) return;
        pin.name = pin.memory.place;
        draft.route.remove(pin.memory);
        pin.memory = null;
        if (!pin.world()) pins.remove(pin);
    }

    /** A published former home remains a world landmark at its original coordinates. */
    void makeHome(Pin pin) {
        if (pin.home) return;
        Point at = pin.point();
        home.position = new Coordinates(home.point());
        home.home = false;
        if (!home.world()) pins.remove(home);
        if (pin.memory != null) {
            pin.name = pin.memory.place;
            draft.route.remove(pin.memory);
            pin.memory = null;
        }
        pin.home = pin.known = true;
        draft.home.set(at);
        pin.position = draft.home;
        home = pin;
    }

    void remove(Pin pin) {
        if (pin.home) throw new IllegalArgumentException("Home is required");
        if (pin.world()) unpublish(pin);
        forget(pin);
    }

    /** A plain profile save should never overwrite a newer world directory. */
    Atlas changes() throws Invalid {
        for (int i = 0; i < pins.size(); i++) {
            var p = pins.get(i);
            if (p.memory != null && p.name().isBlank()) throw new Invalid(Tab.ROUTE, i, "place");
        }
        var places = new ArrayList<Landmark>();
        var names = new HashSet<String>();
        for (var p : catalog.values()) {
            String name = p.name().strip();
            int index = pins.indexOf(p);
            if (name.isEmpty() || name.length() > 24) throw new Invalid(Tab.ROUTE, index, "place");
            if (!names.add(name.toLowerCase(Locale.ROOT))) throw new Invalid(Tab.ROUTE, index, "mapDuplicate");
            var tags = p.activities();
            if (tags.size() > 4 || tags.stream().anyMatch(tag -> tag.length() > 16))
                throw new Invalid(Tab.ROUTE, index, "mapTags");
            var link = p.home ? Link.HOME : p.memory != null ? Link.MEMORY : Link.NONE;
            places.add(new Landmark(p.id, name, p.position.parse(Tab.ROUTE, index), p.known || p.personal(), link, tags));
        }
        return places.equals(initial.places()) ? null : new Atlas(initial.revision(), places);
    }
}
