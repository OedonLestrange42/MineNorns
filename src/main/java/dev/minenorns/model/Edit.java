package dev.minenorns.model;

/** Optimistic concurrency token prevents overwriting another editor's changes. */
public record Edit(String action, Norn norn, long revision) {}
