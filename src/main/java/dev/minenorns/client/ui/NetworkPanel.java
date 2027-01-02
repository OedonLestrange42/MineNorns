package dev.minenorns.client.ui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.minenorns.client.ui.NetworkLayout.Pos;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Edit;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import dev.minenorns.model.NetworkView.Node;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static dev.minenorns.client.ui.DashboardScreen.*;
import static dev.minenorns.client.ui.NetworkLayout.*;

/** Live network and a frozen, editable preview sharing one graph renderer and camera. */
final class NetworkPanel {
    private static final int BLUE = 0xFF87C7FF, LILAC = 0xFFC7A3FF;
    private final DashboardScreen ui;
    private NetworkPositions positions;
    private Map<String, Pos> moved = new HashMap<>();
    private NetworkEditor editor;
    private boolean movedCard, connecting;
    private Entry entry;
    private NetworkView graph;
    private NetworkLayout layout;
    private int x, y, width, height;
    private double zoom = 1, panX, panY;
    private boolean all, held, helping, dragging, navigating;
    private String selected, moving;
    private Edge selectedEdge;
    private DashboardScreen.Action follow, overview;

    NetworkPanel(DashboardScreen ui) { this.ui = ui; }

    static Component phase(Entry entry) {
        var view = entry.network();
        if (view == null || "DEAD".equals(entry.phase()) || "UNLOADED".equals(entry.phase()))
            return tr("phase." + entry.phase().toLowerCase(Locale.ROOT));
        return tr("action." + view.action().toLowerCase(Locale.ROOT));
    }

    Component status() {
        if (editing()) return editor.status();
        if (graph == null) return phase(entry);
        if (selectedEdge != null) return tr("network.weight", label(selectedEdge.from()),
                label(selectedEdge.to()), signed(selectedEdge.weight()));
        if (selected != null && layout.nodes.containsKey(selected)) {
            Node n = layout.nodes.get(selected);
            return Component.empty().append(label(n.id())).append(n.learned() ? "" : "  =  " + n.formula())
                    .append("     " + signed(n.value()));
        }
        return tr("network.stats", graph.nights(), graph.grown(), graph.tuned(), graph.pruned());
    }

    Component details() {
        if (editing()) return editor.details();
        if (selectedEdge != null) return weight(selectedEdge);
        if (layout == null || selected == null || !layout.nodes.containsKey(selected)) return null;
        var n = layout.nodes.get(selected);
        return Component.literal(n.id() + "  =  " + n.formula() + "     " + signed(n.value()));
    }

    private void display(NetworkView view, boolean reset) {
        var next = new NetworkLayout(view, all);
        boolean changed = layout == null || !next.positions.keySet().equals(layout.positions.keySet());
        moved = positions.forMode(all);
        if (!editing()) moved.keySet().retainAll(next.nodes.keySet());
        moved.forEach(next::place);
        if (!next.positions.containsKey(selected)) selected = null;
        if (selectedEdge != null && !next.links.contains(selectedEdge)) selectedEdge = null;
        layout = next;
        graph = view;
        if (reset || changed && !all) fit();
    }

    boolean update(Entry next) {
        entry = next;
        if (helping || held || dragging) return false;
        if (graph == null || next.network() == null) return graph != next.network();
        display(next.network(), false);
        return false;
    }

