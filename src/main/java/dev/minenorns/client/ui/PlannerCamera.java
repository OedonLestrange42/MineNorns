package dev.minenorns.client.ui;

import dev.minenorns.model.Point;

/** Coordinates are cell centres. North is up, positive X east and positive Z south. */
final class PlannerCamera {
    static final int SURFACE = Integer.MAX_VALUE;
    int x, y, width, height, cut = SURFACE;
    double centerX, centerZ, scale = 7;
    boolean ready;

    void center(Point point) {
        centerX = point.x() + .5;
        centerZ = point.z() + .5;
        ready = true;
    }

    void resize(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    boolean inside(double mx, double my) {
        return mx >= x && my >= y && mx < x + width && my < y + height;
    }

    double worldX(double mx) { return centerX + (mx - x - width * .5) / scale; }
    double worldZ(double my) { return centerZ + (my - y - height * .5) / scale; }
    int screenX(int bx) { return x + (int)Math.round(width * .5 + (bx + .5 - centerX) * scale); }
    int screenY(int bz) { return y + (int)Math.round(height * .5 + (bz + .5 - centerZ) * scale); }

    void pan(double dx, double dy) {
        centerX = Math.clamp(centerX - dx / scale, -30_000_000, 30_000_000);
        centerZ = Math.clamp(centerZ - dy / scale, -30_000_000, 30_000_000);
    }

    void zoom(double mx, double my, double direction) {
        double bx = worldX(mx), bz = worldZ(my);
        scale = Math.clamp(scale * Math.pow(1.25, Math.clamp(direction, -4, 4)), .5, 24);
        centerX += bx - worldX(mx);
        centerZ += bz - worldZ(my);
    }
}
