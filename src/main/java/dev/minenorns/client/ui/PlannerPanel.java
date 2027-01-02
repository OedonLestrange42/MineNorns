package dev.minenorns.client.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.minenorns.client.ui.AtlasDraft.Pin;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Point;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.minenorns.client.ui.DashboardScreen.*;
import static dev.minenorns.client.ui.PlannerCamera.SURFACE;

/** A local map editor over the unsaved profile and world directory. No world blocks are changed here. */
final class PlannerPanel {
    private static final int BLUE = 0xFF87C7FF, LILAC = 0xFFD2ABFF, INK = 0xF30C1623;
    private enum Mode { SELECT, HOME, MEMORY, WORLD }
    private final DashboardScreen ui;
    private final AtlasDraft atlas;
    private final PlannerCamera camera = new PlannerCamera();
    private PlannerTerrain terrain;
    private Mode mode = Mode.SELECT;
    private Pin selected;
    private boolean panning, sliding, placing, tags, moved, focusName;
    private double startX, startY;
    private int side, span, top, height, page, rows, min, max;
    private Component cursor;
    private DashboardScreen.Action floor;

    PlannerPanel(DashboardScreen ui, AtlasDraft atlas) {
        this.ui = ui;
        this.atlas = atlas;
    }

    void close() {
        if (terrain != null) terrain.close();
        terrain = null;
        panning = sliding = placing = false;
    }

    private static String key(Mode mode) { return "map.mode." + mode.name().toLowerCase(Locale.ROOT); }
    private static int color(Pin p) { return p.home() ? MINT : p.personal() ? BLUE : GOLD; }
    private Component name(Pin p) {
        if (p.name().isBlank()) return tr(p.home() ? "map.homeName" : "map.unnamed");
        return Component.literal(p.name());
    }

    private Component scope(Pin p) {
        if (p.home()) return tr(p.world() ? "map.bothHome" : "home.label");
        return tr(p.world() ? p.personal() ? "map.both" : "map.global" : "map.personal");
    }

    private static String xyz(Point p) { return p.x() + "   " + p.y() + "   " + p.z(); }
    private Component detail(Pin pin) {
        var tip = Component.empty().append(name(pin)).append("   ·   ").append(scope(pin));
        if (pin.point() != null) tip.append("\n" + xyz(pin.point()));
        if (pin.world()) {
            tip.append("\n").append(tr(pin.known ? "map.known" : "map.unknown"));
            if (!pin.tags.isBlank()) tip.append("\n" + pin.tags);
        }
        return tip;
    }

    Component status() {
        if (cursor != null) return cursor;
        if (mode != Mode.SELECT) return tr(key(mode) + ".help");
        if (selected != null && selected.point() != null) return position(name(selected), selected.point());
        return tr("map.help");
    }

    private Component position(Component label, Point point) {
        var text = tr("map.position", label, xyz(point));
        int radius = atlas.radius();
        if (ui.worldOnly() || mode == Mode.HOME || radius == 0 || atlas.home.point().distance(point) <= radius) return text;
        return Component.empty().append(tr("map.tooFar", radius)).withStyle(net.minecraft.ChatFormatting.GOLD)
                .append("    ").append(text);
    }

    void choose(Pin p, boolean center) {
        selected = p;
        mode = Mode.SELECT;
        tags = false;
        cursor = null;
        if (p != null && center && p.point() != null) {
            camera.center(p.point());
            if (p.point().y() > camera.cut) setFloor(p.point().y());
        }
    }

    void build(int x, int y, int w, int h, Entry entry) {
        if (terrain == null) terrain = new PlannerTerrain();
        if (!camera.ready) camera.center(ui.here());
        var level = Minecraft.getInstance().level;
        min = level.getMinY() + 1;
        max = level.getMaxY();
        top = y;
        height = h;
        span = Math.clamp(w / 3, 122, 194);
        side = x + w - span;
        camera.resize(x, y + 22, side - x - 22, h - 22);
        ui.layer((g, mx, my, delta) -> draw(g, mx, my, entry));
        ui.button(x, y, 18, Component.literal("−"), PLAIN, () -> zoom(-1)).tip("network.out");
        ui.button(x + 20, y, 18, Component.literal("+"), PLAIN, () -> zoom(1)).tip("network.in");
        int button = Math.min(74, (side - x - 51) / 2);
        ui.button(x + 41, y, button, tr("map.player"), PLAIN, () -> camera.center(ui.here())).tip("map.player.help");
        floor = ui.button(side - button - 6, y, button, floorLabel(), PLAIN,
                () -> setFloor(camera.cut == SURFACE ? ui.here().y() : SURFACE)).tip("map.floor.help");
        int dock = top + height + 27, size = Math.min(97, (w - 90) / 4);
        for (Mode next : Mode.values()) {
            var action = ui.button(x + next.ordinal() * (size + 3), dock, size, tr(key(next)),
                    next == mode ? SELECTED : PLAIN, () -> {
                        choose(null, false);
                        mode = next;
                        ui.redraw();
                    }).tip(key(next) + ".help");
            int shade = switch (next) {
                case SELECT -> TEXT;
                case HOME -> MINT;
                case MEMORY -> BLUE;
                case WORLD -> GOLD;
            };
            ui.layer((g, mx, my, d) -> g.fill(action.getX(), dock, action.getX() + 2, dock + 18, shade));
        }
        ui.layer((g, mx, my, delta) -> {
            g.fill(side, top, side + span, top + height, 0xFF142332);
            g.outline(side, top, span, height, 0xFF32445B);
        });
        if (selected == null) list();
        else edit(selected);
    }