    void build(Entry entry, int left, int top, int span, int h, boolean dirty) {
        this.entry = entry;
        if (positions == null) positions = NetworkPositions.open(entry.norn().id());
        x = left;
        y = top + 17;
        width = span;
        height = h - 17;
        release();
        int dock = top + h + 27;
        if (helping) {
            var lines = ui.getFont().split(tr("network.legend"), span - 16);
            ui.layer((g, mx, my, delta) -> {
                g.fill(x, top + 3, x + width, top + h, 0xFF0C1520);
                for (int i = 0; i < lines.size(); i++)
                    g.text(ui.getFont(), lines.get(i), x + 8, top + 10 + 11 * i, TEXT, false);
            });
            ui.button(x, dock, 76, tr("back"), PLAIN, this::toggleHelp);
            return;
        }
        if (entry.network() == null || entry.network().nodes().isEmpty()) {
            graph = null;
            layout = null;
            ui.label(x, top + 10, tr("network.waiting"), MUTED);
            return;
        }
        if (held && graph != null) fit();
        else {
            display(entry.network(), true);
            if (all && selected != null) center(selected, 1);
            else if (all && zoom < .62) center(layout.winner, .85);
        }
        int available = span - (dirty ? 80 : 0);
        int pool = Math.clamp(span / 7, 59, 84);
        int cell = Math.clamp((available - 60 - (dirty ? 0 : pool + 4)) / (dirty ? 4 : 5), 34, 80);
        int cursor = x;
        follow = ui.button(cursor, dock, cell, tr("network.follow"), PLAIN, () -> mode(false)).tip("network.follow.help");
        cursor += cell + 3;
        overview = ui.button(cursor, dock, cell, tr("network.all"), PLAIN, () -> mode(true)).tip("network.all.help");
        cursor += cell + 5;
        ui.button(cursor, dock, 18, Component.literal("−"), PLAIN, () -> zoomCenter(-1)).tip("network.out");
        cursor += 20;
        ui.button(cursor, dock, 18, Component.literal("+"), PLAIN, () -> zoomCenter(1)).tip("network.in");
        cursor += 21;
        ui.button(cursor, dock, cell, tr("network.fit"), PLAIN, this::fit).tip("network.fit.help");
        if (!dirty) {
            cursor += cell + 4;
            ui.button(cursor, dock, cell, tr("network.edit"), PLAIN, () -> openEditor(false)).tip("network.edit.help");
            ui.button(cursor + cell + 4, dock, pool, tr("net.pool"), PRIMARY, () -> openEditor(true)).tip("net.pool.help");
        }
        ui.button(x + available - cell, dock, cell, tr("network.help"), PLAIN, this::toggleHelp);
        ui.layer((g, mx, my, delta) -> draw(g, mx, my));
    }

    private void toggleHelp() {
        helping = !helping;
        ui.redraw();
    }

    boolean editing() { return editor != null; }

    private void openEditor(boolean pool) {
        editor = new NetworkEditor(ui, this, graph, selected, selectedEdge);
        held = false;
        all = true;
        if (pool) editor.togglePool();
        else {
            ui.redraw();
            editor.focus(true);
        }
    }

    /** A newly installed action may be ineligible now and would disappear in the live trace. */
    void afterSave(NetworkPanel previous) {
        if (!previous.editing()) return;
        all = true;
        selected = previous.editor.target();
    }

    void buildEditor(int left, int top, int span, int h) {
        x = left;
        y = top + 32;
        int side = Math.clamp(span / 3, 124, 182);
        int oldWidth = width, oldHeight = height;
        width = span - side - 6;
        height = h - 86;
        display(editor.draft.preview(), false);
        if (width != oldWidth || height != oldHeight) {
            panX += (width - oldWidth) * .5;
            panY += (height - oldHeight) * .5;
        }
        int right = left + span;
        var title = tr("net.title", editor.draft.changes().size());
        int poolWidth = Math.min(88, span - 212);
        int titleWidth = span - 215 - poolWidth;
        ui.layer((g, mx, my, delta) -> {
            if (titleWidth > 38) ui.drawFit(g, title, left + 81 + poolWidth, top + 11, titleWidth, GOLD);
            draw(g, mx, my);
        });
        ui.button(left + 76, top + 6, poolWidth, tr("net.pool"), editor.pooling() ? SELECTED : PRIMARY,
                editor::togglePool).tip("net.pool.help");
        ui.button(right - 130, top + 6, 62, tr("cancel"), PLAIN, this::cancel);
        ui.button(right - 64, top + 6, 64, tr("save"), PRIMARY, this::save).tip("net.save.help");
        editor.build(right - side, y, side, height);
        int dock = top + h - 27;
        int cell = Math.min(72, (span - 58) / 5);
        ui.button(left, dock, cell, tr("network.fit"), PLAIN, this::fit).tip("network.fit.help");
        ui.button(left + cell + 3, dock, 18, Component.literal("−"), PLAIN, () -> zoomCenter(-1)).tip("network.out");
        ui.button(left + cell + 24, dock, 18, Component.literal("+"), PLAIN, () -> zoomCenter(1)).tip("network.in");
        int next = left + cell + 46;
        ui.button(next, dock, cell, tr("net.undo"), PLAIN, () -> editor.history(false)).active = editor.draft.canUndo();
        ui.button(next + cell + 3, dock, cell, tr("net.redo"), PLAIN, () -> editor.history(true)).active = editor.draft.canRedo();
        ui.button(next + cell * 2 + 6, dock, cell, tr("net.reset"), PLAIN, this::reset).tip("net.reset.help");
        ui.button(right - cell, dock, cell, tr("reload"), PLAIN, () -> leaveEditor(() -> ui.send(new Edit("refresh", null, 0))));
    }

