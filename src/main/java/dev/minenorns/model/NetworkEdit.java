package dev.minenorns.model;

import java.util.List;
import java.util.UUID;

/** Membership changes are explicit. An ordinary wire edit cannot silently create or retire an action. */
public record NetworkEdit(UUID id, List<Change> changes, List<String> added, List<String> removed) {
    public record Change(String from, String to, Double before, Double after) {}

    public NetworkEdit(UUID id, List<Change> changes) {
        this(id, changes, List.of(), List.of());
    }

    public NetworkEdit {
        changes = List.copyOf(changes);
        // Previous clients send weight-only edits.
        added = added == null ? List.of() : List.copyOf(added);
        removed = removed == null ? List.of() : List.copyOf(removed);
    }
}