    private void list() {
        int left = side + 4, w = span - 8;
        rows = Math.max(1, (height - 46) / 21);
        int last = (atlas.pins.size() - 1) / rows;
        page = Math.clamp(page, 0, last);
        ui.label(left, top + 6, tr("map.list", atlas.pins.size()), MINT);
        int start = page * rows;
        for (int i = 0; i < rows && start + i < atlas.pins.size(); i++) {
            var pin = atlas.pins.get(start + i);
            int y = top + 21 + i * 21;
            var select = ui.button(left, y, w, name(pin), PLAIN, () -> { choose(pin, true); ui.redraw(); });
            select.setTooltip(Tooltip.create(detail(pin)));
            ui.layer((g, mx, my, d) -> {
                g.fill(left, y, left + 3, y + 18, color(pin));
                if (pin.world() && pin.personal()) g.fill(left + w - 3, y, left + w, y + 18, GOLD);
            });
        }
        if (last > 0) {
            int y = top + height - 22;
            ui.button(left, y, 19, Component.literal("<"), PLAIN, () -> { page--; ui.redraw(); }).active = page > 0;
            ui.label(left + 25, y + 5, Component.literal((page + 1) + " / " + (last + 1)), MUTED);
            ui.button(left + w - 19, y, 19, Component.literal(">"), PLAIN, () -> { page++; ui.redraw(); }).active = page < last;
        } else {
            int y = top + 26 + atlas.pins.size() * 21;
            var lines = ui.getFont().split(tr(mode == Mode.SELECT ? "map.help" : key(mode) + ".help"), w - 6);
            if (y + lines.size() * 11 < top + height) ui.layer((g, mx, my, d) -> {
                for (int i = 0; i < lines.size(); i++) g.text(ui.getFont(), lines.get(i), left + 3, y + i * 11, MUTED, false);
            });
        }
    }

    private void mark(boolean personal) {
        ui.mapChange(personal);
        ui.redraw();
    }

