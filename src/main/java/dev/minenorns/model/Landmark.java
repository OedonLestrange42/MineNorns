package dev.minenorns.model;

import java.util.List;
import java.util.UUID;

/** Only name, point, id and activities are public world data.
 * The link and knowledge flags are specific to the current resident. */
public record Landmark(UUID id, String name, Point point, boolean known, Link link, List<String> activities) {
    public enum Link { NONE, HOME, MEMORY }

    public Landmark {
        activities = List.copyOf(activities);
    }

    public Landmark withKnowledge(boolean located, Link relationship) {
        return new Landmark(id, name, point, located, relationship, activities);
    }

    public Landmark publicEntry() { return withKnowledge(false, Link.NONE); }

    public Destination destination() {
        return new Destination(id, name, known ? point : null, activities);
    }
}
