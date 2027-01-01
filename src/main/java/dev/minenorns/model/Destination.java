package dev.minenorns.model;

import java.util.List;
import java.util.UUID;

/** Safe for decision making. A rumour has a name and activities but no position. */
public record Destination(UUID id, String name, Point point, List<String> activities) {
    public Destination {
        activities = List.copyOf(activities);
    }
}
