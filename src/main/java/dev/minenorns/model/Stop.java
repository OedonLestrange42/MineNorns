package dev.minenorns.model;

/** A daily departure time in Minecraft ticks, measured from dawn. */
public record Stop(int tick, Point point) {}
