package dev.minenorns.model;

import java.util.List;

/** An editor's view of the world's landmarks projected onto one resident. */
public record Atlas(long revision, List<Landmark> places) {
    public static final int LIMIT = 48;
    public static final Atlas EMPTY = new Atlas(0, List.of());

    public Atlas {
        places = List.copyOf(places);
    }
}
