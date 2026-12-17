package dev.minenorns.brain;

import dev.minenorns.model.Point;

import java.util.function.BiPredicate;
import java.util.function.IntFunction;

/** Per-tick world observations passed into Brain without Minecraft imports. */
public record Sense(String lastHeard, long lastHeardAge, Point nearestPlayerPos,
                    BiPredicate<Double, String> playerHasItem, boolean riding, boolean addressed, int lastLine,
                    IntFunction<Horse> nearestHorse) {
    public record Horse(Point point, double distance) {}
    public static final Sense NONE = new Sense("", Long.MAX_VALUE, null, (r, q) -> false, false);

    public Sense(String lastHeard, long lastHeardAge, Point nearestPlayerPos,
                 BiPredicate<Double, String> playerHasItem, boolean riding) {
        this(lastHeard, lastHeardAge, nearestPlayerPos, playerHasItem, riding, true, -1);
    }

    public Sense(String lastHeard, long lastHeardAge, Point nearestPlayerPos,
                 BiPredicate<Double, String> playerHasItem, boolean riding, boolean addressed, int lastLine) {
        this(lastHeard, lastHeardAge, nearestPlayerPos, playerHasItem, riding, addressed, lastLine, null);
    }

    public Sense {
        lastHeard = lastHeard == null ? "" : lastHeard;
        playerHasItem = playerHasItem == null ? (r, q) -> false : playerHasItem;
    }
}