    private void edit(Pin p) {
        int left = side + 4, y = top + 3, w = span - 8, half = (w - 3) / 2;
        boolean tall = height >= 225;
        int pitch = Math.clamp((height - 25) / 5, 20, 33);
        if (tags && !tall) {
            ui.button(left, y, w, tr("back"), PLAIN, () -> { tags = false; ui.redraw(); });
            tags(p, left, y + 34, w);
            return;
        }
        ui.button(left, y, 18, Component.literal("<"), PLAIN, () -> {
            page = Math.max(0, atlas.pins.indexOf(p)) / Math.max(1, rows);
            choose(null, false);
            ui.redraw();
        }).tip("map.back");
        ui.layer((g, mx, my, d) -> ui.drawFit(g, scope(p), left + 23, y + 5, w - 24, color(p)));
        if (pitch >= 30) ui.label(left, y + pitch - 10, tr("place"), MUTED);
        if (p.home() && !p.world()) ui.label(left, y + pitch + 5, name(p), TEXT);
        else {
            var field = ui.fieldBox(left, y + pitch, w, tr("place"), p.name(), 24, value -> {
                p.name(value);
                ui.mapChange(p.personal());
            });
            field.setHint(tr("map.unnamed"));
            if (focusName) {
                focusName = false;
                ui.setFocused(field);
                field.setHighlightPos(0);
            }
        }
        int scopeY = y + 2 * pitch;
        if (pitch >= 30) ui.label(left, scopeY - 10, tr("map.scope"), MUTED);
        ui.button(left, scopeY, half, tr(p.home() ? "home.label" : "map.personal"),
                p.personal() ? SELECTED : PLAIN, () -> {
                    if (p.personal()) atlas.forget(p);
                    else atlas.remember(p);
                    mark(true);
                }).tip("map.personal.help").active = !p.home() && p.world() && (p.personal() || atlas.canRemember());
        ui.button(left + half + 3, scopeY, w - half - 3, tr("map.global"),
                p.world() ? SELECTED : PLAIN, () -> {
                    if (p.world()) atlas.unpublish(p);
                    else {
                        if (p.home() && p.name().isBlank()) p.name(tr("map.homeName").getString());
                        atlas.publish(p);
                    }
                    mark(p.personal());
                }).tip("map.global.help").active = p.personal() && (p.world() || atlas.canPublish());
        int knownY = y + pitch * 3;
        if (p.world()) {
            if (pitch >= 30) ui.label(left, knownY - 10, tr("map.knowledge"), MUTED);
            ui.button(left, knownY, w, tr(p.known ? "map.known" : "map.unknown"), p.known ? SELECTED : PLAIN,
                    () -> { p.known = !p.known; mark(false); }).tip("map.knowledge.help")
                    .active = !p.personal() && !ui.worldOnly();
            if (tall) tags(p, left, y + pitch * 4, w);
            else ui.button(left, y + 4 * pitch, w, tr("map.tagsEdit", p.activities().size()), PLAIN,
                    () -> { tags = true; ui.redraw(); });
        } else {
            ui.button(left, knownY, w, tr("map.toPlayer"), PLAIN,
                    () -> { p.move(ui.here()); choose(p, true); mark(true); });
            ui.label(left, y + 4 * pitch + 5, tr("map.private"), MUTED);
        }
        int bottom = top + height - 22;
        if (height >= 253) {
            ui.layer((g, mx, my, d) -> ui.drawFit(g, Component.literal(xyz(p.point())), left, bottom - 15, w, MUTED));
        }
        ui.button(left, bottom, p.home() ? w : half, tr("map.locate"), PLAIN, () -> choose(p, true));
        if (!p.home()) ui.button(left + half + 3, bottom, w - half - 3, tr("delete"), DANGER, this::delete);
    }

    private void tags(Pin p, int x, int y, int w) {
        ui.label(x, y - 10, tr("map.activities"), MUTED);
        ui.fieldBox(x, y, w, tr("map.activities"), p.tags, 80, text -> {
            p.tags = text;
            ui.mapChange(false);
        }).setHint(tr("map.example"));
        int cell = (w - 2) / 2;
        var suggestions = List.of("sketch", "fish", "read", "walk");
        for (int i = 0; i < suggestions.size(); i++) {
            String tag = tr("map.tag." + suggestions.get(i)).getString();
            boolean active = p.activities().contains(tag);
            var toggle = ui.button(x + i % 2 * (cell + 2), y + 21 + i / 2 * 20, cell,
                    Component.literal(tag), active ? SELECTED : PLAIN, () -> {
                        var list = new ArrayList<>(p.activities());
                        if (!list.remove(tag)) list.add(tag);
                        p.tags = String.join(", ", list);
                        mark(false);
                    });
            toggle.active = active || p.activities().size() < 4;
        }
    }

    private void delete() {
        var p = selected;
        if (p == null || p.home()) return;
        ui.confirmMap(name(p), () -> {
            boolean personal = p.personal();
            atlas.remove(p);
            choose(null, false);
            mark(personal);
        });
    }

    private Component floorLabel() {
        return camera.cut == SURFACE ? tr("map.surface") : Component.literal("Y " + camera.cut);
    }

    private void setFloor(int y) {
        camera.cut = y == SURFACE ? SURFACE : Math.clamp(y, min, max);
        if (floor != null) floor.setMessage(floorLabel());
    }

    private void shift(int delta) {
        int current = camera.cut == SURFACE ? ui.here().y() : camera.cut;
        setFloor(current + delta > max ? SURFACE : current + delta);
    }

    private void slide(double my) {
        double fraction = Math.clamp((my - camera.y - 16) / (camera.height - 32), 0, 1);
        setFloor((int)Math.round(max - (max - min) * fraction));
    }

    private void zoom(int direction) {
        camera.zoom(camera.x + camera.width * .5, camera.y + camera.height * .5, direction);
    }

    private boolean slider(double mx, double my) {
        return mx >= camera.x + camera.width && mx < side - 3 && my >= camera.y && my < camera.y + camera.height;
    }

