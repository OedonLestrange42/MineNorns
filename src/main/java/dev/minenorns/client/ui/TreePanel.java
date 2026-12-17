package dev.minenorns.client.ui;

import dev.minenorns.model.Scripts;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

import static dev.minenorns.client.ui.DashboardScreen.*;
import static dev.minenorns.client.ui.TreeDraft.Operation;

/** Preorder tree canvas and inspector. All input uses the same native controls as the other tabs. */
final class TreePanel {
    private final DashboardScreen ui;
    private final NornDraft draft;
    private final TreeDraft tree;
    private final int x, y, h, width, canvas, left, span, pitch, visible;
    private final boolean preview;
    private final List<TreeDraft.Row> rows;

    TreePanel(DashboardScreen ui, NornDraft draft, int x, int y, int width, int height) {
        this.ui = ui;
        this.draft = draft;
        this.tree = draft.tree;
        this.x = x;
        this.y = y;
        this.h = height;
        this.width = width;
        span = Math.min(width / 2, 190);
        canvas = width - span - 8;
        left = x + canvas + 8;
        pitch = Math.clamp((h - 26) / 6, 15, 23);
        visible = (h - 26) / pitch;
        preview = tree.rows.isEmpty();
        rows = preview ? new TreeDraft(Scripts.example(ui.here())).rows : tree.rows;
    }

    void build() {
        if (tree.picking != null) {
            palette();
            return;
        }
        tree.offset = Math.clamp(tree.offset, 0, Math.max(0, rows.size() - visible));
        ui.layer((g, mx, my, delta) -> drawGraph(g));
        for (int i = tree.offset; i < Math.min(rows.size(), tree.offset + visible); i++) node(i);
        if (preview) {
            ui.label(x, y + h - 13, tr("tree.example.name"), GOLD);
            ui.label(left, y + 2, tr("tree.builtin"), MINT);
            explain(tr("tree.intro"), y + 18, h - 63);
            ui.button(left, y + h - 40, span, tr("tree.use"), PRIMARY, () -> example(0));
            ui.button(left, y + h - 18, span, tr("tree.start"), PLAIN, () -> ui.change(() -> {
                tree.replace(List.of(Scripts.create("sequence", 0, ui.here())));
                tree.picking = Operation.CHILD;
            }));
        } else {
            navigation();
            inspector();
        }
    }

    private void example(int index) {
        ui.change(() -> {
            tree.replace(Scripts.example(ui.here()));
            tree.selected = index;
            if (draft.dialogue.isEmpty()) draft.dialogue.add(tr("tree.greeting").getString());
        });
    }

    private void explain(Component text, int top, int height) {
        var lines = ui.getFont().split(text, span);
        ui.layer((g, mx, my, delta) -> {
            for (int i = 0; i < lines.size() && (i + 1) * 10 <= height; i++) {
                g.text(ui.getFont(), lines.get(i), left, top + 10 * i, MUTED, false);
            }
        });
    }

    private int nx(int index) {
        int indent = Math.clamp(canvas / 13, 10, 19);
        return x + 4 + rows.get(index).depth() * indent;
    }

    private int ny(int index) { return y + 3 + (index - tree.offset) * pitch; }

    private void drawGraph(GuiGraphicsExtractor g) {
        int bottom = y + h - 22;
        g.fillGradient(x, y, x + canvas, bottom, 0xFF0B1621, 0xFF142834);
        g.enableScissor(x, y, x + canvas, bottom);
        int[] parents = new int[Scripts.MAX_DEPTH + 1];
        for (int i = 0; i < rows.size(); i++) {
            int depth = rows.get(i).depth();
            parents[depth] = i;
            if (depth == 0) continue;
            int parent = parents[depth - 1];
            int branch = nx(parent) + 5;
            int center = ny(i) + (pitch - 3) / 2;
            int color = !preview && tree.selected == i ? MINT : 0xFF668398;
            g.fill(branch, ny(parent) + pitch - 3, branch + 1, center + 1, color);
            g.fill(branch, center, nx(i), center + 1, color);
        }
        g.disableScissor();
    }

    private static boolean test(String kind) {
        return switch (kind) {
            case "nearby", "rain", "sense", "heard", "player_item", "cooldown", "after", "before" -> true;
            default -> false;
        };
    }

    private static int color(String kind) {
        return Scripts.branch(kind) ? 0xFFC9ADFF : test(kind) ? GOLD : MINT;
    }

    private static int background(String kind) {
        return Scripts.branch(kind) ? 0xFF423459 : test(kind) ? 0xFF564029 : 0xFF1E474A;
    }

    private static Component name(String kind) { return tr("tree.kind." + kind); }

