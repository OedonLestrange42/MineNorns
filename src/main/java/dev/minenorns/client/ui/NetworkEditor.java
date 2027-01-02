package dev.minenorns.client.ui;

import dev.minenorns.agent.NetworkRules;
import dev.minenorns.agent.NetworkRules.Invalid;
import dev.minenorns.agent.SemanticNetwork.Wire;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Entry;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkView.Edge;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import static dev.minenorns.client.ui.DashboardScreen.*;
import static dev.minenorns.client.ui.NetworkPanel.label;

/** Inspector for an editable all-nodes canvas. Apply stages a change. Save commits one atomic patch. */
final class NetworkEditor {
    private static final List<String> CUES = NetworkRules.cues();
    private static final List<String> FACTORS = CUES.stream().filter(id -> !id.equals("one")).toList();
    // Keep rows stable when toggling nodes. Put the common activities on the first page.
    private static final List<String> POOL = NetworkRules.actions().stream().sorted(
            java.util.Comparator.comparingInt(id -> switch (id) {
                case "ATTACK" -> 0;
                case "WORK" -> 1;
                case "EAT" -> 2;
                case "EXPLORE" -> 3;
                case "REST" -> 4;
                case "IDLE" -> 6;
                default -> 5;
            })).toList();
    private final DashboardScreen ui;
    private final NetworkPanel panel;
    final NetworkDraft draft;
    private String from, to, weight, product, a = "rain", b = "exposed";
    private boolean formula, pending, pickSecond, pool;
    private int x, y, width, height, pitch, page, lastPage;
    private Picker picker;

    private record Picker(List<String> ids, Function<String, Component> label, Consumer<String> choose) {}

    NetworkEditor(DashboardScreen ui, NetworkPanel panel, NetworkView view, String node, Edge edge) {
        this.ui = ui;
        this.panel = panel;
        draft = new NetworkDraft(view);
        var initial = draft.wires().stream().filter(w -> w.to().name().equals(view.action()) && !w.source().startsWith("jev."))
                .findFirst().orElse(draft.wires().getFirst());
        choose(initial);
        if (node != null || edge != null) select(node, edge, null, false);
    }

    boolean dirty() { return pending || !draft.changes().isEmpty(); }
    boolean pooling() { return pool; }
    String target() { return to; }

    boolean source(String id) {
        return id != null && (CUES.contains(id) || id.startsWith("jev.") || id.contains("*"));
    }

    private void choose(Wire w) {
        link(w.source(), w.to().name());
    }

    private void chooseAction(String id) {
        var inputs = draft.wires().stream().filter(w -> w.to().name().equals(id)).toList();
        choose(inputs.stream().filter(w -> !w.source().startsWith("jev.")).findFirst().orElse(inputs.getFirst()));
    }

    private void link(String source, String target) {
        from = source;
        to = source.startsWith("jev.") ? source.substring(4).toUpperCase(Locale.ROOT) : target;
        var old = draft.find(from, to);
        weight = old == null ? "0.4" : String.format(Locale.ROOT, "%.3f", old.weight());
        product = null;
        formula = pending = false;
    }

    private void formula(String id) {
        product = id;
        formula = true;
        pending = pickSecond = false;
        if (id == null) {
            a = FACTORS.contains(from) ? from : "rain";
            b = a.equals("exposed") ? "rain" : "exposed";
            weight = "0.4";
        } else {
            var parts = id.split("[*]");
            a = parts[0];
            b = parts[1];
            from = id;
            to = draft.wires().stream().filter(w -> w.source().equals(id)).findFirst().orElseThrow().to().name();
        }
    }

    void focus(boolean center) {
        if (pool) panel.focusAction(to, center);
        else panel.focus(formula ? product == null ? a : product : from, to, center);
    }

    private void refresh(boolean center) {
        picker = null;
        pool = false;
        ui.redraw();
        focus(center);
    }

    void select(String id, Edge edge, String end) { select(id, edge, end, true); }