    private void leaveEditor(Runnable leave) {
        if (editor.dirty()) ui.confirm("discard", leave);
        else leave.run();
    }

    void cancel() {
        if (editor.closePicker()) return;
        leaveEditor(() -> {
            editor = null;
            mode(false);
            ui.redraw();
        });
    }

    void save() { editor.save(entry); }

    void focusAction(String id, boolean recenter) {
        selected = id;
        selectedEdge = null;
        if (recenter) center(id, 1);
    }

    void focus(String source, String target, boolean recenter) {
        selected = source;
        selectedEdge = layout.links.stream().filter(e -> e.from().equals(source) && e.to().equals(target))
                .findFirst().orElse(null);
        if (!recenter) return;
        Pos a = layout.positions.get(source), b = layout.positions.get(target);
        if (a == null) a = b;
        if (b == null) b = a;
        if (a == null) { fit(); return; }
        zoom = Math.clamp(Math.min((width - 14.) / (Math.abs(a.x() - b.x()) + W),
                (height - 20.) / (Math.abs(a.y() - b.y()) + H)), .45, 1);
        double right = layout.positions.get("result").x() + W;
        // Include the neighbouring columns whenever they fit at a legible scale.
        if (right > 0 && right * .85 + 14 <= width && a.x() >= 0 && b.x() >= 0
                && a.x() + W <= right && b.x() + W <= right) {
            zoom = Math.min(zoom, (width - 14) / right);
            panX = (width - right * zoom) / 2;
        } else panX = (width - (a.x() + b.x() + W) * zoom) / 2;
        panY = (height - (a.y() + b.y() + H) * zoom) / 2;
    }

    private void storePositions() {
        if (!positions.save()) ui.message(tr("net.layoutError"));
    }

    private void reset() {
        moved.clear();
        storePositions();
        if (editing()) {
            display(graph, true);
            editor.focus(true);
        } else mode(all);
    }

    private void mode(boolean full) {
        release();
        all = full;
        held = false;
        selected = null;
        selectedEdge = null;
        display(entry.network(), true);
        if (all && zoom < .62) center(layout.winner, .85);
    }

    private record MapArea(int left, int top, int w, int h, double originX, double originY, double scale) {
        boolean hit(double mx, double my) { return mx >= left && mx <= left+w && my >= top && my <= top+h; }
    }

    private MapArea overviewMap() {
        if (!all || layout == null || layout.positions.isEmpty()) return null;
        if (editing() && width < 210) return null; // keep the inspector's focused card and ports clickable
        double minX = Double.POSITIVE_INFINITY, minY = minX, maxX = -minX, maxY = -minX;
        for (Pos p : layout.positions.values()) {
            minX = Math.min(minX, p.x());
            minY = Math.min(minY, p.y());
            maxX = Math.max(maxX, p.x() + W);
            maxY = Math.max(maxY, p.y() + H);
        }
        if (minX * zoom + panX >= 0 && maxX * zoom + panX <= width
                && minY * zoom + panY >= 0 && maxY * zoom + panY <= height) return null;
        int mw = Math.clamp(width / 7, 48, 100), mh = Math.clamp(height / 2, 50, 130);
        double scale = Math.min((mw - 10.) / (maxX - minX), (mh - 10.) / (maxY - minY));
        int left = x + width - mw - 5, top = y + height - mh - 5;
        return new MapArea(left, top, mw, mh, left + (mw - (maxX + minX) * scale) / 2,
                top + (mh - (maxY + minY) * scale) / 2, scale);
    }

