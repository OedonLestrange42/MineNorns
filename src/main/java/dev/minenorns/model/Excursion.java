package dev.minenorns.model;

/** Zero radius disables the proximity condition. Stay is measured in server ticks. */
public record Excursion(boolean enabled, int tick, int radius, boolean rain, Point destination, int stay) {}