    private void select(String id, Edge edge, String end, boolean redraw) {
        if (edge != null && NetworkRules.editable(edge)) link(edge.from(), edge.to());
        else if (edge != null && edge.to().contains("*")) formula(edge.to());
        else if (end != null && source(id) && draft.hasAction(end)) {
            if (id.startsWith("jev.") && !id.substring(4).equalsIgnoreCase(end)) {
                ui.message(Component.translatable("minenorns.msg.network.vote"));
                return;
            }
            link(id, end);
            pending = draft.find(from, to) == null;
        } else if (id != null && id.contains("*")) formula(id);
        else if (formula && id != null && FACTORS.contains(id)) {
            if (pickSecond) b = id;
            else a = id;
            pickSecond = !pickSecond;
            pending = true;
        } else if (source(id)) link(id, to);
        else if (id != null && draft.hasAction(id)) {
            if (pool) chooseAction(id);
            else if (formula && product == null) to = id;
            else if (from.startsWith("jev.") || !redraw) chooseAction(id);
            else link(from, id);
        } else {
            if (redraw) ui.message(Component.translatable("minenorns.msg.network.fixed"));
            return;
        }
        if (redraw) refresh(false);
    }

    Component status() {
        if (pool) return tr("net.pool.help");
        if (picker != null) return tr("net.pick");
        if (formula) return tr("net.expression", label(a), label(b), product == null ? label(to) : tr("net.allLinks"));
        return tr("net.status", label(from), label(to), weight);
    }

    Component details() {
        if (pool || picker != null) return null;
        if (formula) return Component.literal(a + "*" + b + " → " + (product == null ? to :
                String.join(", ", draft.wires().stream().filter(w -> w.source().equals(product))
                        .map(w -> w.to().name()).toList())));
        return Component.literal(from + " → " + to + "    " + weight);
    }

    private double readWeight() {
        double value;
        try { value = Double.parseDouble(weight.strip()); }
        catch (NumberFormatException error) { throw new Invalid("weight"); }
        if (!Double.isFinite(value) || Math.abs(value) > 2) throw new Invalid("weight");
        return Math.round(value * 1000.) / 1000.;
    }

    private void adjust(double delta) {
        try {
            weight = String.format(Locale.ROOT, "%.3f", Math.clamp(readWeight() + delta, -2, 2));
            pending = true;
            ui.redraw();
        } catch (Invalid error) { ui.message(Component.translatable(error.getMessage())); }
    }

    private boolean stage(boolean remove) {
        try {
            if (formula) {
                String next = remove ? null : NetworkRules.product(a, b);
                if (product != null) draft.replace(product, next);
                else {
                    if (draft.products().contains(next)) throw new Invalid("duplicate");
                    draft.connect(next, to, readWeight());
                }
                if (!remove) formula(next);
                else choose(draft.wires().getFirst());
            } else {
                draft.connect(from, to, remove ? null : readWeight());
                if (from.contains("*") && !draft.products().contains(from)) choose(draft.wires().getFirst());
                else link(from, to);
            }
            pending = false;
            refresh(true);
            return true;
        } catch (Invalid error) {
            ui.message(Component.translatable(error.getMessage()));
            return false;
        }
    }

    void save(Entry entry) {
        if (pending && !stage(false)) return;
        if (draft.changes().isEmpty()) {
            ui.message(tr("net.empty"));
            return;
        }
        ui.send(Edit.network(entry.revision(), draft.edit(entry.norn().id())));
    }

    void history(boolean forward) {
        var before = draft.actions();
        if (forward) draft.redo();
        else draft.undo();
        var restored = draft.actions().stream().filter(id -> !before.contains(id)).findFirst();
        if (restored.isPresent()) chooseAction(restored.get());
        else if (!draft.hasAction(to) || from.contains("*") && !draft.products().contains(from))
            choose(draft.wires().getFirst());
        else if (formula && product != null && draft.products().contains(product)) formula(product);
        else link(from, to);
        if (pool) {
            ui.redraw();
            focus(true);
        } else refresh(restored.isPresent());
    }

    private void step(int row, List<String> values, String id, Consumer<String> choose, String tip) {
        int top = y + pitch * row;
        int index = values.indexOf(id);
        ui.button(x, top, 17, Component.literal("<"), PLAIN,
                () -> choose.accept(values.get(Math.floorMod(index - 1, values.size()))));
        var button = ui.button(x + 19, top, width - 38, label(id), SELECTED, () -> {
            picker = new Picker(values, NetworkPanel::label, choose);
            page = 0;
            ui.redraw();
        });
        button.setTooltip(Tooltip.create(Component.literal(id + "\n").append(tr(tip))));
        ui.button(x + width - 17, top, 17, Component.literal(">"), PLAIN,
                () -> choose.accept(values.get((index + 1) % values.size())));
    }