    private void drawMap(GuiGraphicsExtractor g, MapArea area) {
        int left = area.left, top = area.top, right = left + area.w, bottom = top + area.h;
        g.fill(left, top, right, bottom, 0xF5101C2B);
        g.outline(left, top, area.w, area.h, 0xFF425770);
        for (var item : layout.positions.entrySet()) {
            Pos p = item.getValue();
            int px = (int)(area.originX + p.x() * area.scale), py = (int)(area.originY + p.y() * area.scale);
            g.fill(px, py, px + Math.max(2, (int)(W * area.scale)), py + Math.max(1, (int)(H * area.scale)),
                    item.getKey().equals(layout.winner) ? GOLD : tint(layout.nodes.get(item.getKey())));
        }
        int vx = Math.clamp((int)(area.originX - panX * area.scale / zoom), left + 1, right - 3);
        int vy = Math.clamp((int)(area.originY - panY * area.scale / zoom), top + 1, bottom - 3);
        int endX = Math.clamp((int)(area.originX + (width - panX) * area.scale / zoom), vx + 2, right - 1);
        int endY = Math.clamp((int)(area.originY + (height - panY) * area.scale / zoom), vy + 2, bottom - 1);
        g.fill(vx, vy, endX, endY, 0x33B4D2EE);
        g.outline(vx, vy, endX - vx, endY - vy, TEXT);
    }

    private void fit() {
        if (layout == null || layout.positions.isEmpty()) return;
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = minX, maxY = maxX;
        for (Pos p : layout.positions.values()) {
            minX = Math.min(minX, p.x());
            minY = Math.min(minY, p.y());
            maxX = Math.max(maxX, p.x() + W);
            maxY = Math.max(maxY, p.y() + H);
        }
        zoom = Math.clamp(Math.min((width - 18.) / (maxX - minX), (height - 12.) / (maxY - minY)), .06, 1.65);
        panX = (width - (maxX + minX) * zoom) / 2;
        panY = (height - (maxY + minY) * zoom) / 2;
    }

    private void center(String id, double scale) {
        Pos p = layout.positions.get(id);
        if (p == null) return;
        zoom = scale;
        panX = width * .55 - (p.x() + W * .5) * zoom;
        // On compact canvases the minimap occupies the lower right of the focused card.
        panY = height * (all && width < 245 ? .30 : .5) - (p.y() + H * .5) * zoom;
    }

    private boolean inside(double mx, double my) {
        return layout != null && !helping && mx >= x && mx < x + width && my >= y && my < y + height;
    }

    boolean scroll(double mx, double my, double direction) {
        if (editing() && editor.scroll(mx, my, direction)) return true;
        if (!inside(mx, my)) return false;
        double next = Math.clamp(zoom * Math.pow(1.19, Math.clamp(direction, -4, 4)), .06, 2.6);
        panX = mx - x - (mx - x - panX) * next / zoom;
        panY = my - y - (my - y - panY) * next / zoom;
        zoom = next;
        if (!all) held = true;
        return true;
    }

    private void zoomCenter(int direction) { scroll(x + width / 2., y + height / 2., direction); }

