package dev.minenorns.model;

public record Point(int x, int y, int z) {
    public double distance(Point other) {
        double dx = (double) x - other.x, dy = (double) y - other.y, dz = (double) z - other.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
