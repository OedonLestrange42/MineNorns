package dev.minenorns.model;

import java.util.List;

/** The creator's brief. Progress through a day belongs to the individual agent. */
public record Life(String goal, String boundary, List<Ritual> rituals) {
    public static final Life EMPTY = new Life("", "", List.of());
    public static final int MAX_GOAL = 100;
    public static final int MAX_BOUNDARY = 100;
    public static final int MAX_RITUALS = 4;

    public Life {
        goal = goal == null ? "" : goal;
        boundary = boundary == null ? "" : boundary;
        rituals = rituals == null ? List.of() : List.copyOf(rituals);
    }
}