    boolean scroll(double mx, double my, double direction) {
        if (slider(mx, my) || floor.isMouseOver(mx, my)) shift(direction > 0 ? 1 : -1);
        else if (camera.inside(mx, my)) camera.zoom(mx, my, direction);
        else if (selected == null && mx >= side && mx < side + span && my >= top && my < top + height) {
            page += direction > 0 ? -1 : 1;
            ui.redraw();
        } else return false;
        return true;
    }

    private Point pick(double mx, double my) {
        if (!camera.inside(mx, my)) return null;
        int x = (int)Math.floor(camera.worldX(mx)), z = (int)Math.floor(camera.worldZ(my));
        int y = terrain.surfaceY(x, z, camera.cut);
        return y == Integer.MIN_VALUE ? null : new Point(x, y, z);
    }

    private Pin hit(double mx, double my) {
        Pin best = null;
        double distance = 7;
        for (var pin : atlas.pins) {
            Point point = pin.point();
            if (point == null || point.y() > camera.cut) continue;
            double d = Math.hypot(mx - camera.screenX(point.x()), my - camera.screenY(point.z()));
            if (d < distance || d == distance && pin == selected) {
                distance = d;
                best = pin;
            }
        }
        return best;
    }

    boolean press(double mx, double my, int button, boolean twice) {
        if (button == InputConstants.MOUSE_BUTTON_LEFT && slider(mx, my)) {
            if (my < camera.y + 14) shift(1);
            else if (my > camera.y + camera.height - 14) shift(-1);
            else {
                sliding = true;
                slide(my);
            }
            return true;
        }
        if (!camera.inside(mx, my)) return false;
        if (button == InputConstants.MOUSE_BUTTON_MIDDLE) panning = true;
        else if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            choose(null, false);
            ui.redraw();
        } else if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            var pin = hit(mx, my);
            if (mode == Mode.SELECT) {
                choose(pin, twice);
                if (pin != null) placing = true;
                else panning = true;
                ui.redraw();
            } else placing = true;
            startX = mx;
            startY = my;
            moved = false;
        } else return false;
        return true;
    }

    boolean drag(double mx, double my, double dx, double dy) {
        if (sliding) slide(my);
        else if (panning) camera.pan(dx, dy);
        else if (placing) moved |= Math.hypot(mx - startX, my - startY) > 2;
        else return false;
        return true;
    }

    boolean release(double mx, double my) {
        boolean used = sliding || panning || placing;
        boolean place = placing && (mode != Mode.SELECT || moved);
        sliding = panning = placing = false;
        if (place && camera.inside(mx, my)) place(mx, my);
        return used;
    }

    private void place(double mx, double my) {
        var at = pick(mx, my);
        var existing = hit(mx, my);
        if (mode == Mode.HOME && existing != null && existing.world()) {
            atlas.makeHome(existing);
            choose(existing, false);
        } else if (mode == Mode.MEMORY && existing != null && existing.world() && !existing.personal() && atlas.canRemember()) {
            atlas.remember(existing);
            choose(existing, false);
        } else if (mode == Mode.WORLD && existing != null && existing.personal() && !existing.world() && atlas.canPublish()) {
            if (existing.home() && existing.name().isBlank()) existing.name(tr("map.homeName").getString());
            atlas.publish(existing);
            choose(existing, false);
        } else if (at == null) {
            ui.message(tr("map.unsafe"));
            return;
        } else if (mode == Mode.HOME || mode == Mode.SELECT) {
            if (mode == Mode.HOME) choose(atlas.home, false);
            selected.move(at);
        } else {
            boolean world = mode == Mode.WORLD;
            if (world ? !atlas.canPublish() : !atlas.canRemember()) {
                ui.message(tr("map.limit"));
                return;
            }
            var prefix = tr(world ? "map.newWorld" : "map.newMemory").getString();
            choose(atlas.add(at, atlas.nextName(prefix), world), false);
            focusName = true;
            mark(selected.personal());
            ui.message(tr("map.placed", name(selected)));
            return;
        }
        mark(selected.personal());
    }

    private void draw(GuiGraphicsExtractor g, int mx, int my, Entry entry) {
        var c = camera;
        var font = ui.getFont();
        int right = c.x + c.width, bottom = c.y + c.height;
        terrain.draw(g, c.x, c.y, c.width, c.height, c.centerX, c.centerZ, c.scale, c.cut);
        boolean inside = c.inside(mx, my);
        var under = inside ? hit(mx, my) : null;
        var at = pick(mx, my);
        cursor = null;
        g.enableScissor(c.x, c.y, right, bottom);
        if (inside) {
            g.requestCursor(panning || placing ? CursorTypes.RESIZE_ALL : under == null ? CursorTypes.CROSSHAIR : CursorTypes.POINTING_HAND);
            if (under != null && !placing) cursor = position(name(under), under.point());
            else if (at != null) cursor = position(tr(key(mode)), at);
            else cursor = tr("map.unsafe");
            if (!panning && (mode != Mode.SELECT || placing)) {
                int size = Math.max(5, (int)Math.round(c.scale));
                g.outline(mx - size / 2, my - size / 2, size, size, at == null ? RED : TEXT);
            }
        }
        var player = ui.here();
        int px = c.screenX(player.x()), py = c.screenY(player.z());
        g.fill(px - 3, py - 3, px + 4, py + 4, INK);
        g.fill(px - 2, py - 2, px + 3, py + 3, TEXT);
        if (entry != null && entry.norn().alive() && entry.position() != null && entry.position().y() <= c.cut) {
            int dx = c.screenX(entry.position().x()), dy = c.screenY(entry.position().z());
            g.fill(dx - 3, dy - 3, dx + 4, dy + 4, INK);
            g.fill(dx - 2, dy - 2, dx + 3, dy + 3, LILAC);
            if (Math.hypot(dx - px, dy - py) > 12) {
                g.fill(dx - 21, dy + 5, dx + 22, dy + 16, INK);
                g.text(font, "Dolores", dx - 19, dy + 7, LILAC, false);
            }
        }
        var labels = new ArrayList<Integer>();
        for (var pin : atlas.pins) if (pin != selected && pin != under) marker(g, pin, labels, false);
        if (under != null && under != selected) marker(g, under, labels, true);
        if (selected != null) marker(g, selected, labels, true);
        if (placing && moved && at != null) g.outline(mx - 5, my - 5, 11, 11, MINT);
        if (c.width >= 180) {
            g.fill(c.x + 4, bottom - 15, c.x + 64, bottom - 4, INK);
            g.text(font, tr("map.scale", Math.round(48 / c.scale)), c.x + 7, bottom - 13, TEXT, false);
            g.fill(c.x + 4, bottom - 5, c.x + 52, bottom - 4, TEXT);
        }
        g.disableScissor();
        g.outline(c.x, c.y, c.width, c.height, 0xFF415772);
        int bar = right + 9;
        g.fill(right + 2, c.y, side - 4, bottom, PLAIN);
        g.text(font, "+", bar - 3, c.y + 3, TEXT, false);
        g.text(font, "−", bar - 3, bottom - 11, TEXT, false);
        g.fill(bar - 1, c.y + 15, bar + 1, bottom - 15, 0xFF597484);
        int position = c.y + 16 + (c.cut == SURFACE ? 0 : (max - c.cut) * (c.height - 32) / (max - min));
        g.fill(bar - 5, position - 2, bar + 5, position + 3, MINT);
        if (slider(mx, my)) {
            g.requestCursor(CursorTypes.POINTING_HAND);
            cursor = tr("map.floor.help");
        }
    }

    private void marker(GuiGraphicsExtractor g, Pin p, List<Integer> rows, boolean focus) {
        var at = p.point();
        if (at == null || at.y() > camera.cut) return;
        int x = camera.screenX(at.x()), y = camera.screenY(at.z());
        if (!camera.inside(x, y)) return;
        int shade = color(p);
        g.fill(x - 4, y - 4, x + 5, y + 5, INK);
        g.fill(x - 3, y - 3, x + 4, y + 4, shade);
        g.fill(x - 1, y - 1, x + 2, y + 2, INK);
        if (p.world() && p.personal()) g.outline(x - 5, y - 5, 11, 11, GOLD);
        if (focus) g.outline(x - 7, y - 7, 15, 15, TEXT);
        if (!focus && (camera.scale < 2 || rows.stream().anyMatch(other -> Math.abs(other - y) < 14))) return;
        int w = Math.min(camera.width - 10, ui.getFont().width(name(p)) + 8);
        int left = Math.clamp(x - w / 2, camera.x + 3, camera.x + camera.width - w - 3);
        int row = y < camera.y + 23 ? y + 9 : y - 21;
        g.fill(left, row, left + w, row + 12, INK);
        g.fill(left, row, left + 2, row + 12, shade);
        ui.drawFit(g, name(p), left + 5, row + 2, w - 7, focus ? TEXT : shade);
        rows.add(y);
    }

    boolean key(int key) {
        if (key == InputConstants.KEY_DELETE && selected != null) {
            delete();
            return true;
        }
        return false;
    }
}