    private void node(int index) {
        var row = rows.get(index);
        String kind = row.kind();
        int px = nx(index), py = ny(index), size = canvas - (px - x) - 4;
        Component label = row.text.isBlank() ? name(kind) : name(kind).copy().append(": " + row.text);
        var button = ui.new Action(px, py, size, pitch - 3, label, background(kind), () -> {
            if (preview) example(index);
            else {
                tree.selected = index;
                ui.redraw();
            }
        }) {
            @Override
            void contents(GuiGraphicsExtractor g) {
                int center = py + getHeight() / 2;
                int tint = color(kind);
                if (!preview && ui.activeNode() == index) g.outline(px - 1, py - 1, size + 2, getHeight() + 2, GOLD);
                if (!preview && tree.selected == index) g.outline(px, py, size, getHeight(), MINT);
                if (Scripts.branch(kind)) {
                    g.fill(px + 7, center - 3, px + 8, center + 1, tint);
                    g.fill(px + 4, center, px + 11, center + 1, tint);
                    g.fill(px + 4, center + 1, px + 5, center + 4, tint);
                    g.fill(px + 10, center + 1, px + 11, center + 4, tint);
                } else {
                    g.text(ui.getFont(), test(kind) ? "?" : ">", px + 5, center - 4, tint, false);
                }
                String value = Scripts.max(kind) > 0 ? row.value : "";
                int space = value.isEmpty() ? 0 : ui.getFont().width(value) + 5;
                if (size - 20 - space < 33) space = 0;
                if (space > 0) g.text(ui.getFont(), value, px + size - space, center - 4, tint, false);
                ui.drawFit(g, getMessage(), px + 15, center - 4, size - 19 - space, TEXT);
            }
        };
        // The game initially centers the pointer over this canvas. Keep the diagram unobstructed.
        ui.widget(button);
    }

    private void navigation() {
        int row = y + h - 18;
        ui.button(x, row, 21, Component.literal("↑"), PLAIN, () -> scroll(-1)).tip("tree.scroll.up").active = tree.offset > 0;
        ui.button(x + 24, row, 21, Component.literal("↓"), PLAIN, () -> scroll(1)).tip("tree.scroll.down")
                .active = tree.offset + visible < rows.size();
        ui.widget(ui.new Action(x + 48, row, canvas - 48, 18, tr("tree.focus"), PLAIN, () -> {
            if (running()) tree.selected = ui.activeNode();
            reveal();
            ui.redraw();
        }) {
            @Override
            void contents(GuiGraphicsExtractor g) {
                Component text = running() ? tr("tree.live", ui.activeNode() + 1)
                        : tr("tree.count", tree.selected + 1, rows.size());
                ui.drawFit(g, text, getX() + 5, getY() + 5, getWidth() - 8, running() ? GOLD : MUTED);
            }
        }).tip("tree.focus");
    }

    private boolean running() {
        return !preview && ui.activeNode() >= 0 && ui.activeNode() < rows.size();
    }

    private void reveal() {
        if (tree.selected < tree.offset || tree.selected >= tree.offset + visible)
            tree.offset = Math.max(0, tree.selected - visible / 2);
    }

    boolean scroll(int direction) {
        if (tree.picking != null || preview || rows.size() <= visible) return false;
        tree.offset = Math.clamp(tree.offset + direction, 0, rows.size() - visible);
        ui.redraw();
        return true;
    }