    boolean press(double mx, double my, int button, boolean twice) {
        if (!inside(mx, my)) return false;
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            selectedEdge = null;
            selected = null;
            return true;
        }
        if (button != InputConstants.MOUSE_BUTTON_LEFT && button != InputConstants.MOUSE_BUTTON_MIDDLE) return false;
        var area = overviewMap();
        if (area != null && area.hit(mx, my)) {
            navigating = dragging = true;
            moving = null;
            panX = width / 2. - (mx - area.originX) * zoom / area.scale;
            panY = height / 2. - (my - area.originY) * zoom / area.scale;
            return true;
        }
        if (!all) held = true;
        double px = (mx - x - panX) / zoom, py = (my - y - panY) / zoom;
        boolean left = button == InputConstants.MOUSE_BUTTON_LEFT;
        selected = left ? layout.hit(px, py) : null;
        selectedEdge = left && selected == null ? hitWire(px, py) : null;
        if (selected != null && twice) center(selected, Math.max(zoom, 1.1));
        connecting = editing() && selected != null && editor.source(selected)
                && Math.abs(px - layout.positions.get(selected).x() - W) <= 6
                && Math.abs(py - layout.positions.get(selected).y() - H / 2.) <= 6;
        moving = selected;
        dragging = true;
        return true;
    }

    boolean drag(double dx, double dy) {
        if (!dragging) return false;
        if (connecting) return true;
        if (navigating) {
            var map = overviewMap();
            if (map == null) return true;
            panX -= dx * zoom / map.scale;
            panY -= dy * zoom / map.scale;
        } else if (moving == null) {
            panX += dx;
            panY += dy;
        } else {
            Pos p = layout.positions.get(moving);
            var next = new Pos(Math.clamp(p.x() + dx / zoom, -5000, 5000), Math.clamp(p.y() + dy / zoom, -5000, 5000));
            layout.place(moving, next);
            moved.put(moving, next);
            movedCard = true;
        }
        return true;
    }

    boolean release(double mx, double my) {
        if (editing() && dragging && !navigating && !movedCard && (selected != null || selectedEdge != null)) {
            String end = connecting && inside(mx, my)
                    ? layout.hit((mx - x - panX) / zoom, (my - y - panY) / zoom) : null;
            release();
            editor.select(selected, selectedEdge, end);
            return true;
        }
        return release();
    }

    private boolean release() {
        boolean was = dragging;
        if (movedCard) storePositions();
        navigating = dragging = movedCard = connecting = false;
        moving = null;
        return was;
    }

    boolean key(int code) {
        if (layout == null || helping) return false;
        switch (code) {
            case InputConstants.KEY_F -> fit();
            case InputConstants.KEY_R -> reset();
            case InputConstants.KEY_EQUALS -> zoomCenter(1);
            case InputConstants.KEY_MINUS -> zoomCenter(-1);
            case InputConstants.KEY_SPACE -> {
                if (editing()) return false;
                mode(false);
            }
            default -> { return false; }
        }
        return true;
    }

    /** A completed or interrupted project must leave room for what Dolores is doing now. */
    record Header(int title, int bar, int actionOffset, boolean showAction, boolean showCounts) {
        int percentOffset() { return title + (bar > 0 ? bar + 8 : 0) + 5; }

        static Header fit(int space, int title, int percent, int action, int counts, boolean exploring) {
            int bar = 0, offset = 0;
            if (title > 0) {
                int room = space - percent - 5 - (exploring ? 0 : action + 14);
                bar = Math.min(64, room - title - 8);
                if (bar < 30) bar = exploring ? 30 : 0;
                int meter = bar > 0 ? bar + 8 : 0;
                title = Math.clamp(room - meter, 0, title);
                offset = title + meter + 5 + percent + 14;
            }
            return new Header(title, bar, offset, title == 0 || offset + action <= space,
                    offset + action + 12 + counts <= space);
        }
    }

    private void header(GuiGraphicsExtractor g, int mx, int my, int color) {
        var font = ui.getFont();
        var action = held ? tr("action." + graph.action().toLowerCase(Locale.ROOT)) : phase(entry);
        var project = graph.project();
        boolean exploring = "EXPLORE".equals(graph.action());
        var caption = project != null && !exploring ? action : tr("network.action", action);
        var totals = tr("network.size", graph.nodes().size(), graph.edges().size());
        String scale = Math.round(zoom * 100) + "%";
        int left = x + 53, end = x + width - 43;
        g.text(font, scale, x + width - font.width(scale) - 3, y - 12, TEXT, false);
        g.fill(x + 2, y - 11, x + 7, y - 6, color);
        g.text(font, tr(held ? "network.held" : "network.live"), x + 11, y - 12, color, false);

        Component title = Component.empty();
        if (project != null) {
            String stage = exploring || "COMPLETE".equals(project.stage()) ? project.stage() : "PAUSED";
            title = tr("project.title", tr("project.kind." + project.kind().toLowerCase(Locale.ROOT)),
                    tr("project.stage." + stage.toLowerCase(Locale.ROOT)));
        }
        var row = Header.fit(end - left, font.width(title), font.width("100%"),
                font.width(caption), font.width(totals), exploring);
        if (project != null) {
            String progress = project.percent() + "%";
            ui.drawFit(g, title, left, y - 12, row.title(), exploring ? TEXT : MUTED);
            if (row.bar() > 0) {
                int bar = left + row.title() + 8;
                int fill = Math.round(row.bar() * project.percent() / 100f);
                g.fill(bar, y - 10, bar + row.bar(), y - 6, 0xFF334B59);
                if (fill > 0) g.fill(bar, y - 10, bar + fill, y - 6, color);
            }
            g.text(font, progress, left + row.percentOffset(), y - 12, color, false);
            if (!dragging && mx >= x && mx < end && my >= y - 17 && my < y) {
                var detail = Component.empty().append(title).append("   " + progress);
                if (project.target() != null && !project.target().isBlank()) {
                    var target = tr("project.site." + project.target().toLowerCase(Locale.ROOT));
                    detail.append("\n").append(tr("project.target", target));
                }
                detail.append("\n").append(tr("project.action", action)).append("\n").append(totals);
                g.setTooltipForNextFrame(font.split(detail, Math.min(250, width - 30)), mx, my);
            }
        }
        if (row.showAction()) ui.drawFit(g, caption, left + row.actionOffset(), y - 12,
                end - left - row.actionOffset(), project != null && exploring ? MUTED : TEXT);
        if (row.showCounts()) g.text(font, totals, end - font.width(totals), y - 12, MUTED, false);
    }

    private void draw(GuiGraphicsExtractor g, int mx, int my) {
        var font = ui.getFont();
        int right = x + width;
        int color = held ? GOLD : MINT;
        if (!editing()) {
            header(g, mx, my, color);
            var active = all ? overview : follow;
            g.fill(active.getX(), active.getBottom() - 2, active.getRight(), active.getBottom(), color);
        }
        g.fill(x, y, right, y + height, 0xFF0A101B);
        g.enableScissor(x, y, right, y + height);
        int step = Math.max(10, (int)Math.round(16 * zoom));
        for (int u = x + Math.floorMod((int)panX, step); u < right; u += step)
            for (int v = y + Math.floorMod((int)panY, step); v < y + height; v += step)
                g.fill(u, v, u + 1, v + 1, 0xFF233047);

        double px = (mx - x - panX) / zoom, py = (my - y - panY) / zoom;
        var area = overviewMap();
        boolean onMap = area != null && area.hit(mx, my);
        String over = !onMap && inside(mx, my) ? layout.hit(px, py) : null;
        Edge wire = !onMap && over == null && inside(mx, my) ? hitWire(px, py) : null;
        String focus = selected == null ? over : selected;
        if (onMap || over != null || wire != null || dragging) g.requestCursor(dragging ? CursorTypes.RESIZE_ALL : CursorTypes.POINTING_HAND);
        g.pose().pushMatrix();
        g.pose().translate((float)(x + panX), (float)(y + panY)).scale((float)zoom);
        // Render the selected curve and its weight last so crossing links never obscure the label.
        for (Edge edge : layout.links) {
            if (edge.equals(wire) || edge.equals(selectedEdge)) continue;
            boolean bright = edge.from().equals(focus) || edge.to().equals(focus);
            drawWire(g, edge, bright, !bright && (focus != null || selectedEdge != null));
        }
        if (selectedEdge != null && !selectedEdge.equals(wire)) drawWire(g, selectedEdge, true, false);
        if (wire != null) drawWire(g, wire, true, false);
        if (connecting) {
            var pos = layout.positions.get(moving);
            drawCurve(g, new Curve(pos.x() + W, pos.y() + H / 2., px, py, 42), GOLD, true);
        }
        for (var item : layout.positions.entrySet()) {
            var p = item.getValue();
            if (panX + (p.x() + W + 5) * zoom < 0 || panX + (p.x() - 5) * zoom > width ||
                    panY + (p.y() + H + 5) * zoom < 0 || panY + (p.y() - 5) * zoom > height) continue;
            String id = item.getKey();
            g.pose().pushMatrix();
            g.pose().translate((float)p.x(), (float)p.y());
            card(g, layout.nodes.get(id), id.equals(focus));
            g.pose().popMatrix();
        }
        g.pose().popMatrix();
        if (area != null) drawMap(g, area);
        g.disableScissor();
        g.outline(x, y, width, height, 0xFF32445B);
        if (!dragging && wire != null) g.setTooltipForNextFrame(weight(wire), mx, my);
        if (!dragging && over != null) {
            Node n = layout.nodes.get(over);
            var tip = Component.empty().append(label(n.id()))
                    .append("    " + signed(n.value()) + "\n" + n.id() + "  =  " + n.formula());
            g.setTooltipForNextFrame(font.split(tip, Math.min(250, width - 30)), mx, my);
        }
    }

    private int tint(Node node) {
        if (node.id().equals("result")) return GOLD;
        if (node.learned()) return 0xFFFFAB76;
        if (action(node.id())) return MINT;
        return node.id().startsWith("jev.") ? LILAC : BLUE;
    }

    static Component label(String id) {
        if (id.equals("result")) return tr("network.output");
        int split = id.indexOf('*');
        if (split > 0) return Component.empty().append(tr("cue." + id.substring(0, split)))
                .append(" × ").append(tr("cue." + id.substring(split + 1)));
        if (action(id)) return tr("action." + id.toLowerCase(Locale.ROOT));
        if (id.startsWith("jev.")) return Component.literal("Jev · ").append(tr("action." + id.substring(4)));
        return tr("cue." + id);
    }

    private static String signed(double v) { return String.format(Locale.ROOT, "%+.3f", v); }

    private Component weight(Edge e) { return tr("network.weight", e.from(), e.to(), signed(e.weight())); }

    private void card(GuiGraphicsExtractor g, Node n, boolean focus) {
        String id = n.id();
        boolean winner = id.equals(layout.winner), result = id.equals("result");
        int accent = tint(n);
        int border = focus ? TEXT : winner || result ? accent : 0xFF43556D;
        g.fill(2, 3, W + 2, H + 3, 0x88000000);
        g.fill(0, 0, W, H, 0xFF172638);
        g.fill(0, 0, W, 15, (accent & 0xFFFFFF) | 0x33000000);
        g.fill(0, 0, 3, 15, accent);
        g.outline(0, 0, W, H, border);
        if (focus) g.outline(-1, -1, W + 2, H + 2, border);
        if (zoom >= .38) {
            String value = signed(n.value());
            var font = ui.getFont();
            var name = label(n.id());
            ui.drawFit(g, name, 7, 4, W - 12, accent);
            if (result && layout.nodes.containsKey(layout.winner)) {
                ui.drawFit(g, label(layout.winner), 7, 19, W - 15, GOLD);
            } else {
                var kind = tr(n.learned() ? "network.product" : action(id) ? "network.score" :
                        id.startsWith("jev.") ? "network.vote" : "network.input");
                ui.drawFit(g, kind, 7, 19, W - font.width(value) - 17, MUTED);
                g.text(font, value, W - font.width(value) - 7, 19, n.value() < 0 ? RED : TEXT, false);
            }
            if (!result) {
                int size = (int)Math.round((W - 10) * Math.min(1, Math.abs(n.value())));
                if (size > 0) g.fill(5, H - 3, 5 + size, H - 2, n.value() < 0 ? RED : accent);
            }
        } else g.fill(4, 5, W - 4, H - 5, accent);
        boolean output = false;
        for (var edge : layout.links) {
            if (edge.from().equals(id)) output = true;
            if (edge.to().equals(id)) port(g, 0, socket(edge), wireColor(edge));
        }
        if (output || editing() && editor.source(id)) port(g, W, H / 2, accent);
    }

    private static void port(GuiGraphicsExtractor g, int px, int py, int color) {
        g.fill(px - 3, py - 3, px + 3, py + 3, 0xFF0A101B);
        g.fill(px - 2, py - 2, px + 2, py + 2, color);
    }

    private int socket(Edge edge) {
        int count = 0, index = 0;
        for (var other : layout.links) if (other.to().equals(edge.to())) {
            if (other.equals(edge)) index = count;
            count++;
        }
        return (index + 1) * H / (count + 1);
    }

    private int wireColor(Edge edge) {
        return edge.weight() < 0 ? RED : tint(layout.nodes.get(edge.from()));
    }

    /** Horizontal tangents at the two sockets, including when the user drags a node behind its input. */
    private record Curve(double x0, double y0, double x1, double y1, double bend) {
        double x(double t) {
            double q = 1 - t;
            return x0 * q*q*q + 3 * (x0 + bend) * q*q*t + 3 * (x1 - bend) * q*t*t + x1 * t*t*t;
        }
        double y(double t) { return y0 + (y1 - y0) * t*t * (3 - 2*t); }
    }

    private Curve curve(Edge edge) {
        Pos a = layout.positions.get(edge.from()), b = layout.positions.get(edge.to());
        double dx = b.x() - a.x() - W;
        return new Curve(a.x() + W, a.y() + H / 2., b.x(), b.y() + socket(edge), Math.clamp(Math.abs(dx) * .5, 22, 130));
    }

    private Edge hitWire(double mx, double my) {
        Edge best = null;
        double radius = 4 / zoom;
        for (Edge edge : layout.links) {
            Curve c = curve(edge);
            if (zoom > .58 && Math.abs(c.x(.5) - mx) <= 16 && Math.abs(c.y(.5) - my) <= 6) return edge;
            double u = c.x0, v = c.y0;
            for (int i = 1; i <= 18; i++) {
                double a = c.x(i / 18.), b = c.y(i / 18.);
                double dx = a - u, dy = b - v;
                double t = Math.clamp(((mx-u)*dx + (my-v)*dy) / Math.max(.001, dx*dx + dy*dy), 0, 1);
                double distance = Math.hypot(mx-u-t*dx, my-v-t*dy);
                if (distance < radius) { best = edge; radius = distance; }
                u = a;
                v = b;
            }
        }
        return best;
    }

    private void drawWire(GuiGraphicsExtractor g, Edge edge, boolean bright, boolean muted) {
        Curve c = curve(edge);
        if (panY + Math.max(c.y0, c.y1) * zoom < 0 || panY + Math.min(c.y0, c.y1) * zoom > height) return;
        int color = muted ? 0xFF344458 : wireColor(edge);
        drawCurve(g, c, color, bright);
        if (!muted && (bright || !all) && zoom > .58 && !edge.to().equals("result") && !layout.nodes.get(edge.to()).learned()) {
            String label = String.format(Locale.ROOT, "%+.2f", edge.weight());
            int mid = (int)Math.round(c.x(.5)), base = (int)Math.round(c.y(.5));
            int half = ui.getFont().width(label) / 2;
            g.fill(mid - half - 3, base - 6, mid + half + 3, base + 6, 0xFF142130);
            g.text(ui.getFont(), label, mid - half, base - 4, color, false);
        }
    }

    private void drawCurve(GuiGraphicsExtractor g, Curve c, int color, boolean bright) {
        float thickness = (float)Math.max(bright ? 2.6 : 1.4, 1 / zoom);
        double u = c.x0, v = c.y0;
        int pieces = zoom < .3 ? 8 : 20;
        for (int i = 1; i <= pieces; i++) {
            double a = c.x((double)i / pieces), b = c.y((double)i / pieces);
            var m = g.pose();
            m.pushMatrix();
            m.translate((float)u, (float)v).rotate((float)Math.atan2(b-v, a-u))
                    .scale((float)Math.hypot(a-u, b-v) + .45f, thickness * .5f);
            g.fill(0, -1, 1, 1, color);
            m.popMatrix();
            u = a;
            v = b;
        }
    }
}
