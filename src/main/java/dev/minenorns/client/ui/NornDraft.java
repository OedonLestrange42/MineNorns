package dev.minenorns.client.ui;

import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Stop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Text stays editable across tab switches and GUI resizes, including incomplete coordinates. */
final class NornDraft {
    enum Tab { PROFILE, ROUTE, DIALOGUE, EVENT, TREE }

    static final class Invalid extends Exception {
        final Tab tab;
        final int row;

        Invalid(Tab tab, int row, String key) {
            super(key);
            this.tab = tab;
            this.row = row;
        }
    }

    static final class Coordinates {
        String x, y, z;

        Coordinates(Point point) {
            set(point);
        }

        void set(Point point) {
            x = Integer.toString(point.x());
            y = Integer.toString(point.y());
            z = Integer.toString(point.z());
        }

        Point parse(Tab tab, int row) throws Invalid {
            try {
                return new Point(Integer.parseInt(x.strip()), Integer.parseInt(y.strip()), Integer.parseInt(z.strip()));
            } catch (NumberFormatException e) {
                throw new Invalid(tab, row, "coordinates");
            }
        }
    }

    static final class Waypoint {
        String tick;
        final Coordinates position;

        Waypoint(int tick, Point point) {
            this.tick = Integer.toString(tick);
            position = new Coordinates(point);
        }
    }

    final UUID id;
    String name, skin, gender, tolerance;
    final Coordinates home, destination;
    boolean alive, determined, enabled, rain;
    String tick, radius, stay;
    final List<Waypoint> route = new ArrayList<>();
    final List<String> dialogue;
    String backstory;
    final TreeDraft tree;

    NornDraft(Norn norn) {
        id = norn.id();
        name = norn.name();
        skin = norn.skin();
        gender = norn.gender();
        alive = norn.alive();
        home = new Coordinates(norn.home());
        determined = norn.determined();
        tolerance = Integer.toString(norn.tolerance());
        norn.route().forEach(stop -> route.add(new Waypoint(stop.tick(), stop.point())));
        dialogue = new ArrayList<>(norn.dialogue());
        backstory = norn.backstory();
        tree = new TreeDraft(norn.tree());
        Excursion event = norn.event();
        enabled = event.enabled();
        tick = Integer.toString(event.tick());
        radius = Integer.toString(event.radius());
        rain = event.rain();
        destination = new Coordinates(event.destination());
        stay = Integer.toString(event.stay());
    }

    void addStop(Point position) {
        // Prefer whole in-game hours. More than 24 entries can share an hour.
        var taken = new HashSet<String>();
        route.forEach(stop -> taken.add(stop.tick.strip()));
        int next = 0;
        while (taken.contains(Integer.toString(next))) {
            next = (next + 1000) % 24000 + (next >= 23000 ? 1 : 0);
        }
        route.add(new Waypoint(next, position));
    }

    Norn build() throws Invalid {
        if (name.isBlank() || skin.isBlank() || gender.isBlank()) throw new Invalid(Tab.PROFILE, 0, "profile");
        Point spawn = home.parse(Tab.PROFILE, 0);
        int drift = number(tolerance, 2, 128, Tab.ROUTE, 0, "tolerance");
        var stops = new ArrayList<Stop>();
        var ticks = new HashSet<Integer>();
        for (int i = 0; i < route.size(); i++) {
            Waypoint waypoint = route.get(i);
            int time = number(waypoint.tick, 0, 23999, Tab.ROUTE, i, "tick");
            if (!ticks.add(time)) throw new Invalid(Tab.ROUTE, i, "duplicate");
            stops.add(new Stop(time, waypoint.position.parse(Tab.ROUTE, i)));
        }
        stops.sort(Comparator.comparingInt(Stop::tick));
        for (int i = 0; i < dialogue.size(); i++) {
            if (dialogue.get(i).isBlank()) throw new Invalid(Tab.DIALOGUE, i, "line");
        }
        Excursion event = new Excursion(enabled,
                number(tick, 0, 23999, Tab.EVENT, 0, "tick"),
                number(radius, 0, 128, Tab.EVENT, 0, "radius"), rain,
                destination.parse(Tab.EVENT, 0),
                number(stay, 0, 24000, Tab.EVENT, 0, "stay"));
        return new Norn(id, name.strip(), skin.strip(), gender.strip(), spawn, determined, drift,
                stops, dialogue.stream().map(String::strip).toList(), alive, event, tree.build(), backstory.strip());
    }

    static int number(String text, int min, int max, Tab tab, int row, String key) throws Invalid {
        try {
            int value = Integer.parseInt(text.strip());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
            // Both failures use the same field-specific range hint.
        }
        throw new Invalid(tab, row, key);
    }
}