    boolean closePicker() {
        if (pool) {
            refresh(false);
            return true;
        }
        if (picker == null) return false;
        picker = null;
        ui.redraw();
        return true;
    }

    boolean scroll(double mx, double my, double direction) {
        if ((!pool && picker == null) || mx < x || mx >= x + width || my < y || my >= y + height) return false;
        turn(direction < 0 ? 1 : -1);
        return true;
    }

    private void turn(int step) {
        int next = Math.clamp(page + step, 0, lastPage);
        if (page != next) {
            page = next;
            ui.redraw();
        }
    }

    private void pager() {
        int bottom = y + height - 21;
        ui.button(x, bottom, 18, Component.literal("<"), PLAIN, () -> turn(-1)).tip("prev").active = page > 0;
        ui.button(x + 20, bottom, width - 40, tr("back"), PLAIN, this::closePicker);
        ui.button(x + width - 18, bottom, 18, Component.literal(">"), PLAIN, () -> turn(1)).tip("next").active = page < lastPage;
    }

    private void choices() {
        var choices = picker;
        int rows = Math.max(1, (height - 26) / 20);
        lastPage = (choices.ids.size() - 1) / rows;
        page = Math.min(page, lastPage);
        for (int i = 0; i < rows && page * rows + i < choices.ids.size(); i++) {
            String id = choices.ids.get(page * rows + i);
            ui.button(x, y + i * 20, width, choices.label.apply(id), PLAIN, () -> choices.choose.accept(id))
                    .setTooltip(Tooltip.create(Component.literal(id)));
        }
        pager();
    }

    void togglePool() {
        if (pool) { closePicker(); return; }
        if (pending && !stage(false)) return;
        picker = null;
        pool = true;
        page = 0;
        ui.redraw();
        focus(true);
    }

    private void toggleAction(String id) {
        try {
            if (draft.hasAction(id)) {
                draft.removeAction(id);
                // Removing all of an action's inputs can also remove a private product.
                if (to.equals(id) || from.contains("*") && !draft.products().contains(from))
                    choose(draft.wires().getFirst());
            } else {
                draft.addAction(id);
                chooseAction(id);
            }
            ui.redraw();
            focus(true);
        } catch (Invalid error) { ui.message(Component.translatable(error.getMessage())); }
    }

    private void behaviors() {
        int rows = Math.max(1, (height - 42) / 20);
        lastPage = (POOL.size() - 1) / rows;
        page = Math.min(page, lastPage);
        ui.label(x + 3, y + 3, tr("net.present", draft.actions().size(), POOL.size()), MINT);
        if (lastPage > 0) ui.label(x + width - 26, y + 3, Component.literal((page + 1) + "/" + (lastPage + 1)), MUTED);
        int control = 41;
        for (int i = 0; i < rows && page * rows + i < POOL.size(); i++) {
            String id = POOL.get(page * rows + i);
            boolean fixed = id.equals("IDLE"), present = draft.hasAction(id);
            int row = y + 16 + i * 20;
            var name = ui.button(x, row, width - control - 2, label(id), id.equals(to) ? SELECTED : PLAIN, () -> {
                if (present) {
                    chooseAction(id);
                    refresh(false);
                    panel.focusAction(id, true);
                } else toggleAction(id);
            });
            var hint = tr("net.behavior." + id.toLowerCase(Locale.ROOT));
            name.setTooltip(Tooltip.create(Component.empty().append(label(id)).append("\n").append(hint)
                    .append("\n").append(tr(present ? "net.inspect" : "net.install.help"))));
            var button = ui.button(x + width - control, row, control,
                    tr(fixed ? "net.locked" : present ? "net.uninstall" : "net.install"),
                    present ? DANGER : PRIMARY, () -> toggleAction(id));
            button.active = !fixed;
            button.setTooltip(Tooltip.create(fixed ? hint : tr(present ? "net.uninstall.help" : "net.install.help")));
        }
        pager();
    }

    private void listLinks() {
        var wires = draft.wires();
        var ids = wires.stream().map(w -> w.source() + " → " + w.to()).toList();
        picker = new Picker(ids, id -> {
            Wire w = wires.get(ids.indexOf(id));
            return Component.empty().append(label(w.source())).append(" → ").append(label(w.to().name()));
        }, id -> {
            choose(wires.get(ids.indexOf(id)));
            refresh(true);
        });
        page = 0;
        ui.redraw();
    }