    private void inspector() {
        var row = tree.current();
        String kind = row.kind();
        var type = ui.button(left, y, span, tr("tree.type", name(kind)), background(kind), () -> pick(Operation.TYPE));
        int controls = y + h - 60;
        int cursorY = y + 21;
        if (row.position != null) {
            var pos = row.position;
            ui.label(left, y + 25, Component.literal("X / Y / Z"), MUTED);
            ui.button(left + span - 45, y + 20, 45, tr("here"), PLAIN, () -> ui.change(() -> pos.set(ui.here())))
                    .tip("here.help");
            int col = (span + 3) / 3;
            ui.input(left, y + 39, col - 3, Component.literal("X"), pos.x, 11, s -> pos.x = s);
            ui.input(left + col, y + 39, col - 3, Component.literal("Y"), pos.y, 11, s -> pos.y = s);
            ui.input(left + 2 * col, y + 39, col - 3, Component.literal("Z"), pos.z, 11, s -> pos.z = s);
            cursorY = y + 59;
        } else if (Scripts.max(kind) > 0) {
            Component title = tr("tree.value." + kind, Scripts.min(kind), Scripts.max(kind));
            ui.label(left, y + 23, title, MUTED);
            ui.input(left, y + 35, span, title, row.value, 5, s -> row.value = s);
            cursorY = y + 59;
        }
        if (Scripts.hasText(kind)) {
            Component textTitle = tr("tree.text." + kind);
            ui.label(left, cursorY + 3, textTitle, MUTED);
            ui.input(left, cursorY + 15, span, textTitle, row.text, 120, s -> row.text = s);
            cursorY += 39;
        }
        int textTop = cursorY + 3;
        Component help = tr("tree.help." + kind);
        int space = controls - textTop - 1;
        if (ui.getFont().split(help, span).size() * 10 <= space) {
            explain(help, textTop, space);
            type.tip("tree.change");
        } else {
            type.setTooltip(Tooltip.create(tr("tree.change").copy().append("\n").append(help)));
        }

        int half = (span - 3) / 2;
        ui.button(left, controls, half, tr("tree.child"), PRIMARY, () -> pick(Operation.CHILD))
                .tip("tree.child.help").active = tree.canInsert(Operation.CHILD);
        ui.button(left + half + 3, controls, half, tr("tree.next"), PRIMARY, () -> pick(Operation.NEXT))
                .tip("tree.next.help").active = tree.canInsert(Operation.NEXT);
        moveButton(-1, left, controls + 21);
        moveButton(1, left + 27, controls + 21);
        ui.button(left + 54, controls + 21, span - 54, tr("tree.remove"), DANGER, () -> {
            Runnable remove = () -> ui.change(() -> {
                tree.remove();
                reveal();
            });
            if (tree.hasChildren()) ui.confirm("tree.remove", remove);
            else remove.run();
        }).tip("tree.remove.help").active = tree.selected != 0;
        ui.button(left, controls + 42, half, tr("tree.example"), PLAIN,
                () -> ui.confirm("tree.example", () -> example(0))).tip("tree.example.help");
        ui.button(left + half + 3, controls + 42, half, tr("tree.reset"), PLAIN,
                () -> ui.confirm("tree.reset", () -> ui.change(() -> tree.replace(List.of())))).tip("tree.reset.help");
    }

    private void moveButton(int direction, int px, int py) {
        ui.button(px, py, 24, Component.literal(direction < 0 ? "↑" : "↓"), PLAIN, () -> ui.change(() -> {
            tree.move(direction);
            reveal();
        })).tip(direction < 0 ? "tree.up" : "tree.down").active = tree.sibling(direction) >= 0;
    }

    private void pick(Operation op) {
        tree.picking = op;
        ui.redraw();
    }

    private void palette() {
        ui.label(x, y + 5, tr("tree.pick." + tree.picking.name().toLowerCase(Locale.ROOT)), MINT);
        ui.button(x + width - 66, y, 66, tr("cancel"), PLAIN, ui::onClose);
        int card = width >= 384 && h >= 166 ? 32 : 18;
        int cols = 5;
        int lines = (Scripts.KINDS.size() + cols - 1) / cols;
        int col = (width + 4) / cols, row = (h - 24 - card) / Math.max(1, lines - 1);
        if (row < card + 2) {
            card = 18;
            row = (h - 24 - card) / Math.max(1, lines - 1);
        }
        int cardHeight = card;
        for (int i = 0; i < Scripts.KINDS.size(); i++) {
            String kind = Scripts.KINDS.get(i);
            String glyph = Scripts.branch(kind) ? "+ " : test(kind) ? "? " : "> ";
            var option = ui.new Action(x + (i % cols) * col, y + 24 + (i / cols) * row, col - 4, cardHeight,
                    Component.literal(glyph).append(name(kind)), background(kind), () -> {
                        if (tree.picking == Operation.TYPE && kind.equals(tree.current().kind())) {
                            ui.onClose();
                            return;
                        }
                        ui.change(() -> {
                            tree.choose(kind, ui.here());
                            reveal();
                        });
                    }) {
                @Override
                void contents(GuiGraphicsExtractor g) {
                    if (cardHeight == 18) {
                        super.contents(g);
                        return;
                    }
                    ui.drawFit(g, getMessage(), getX() + 6, getY() + 5, getWidth() - 10, active ? color(kind) : MUTED);
                    ui.drawFit(g, tr("tree.short." + kind), getX() + 6, getY() + 18, getWidth() - 10,
                            active ? TEXT : 0xFF718890);
                }
            };
            ui.widget(option).tip("tree.help." + kind).active = tree.accepts(kind);
        }
    }

    Component status() {
        if (preview) return tr("tree.preview");
        if (tree.picking != null) {
            if (tree.picking == Operation.TYPE && (tree.selected == 0 || tree.hasChildren())) return tr("tree.onlyBranch");
            return tr("tree.legend");
        }
        if (Scripts.branch(tree.current().kind()) && !tree.hasChildren()) return tr("tree.empty");
        if (running()) return tr("tree.running", ui.activeNode() + 1, name(rows.get(ui.activeNode()).kind()));
        if (rows.size() == Scripts.MAX_NODES) return tr("tree.full");
        return tr("tree.legend");
    }
}
