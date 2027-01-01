package dev.minenorns.model;

import java.util.List;
import java.util.UUID;

/** Compare and swap just the touched connections. Absence means create (before) or remove (after). */
public record NetworkEdit(UUID id, List<Change> changes) {
    public record Change(String from, String to, Double before, Double after) {}

    public NetworkEdit {
        changes = List.copyOf(changes);
    }
}
