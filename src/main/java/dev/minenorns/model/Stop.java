package dev.minenorns.model;

/** A daily departure time in Minecraft ticks, measured from dawn. */
public record Stop(int tick, Point point, String place) {
    public Stop {
        place = place == null ? "" : place.strip();
    }

    public Stop(int tick, Point point) {
        this(tick, point, "");
    }
}
