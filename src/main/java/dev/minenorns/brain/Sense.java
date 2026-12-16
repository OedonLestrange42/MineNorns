package dev.minenorns.brain;

import dev.minenorns.model.Point;

import java.util.function.BiPredicate;

/** Per-tick world observations passed into Brain without Minecraft imports. */
public record Sense(String lastHeard, long lastHeardAge, Point nearestPlayerPos,
                    BiPredicate<Double, String> playerHasItem, boolean riding) {
    public static final Sense NONE = new Sense("", Long.MAX_VALUE, null, (r, q) -> false, false);

    public Sense {
        lastHeard = lastHeard == null ? "" : lastHeard;
        playerHasItem = playerHasItem == null ? (r, q) -> false : playerHasItem;
    }
}