    void build(int left, int top, int span, int height) {
        x = left + 3;
        y = top + 2;
        width = span - 6;
        this.height = height;
        pitch = Math.clamp((height - 21) / 6, 21, 34);
        ui.layer((g, mx, my, delta) -> {
            g.fill(left, top, left + span, top + height, 0xFF142332);
            g.outline(left, top, span, height, 0xFF32445B);
        });
        if (pool) { behaviors(); return; }
        if (picker != null) { choices(); return; }
        int half = (width - 3) / 2;
        ui.button(x, y, half, tr("net.link"), formula ? PLAIN : SELECTED, () -> {
            link(product == null ? from : product, to);
            refresh(true);
        }).tip("net.link.help");
        ui.button(x + half + 3, y, width - half - 3, tr("net.formula"), formula ? SELECTED : PLAIN, () -> {
            formula(from.contains("*") ? from : null);
            refresh(true);
        }).tip("net.formula.help");
        if (pitch >= 30) ui.label(x, y + pitch - 10, tr(formula ? "net.factor" : "net.input"), MUTED);
        boolean existing = formula && product != null;
        if (formula) {
            step(1, FACTORS, a, value -> { a = value; pending = true; refresh(false); }, "net.factor");
            if (pitch >= 30) ui.label(x, y + pitch * 2 - 10, tr("net.times"), MUTED);
            step(2, FACTORS, b, value -> { b = value; pending = true; refresh(false); }, "net.times");
        } else {
            var sources = new ArrayList<>(CUES);
            sources.addAll(draft.products());
            for (String act : draft.actions()) sources.add("jev." + act.toLowerCase(Locale.ROOT));
            step(1, sources, from, value -> { link(value, to); refresh(true); }, "net.input");
            ui.label(x, y + pitch * 2 + 5, tr("net.output"), MUTED);
        }
        if (existing) {
            ui.label(x, y + pitch * 3 + 5, tr("net.allLinks"), GOLD);
            ui.button(x, y + 4 * pitch, width, tr("net.outputs"), PLAIN, () -> {
                link(product, to);
                refresh(true);
            });
        } else {
            if (formula && pitch >= 30) ui.label(x, y + pitch * 3 - 10, tr("net.output"), MUTED);
            if (!formula && from.startsWith("jev.")) ui.label(x, y + pitch * 3 + 5, label(to), MINT);
            else step(3, draft.actions(), to, value -> {
                if (formula) to = value;
                else link(from, value);
                refresh(true);
            }, "net.output");
            int row = y + pitch * 4;
            if (pitch >= 30) ui.label(x, row - 10, tr("net.weight"), MUTED);
            ui.button(x, row, 18, Component.literal("−"), PLAIN, () -> adjust(-.05));
            ui.fieldBox(x + 20, row, width - 40, tr("net.weight"), weight, 12,
                    value -> { weight = value; pending = true; }).setTooltip(Tooltip.create(tr("net.weight")));
            ui.button(x + width - 18, row, 18, Component.literal("+"), PLAIN, () -> adjust(.05));
        }

        boolean exists = existing || !formula && draft.find(from, to) != null;
        int apply = y + 5 * pitch;
        ui.button(x, apply, half, tr(exists ? "net.apply" : "net.add"), PRIMARY, () -> stage(false)).tip("net.apply.help");
        ui.button(x + half + 3, apply, width - half - 3, tr("delete"), DANGER, () -> stage(true)).active = exists;
        if (formula) ui.button(x, y + 6 * pitch, width, tr("net.new"), PLAIN, () -> { formula(null); refresh(false); });
        else ui.button(x, y + 6 * pitch, width, tr("net.list", draft.wires().size()), PLAIN, this::listLinks);

        int offset = y + 6 * pitch + 26;
        var lines = ui.getFont().split(tr(formula ? "net.formula.help" : "net.link.help"), width - 6);
        if (offset + lines.size() * 11 <= top + height) ui.layer((g, mx, my, delta) -> {
            for (int i = 0; i < lines.size(); i++) g.text(ui.getFont(), lines.get(i), x + 3, offset + 11 * i, MUTED, false);
        });
    }
}
