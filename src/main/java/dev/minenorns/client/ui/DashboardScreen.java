package dev.minenorns.client.ui;

import dev.minenorns.client.render.NornRendering;
import dev.minenorns.client.ui.NornDraft.Tab;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Rules;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** In-world roster and editor. The server sends a fresh snapshot after each accepted edit. */
public final class DashboardScreen extends Screen {
    private static final List<String> SKINS = List.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");
    static final int TEXT = 0xFFF2F8F6, MUTED = 0xFFACC4CF, MINT = 0xFF74E5BC, GOLD = 0xFFFFCD85, RED = 0xFFFFA19A;
    static final int PLAIN = 0xFF263B4B, SELECTED = 0xFF19564F, PRIMARY = 0xFF16675B, DANGER = 0xFF64383E;
    private static final int CONTROL = 18;

    private final List<Entry> entries;
    private final Consumer<Edit> submit;
    private Entry selected;
    private NornDraft draft; // null on roster
    private Tab tab = Tab.PROFILE;
    private TreePanel treePanel;
    private Component notice;
    private boolean dirty, submitting;
    private Runnable confirmation;
    private String prompt;
    private int page, lastPage;
    private int x, top, w, h, y, bodyHeight;

    public DashboardScreen(List<Entry> entries, UUID selectedId, String message, Consumer<Edit> submit) {
        super(Component.literal("MineNorns"));
        this.entries = List.copyOf(entries);
        this.submit = submit;
        selected = entries.stream().filter(e -> e.norn().id().equals(selectedId)).findFirst().orElse(null);
        if (selected != null) draft = new NornDraft(selected.norn());
        else if (entries.isEmpty()) draft = newDraft();
        if (message != null && !message.isBlank()) {
            notice = message.startsWith("minenorns.") ? Component.translatable(message) : Component.literal(message);
        }
    }

    static Component tr(String key, Object... args) {
        return Component.translatable("minenorns.ui." + key, args);
    }

    private static Point at(BlockPos pos) {
        return new Point(pos.getX(), pos.getY(), pos.getZ());
    }

    Point here() {
        return at(minecraft.player.blockPosition());
    }

    private NornDraft newDraft() {
        BlockPos ahead = minecraft.player.blockPosition().relative(minecraft.player.getDirection(), 2);
        var level = minecraft.player.level();
        Point home = level.getBlockState(ahead.below()).isFaceSturdy(level, ahead.below(), Direction.UP)
                && level.isEmptyBlock(ahead) && level.isEmptyBlock(ahead.above()) ? at(ahead) : here();
        return new NornDraft(new Norn(UUID.randomUUID(), tr("default.name", entries.size() + 1).getString(),
                "steve", tr("default.gender").getString(), home, true, 12, List.of(), List.of(), true,
                new Excursion(false, 12000, 8, false, home, 200)));
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean isInGameUi() { return true; }

    @Override
    protected void init() {
        // All positions use scaled GUI pixels. A 320x240 screen still has 118 pixels for the form.
        w = Math.clamp(width - 30, 290, 456);
        h = Math.clamp(height - 10, 230, 298);
        x = (width - w) / 2;
        top = (height - h) / 2;
        y = top + 58;
        bodyHeight = h - 112;
        treePanel = null;
        lastPage = 0;
        if (confirmation != null) {
            confirmPanel();
            return;
        }

        int right = x + w;
        if (draft == null) {
            button(right - 159, top + 6, 69, tr("reload"), PLAIN, () -> send(new Edit("refresh", null, 0)));
        } else {
            button(right - 159, top + 6, 69, tr("roster"), PLAIN, () -> leave(() -> edit(null, null)));
        }
        button(right - 86, top + 6, 61, tr("new"), PRIMARY, () -> leave(() -> edit(null, newDraft())));
        button(right - 21, top + 6, 21, Component.literal("×"), PLAIN, this::onClose).tip("close");
        if (draft == null) {
            roster();
            return;
        }
        int tabWidth = (w + 3) / Tab.values().length;
        for (Tab target : Tab.values()) {
            int left = x + target.ordinal() * tabWidth;
            button(left, top + 31, target == Tab.TREE ? right - left : tabWidth - 3,
                    tr("tab." + target.name().toLowerCase(Locale.ROOT)), target == tab ? SELECTED : PLAIN, () -> {
                        tab = target;
                        draft.tree.picking = null;
                        page = 0;
                        notice = null;
                        rebuildWidgets();
                    });
        }
        switch (tab) {
            case PROFILE -> profile();
            case ROUTE -> route();
            case DIALOGUE -> dialogue();
            case EVENT -> event();
            case TREE -> {
                treePanel = new TreePanel(this, draft, x, y, w, bodyHeight);
                treePanel.build();
            }
        }

        int actions = top + h - 27;
        if (selected != null) {
            button(x, actions, 62, tr("delete"), DANGER,
                    () -> confirm("delete", () -> send(new Edit("delete", selected.norn(), selected.revision()))));
            button(right - 179, actions, 99, tr("move"), PLAIN, () -> save(true))
                    .tip("move.help").active = draft.alive;
        }
        button(right - 76, actions, 76, tr(selected == null ? "create" : "save"), PRIMARY,
                () -> save(false)).tip("save.help");
    }

    private void roster() {
        label(x, top + 35, tr("count", entries.size()), MINT);
        int rows = (h - 100) / 28;
        int start = pages(entries.size(), rows, top + h - 27);
        for (int i = start; i < Math.min(entries.size(), start + rows); i++) {
            Entry entry = entries.get(i);
            int row = top + 49 + (i - start) * 28;
            addRenderableWidget(new Action(x, row, w, 25, Component.literal(entry.norn().name()), PLAIN,
                    () -> edit(entry, new NornDraft(entry.norn()))) {
                @Override
                void contents(GuiGraphicsExtractor g) {
                    PlayerFaceExtractor.extractRenderState(g, NornRendering.forSkin(entry.norn().skin()), x + 5, row + 4, 16);
                    drawFit(g, getMessage(), x + 27, row + 8, w - 207, TEXT);
                    drawFit(g, phase(entry), x + w - 174, row + 8, 74, entry.norn().alive() ? MINT : RED);
                    drawFit(g, position(entry), x + w - 96, row + 8, 79, MUTED);
                    g.text(font, ">", x + w - 12, row + 8, MINT, false);
                }
            }).setTooltip(Tooltip.create(Component.literal(entry.norn().name() + "  " + position(entry).getString())));
        }
        if (entries.isEmpty()) label(x, y + 8, tr("empty"), MUTED);
        button(x, top + h - 27, 76, tr("close"), PLAIN, this::onClose);
    }

    private void profile() {
        int preview = Math.min(w / 4, bodyHeight * 2 / 3);
        int left = x + preview + 9, span = w - preview - 9;
        int row = (bodyHeight - CONTROL) / 3;
        addRenderableOnly((g, mx, my, delta) -> {
            g.fillGradient(x, y, x + preview, y + bodyHeight, 0xFF244052, 0xFF152733);
            g.fill(x + 9, y + bodyHeight - 6, x + preview - 9, y + bodyHeight - 5, 0xFF4D7A82);
        });
        var model = new PlayerSkinWidget(preview, bodyHeight - 10, minecraft.getEntityModels(),
                () -> NornRendering.forSkin(draft.skin.strip()));
        model.setPosition(x, y + 4);
        model.setTooltip(Tooltip.create(tr("preview")));
        addRenderableWidget(model);

        int half = (span - 5) / 2;
        field(left, y, half, "name", draft.name, 40, s -> draft.name = s);
        field(left + half + 5, y, span - half - 5, "gender", draft.gender, 24, s -> draft.gender = s);
        label(left, y + row, tr("skin"), MUTED);
        int sy = y + row + 11;
        button(left, sy, 20, Component.literal("<"), PLAIN, () -> cycle(-1)).tip("skin.prev");
        input(left + 23, sy, span - 46, tr("skin"), draft.skin, 128, s -> draft.skin = s)
                .setTooltip(Tooltip.create(tr("skin.help")));
        button(x + w - 20, sy, 20, Component.literal(">"), PLAIN, () -> cycle(1)).tip("skin.next");
        label(left, y + row * 2, tr("home"), MUTED);
        coordinates(left, y + row * 2 + 11, span, draft.home);
        mode(left, y + row * 3, half);
        button(left + half + 5, y + row * 3, span - half - 5, tr(draft.alive ? "alive" : "dead"),
                draft.alive ? SELECTED : DANGER, () -> change(() -> draft.alive = !draft.alive)).tip("life.help");
    }

    private void cycle(int direction) {
        int index = SKINS.indexOf(draft.skin);
        change(() -> draft.skin = SKINS.get(index < 0 ? 0 : Math.floorMod(index + direction, SKINS.size())));
    }

    private void mode(int left, int row, int size) {
        button(left, row, size, tr(draft.determined ? "determined" : "free"), draft.determined ? SELECTED : PLAIN,
                () -> change(() -> draft.determined = !draft.determined)).tip("mode.help");
    }

    private int routeRows() { return (bodyHeight - 58) / 22; }

    private void route() {
        int right = x + w, rows = routeRows();
        mode(x, y, 88);
        label(x + 96, y + 5, tr("tolerance"), MUTED);
        input(x + 162, y, 38, tr("tolerance"), draft.tolerance, 3, s -> draft.tolerance = s)
                .setTooltip(Tooltip.create(tr("tolerance.help")));
        button(right - 78, y, 78, tr("add.stop"), PRIMARY, () -> change(() -> {
            page = draft.route.size() / rows;
            draft.addStop(here());
        })).active = draft.route.size() < 32;

        int start = pages(draft.route.size(), rows, y + bodyHeight - CONTROL);
        label(x, y + 26, tr("tick"), MUTED);
        label(x + 55, y + 26, tr("stop.xyz"), MUTED);
        if (draft.route.isEmpty()) label(x, y + 46, tr("route.empty"), MUTED);
        for (int i = start; i < Math.min(start + rows, draft.route.size()); i++) {
            var stop = draft.route.get(i);
            int row = y + 38 + (i - start) * 22;
            input(x, row, 51, tr("tick"), stop.tick, 5, s -> stop.tick = s)
                    .setTooltip(Tooltip.create(tr("tick.help")));
            coordinates(x + 55, row, w - 79, stop.position);
            button(right - 20, row, 20, Component.literal("×"), DANGER,
                    () -> change(() -> draft.route.remove(stop))).tip("remove.stop");
        }
        label(x, y + bodyHeight - 13, tr("day"), MUTED);
    }

    private int lineRows() { return (bodyHeight - 43) / 22; }

    private void dialogue() {
        int right = x + w, rows = lineRows();
        label(x, y + 5, tr("lines", draft.dialogue.size()), MINT);
        input(x + 70, y, w - 156, tr("backstory"), draft.backstory, 200, s -> draft.backstory = s)
                .setTooltip(Tooltip.create(tr("backstory.help")));
        button(right - 78, y, 78, tr("add.line"), PRIMARY, () -> change(() -> {
            page = draft.dialogue.size() / rows;
            draft.dialogue.add("");
        })).active = draft.dialogue.size() < 16;
        int start = pages(draft.dialogue.size(), rows, y + bodyHeight - CONTROL);
        if (draft.dialogue.isEmpty()) label(x, y + 33, tr("dialogue.empty"), MUTED);
        for (int i = start; i < Math.min(start + rows, draft.dialogue.size()); i++) {
            int index = i, row = y + 25 + (i - start) * 22;
            label(x, row + 5, Component.literal(Integer.toString(i + 1)), MUTED);
            input(x + 15, row, w - 63, tr("line", i + 1), draft.dialogue.get(i), 200,
                    s -> draft.dialogue.set(index, s));
            button(right - 44, row, 20, Component.literal("↑"), PLAIN, () -> change(() -> {
                java.util.Collections.swap(draft.dialogue, index, index - 1);
                page = (index - 1) / rows;
            })).tip("line.up").active = i > 0;
            button(right - 20, row, 20, Component.literal("×"), DANGER,
                    () -> change(() -> draft.dialogue.remove(index))).tip("remove.line");
        }
        label(x, y + bodyHeight - 13, tr("talk"), MUTED);
    }

    private void event() {
        int col = (w + 5) / 3, row = (bodyHeight - 11) / 3;
        mode(x, y, col - 5);
        button(x + col, y, col - 5, tr(draft.enabled ? "enabled" : "disabled"), draft.enabled ? SELECTED : PLAIN,
                () -> change(() -> draft.enabled = !draft.enabled)).tip("event.help");
        button(x + col * 2, y, col - 5, tr(draft.rain ? "rain" : "any"), draft.rain ? SELECTED : PLAIN,
                () -> change(() -> draft.rain = !draft.rain)).tip("rain.help");
        field(x, y + row - 8, col - 5, "after", draft.tick, 5, s -> draft.tick = s)
                .setTooltip(Tooltip.create(tr("tick.help")));
        field(x + col, y + row - 8, col - 5, "radius", draft.radius, 3, s -> draft.radius = s)
                .setTooltip(Tooltip.create(tr("radius.help")));
        field(x + 2 * col, y + row - 8, col - 5, "stay", draft.stay, 5, s -> draft.stay = s)
                .setTooltip(Tooltip.create(tr("stay.help")));
        label(x, y + 2 * row - 7, tr("destination"), MUTED);
        coordinates(x, y + 2 * row + 4, w, draft.destination);
        label(x, y + bodyHeight - 10, tr("event.summary"), MUTED);
    }

    private void coordinates(int left, int row, int span, NornDraft.Coordinates position) {
        int col = (span - 45) / 3;
        input(left, row, col - 3, Component.literal("X"), position.x, 11, s -> position.x = s);
        input(left + col, row, col - 3, Component.literal("Y"), position.y, 11, s -> position.y = s);
        input(left + 2 * col, row, col - 3, Component.literal("Z"), position.z, 11, s -> position.z = s);
        button(left + span - 45, row, 45, tr("here"), PLAIN,
                () -> change(() -> position.set(here()))).tip("here.help");
    }

    private EditBox field(int left, int row, int size, String key, String value, int length, Consumer<String> update) {
        label(left, row, tr(key), MUTED);
        return input(left, row + 11, size, tr(key), value, length, update);
    }

    EditBox input(int left, int row, int size, Component label, String value, int length, Consumer<String> update) {
        EditBox box = new EditBox(font, left, row, size, CONTROL, label);
        box.setMaxLength(length);
        box.setValue(value);
        box.setTextColor(TEXT);
        box.setTextShadow(false);
        box.setResponder(text -> {
            if (submitting) return;
            update.accept(text);
            dirty = true;
            notice = null;
        });
        return addRenderableWidget(box);
    }

    void label(int left, int row, Component label, int color) {
        addRenderableOnly((g, mx, my, delta) -> drawFit(g, label, left, row, x + w - left, color));
    }

    void drawFit(GuiGraphicsExtractor g, Component label, int left, int row, int available, int color) {
        if (font.width(label) <= available) {
            g.text(font, label, left, row, color, false);
        } else {
            g.text(font, font.plainSubstrByWidth(label.getString(), available - 6) + "...", left, row, color, false);
        }
    }

    Action button(int left, int row, int size, Component label, int fill, Runnable action) {
        return addRenderableWidget(new Action(left, row, size, CONTROL, label, fill, action));
    }

    /** Keep vanilla keyboard activation, tooltips, narration and interaction sounds. */
    class Action extends Button {
        private final int fill;

        Action(int left, int row, int size, int height, Component label, int fill, Runnable action) {
            super(left, row, size, height, label, b -> { if (!submitting) action.run(); }, DEFAULT_NARRATION);
            this.fill = fill;
        }

        Action tip(String key) {
            setTooltip(Tooltip.create(tr(key)));
            return this;
        }

        @Override
        public boolean shouldTakeFocusAfterInteraction() {
            return children().contains(this);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
            g.fill(getX(), getY(), getRight(), getBottom(), active ? fill : 0xFF1B2B38);
            if (active && isHoveredOrFocused()) {
                g.fill(getX(), getY(), getRight(), getBottom(), 0x1FFFFFFF);
                g.outline(getX(), getY(), getWidth(), getHeight(), fill == DANGER ? RED : MINT);
            } else if (fill == SELECTED || fill == PRIMARY) {
                g.fill(getX(), getBottom() - 1, getRight(), getBottom(), MINT);
            }
            contents(g);
        }

        void contents(GuiGraphicsExtractor g) {
            int left = getX() + Math.max(2, (getWidth() - font.width(getMessage())) / 2);
            drawFit(g, getMessage(), left, getY() + (getHeight() - 8) / 2, getWidth() - 4, active ? TEXT : 0xFF718890);
        }
    }

    void layer(Renderable layer) { addRenderableOnly(layer); }
    Action widget(Action action) { return addRenderableWidget(action); }

    public UUID watching() {
        return treePanel != null && selected != null && !dirty && !submitting ? selected.norn().id() : null;
    }

    public void updateActivity(UUID id, long revision, int activeNode, String phase, Point position) {
        if (id != null && id.equals(watching()) && selected.revision() == revision) {
            selected = new Entry(selected.norn(), position, phase, revision, activeNode);
        }
    }

    int activeNode() { return watching() == null ? -1 : selected.activeNode(); }

    void redraw() {
        notice = null;
        rebuildWidgets();
    }

    private int pages(int count, int size, int row) {
        lastPage = Math.max(0, (count - 1) / size);
        page = Math.min(page, lastPage);
        int right = x + w;
        if (lastPage > 0) {
            button(right - 85, row, 20, Component.literal("<"), PLAIN, () -> turn(-1)).tip("prev").active = page > 0;
            label(right - 59, row + 5, Component.literal((page + 1) + "/" + (lastPage + 1)), TEXT);
            button(right - 20, row, 20, Component.literal(">"), PLAIN, () -> turn(1)).tip("next").active = page < lastPage;
        }
        return page * size;
    }

    private void turn(int direction) {
        page = Math.clamp(page + direction, 0, lastPage);
        rebuildWidgets();
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (!submitting && treePanel != null && vertical != 0 && treePanel.scroll(vertical < 0 ? 1 : -1)) return true;
        if (lastPage == 0 || vertical == 0 || submitting) return super.mouseScrolled(mx, my, horizontal, vertical);
        turn(vertical < 0 ? 1 : -1);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (draft != null && confirmation == null && !submitting
                && event.hasControlDownWithQuirk() && event.shortcutKey() == 's') {
            save(false);
            return true;
        }
        return super.keyPressed(event);
    }

    private void edit(Entry entry, NornDraft next) {
        selected = entry;
        draft = next;
        tab = Tab.PROFILE;
        dirty = false;
        notice = null;
        page = 0;
        rebuildWidgets();
    }

    void change(Runnable edit) {
        edit.run();
        dirty = true;
        notice = null;
        rebuildWidgets();
    }

    private void save(boolean move) {
        draft.tree.picking = null;
        try {
            Norn norn = draft.build();
            String error = Rules.validate(norn);
            if (!error.isEmpty()) {
                notice = Component.translatable(error);
                if (error.equals("minenorns.msg.skin")) tab = Tab.PROFILE;
                if (error.equals("minenorns.msg.tree") || error.equals("minenorns.msg.emptyBranch")) tab = Tab.TREE;
                rebuildWidgets();
                return;
            }
            String action = selected == null ? "create" : move ? "move" : "save";
            send(new Edit(action, norn, selected == null ? 0 : selected.revision()));
        } catch (NornDraft.Invalid error) {
            notice = tr("invalid." + error.getMessage());
            tab = error.tab;
            if (tab == Tab.TREE) {
                draft.tree.selected = error.row;
                draft.tree.offset = error.row;
            }
            page = switch (tab) {
                case ROUTE -> error.row / routeRows();
                case DIALOGUE -> error.row / lineRows();
                default -> 0;
            };
            rebuildWidgets();
        }
    }

    private void send(Edit edit) {
        submitting = true;
        submit.accept(edit);
    }

    /** Keep the draft when an edit fails a world-dependent validation check. */
    public boolean reject(String message) {
        if (!submitting) return false;
        submitting = false;
        notice = Component.translatable(message);
        rebuildWidgets();
        return true;
    }

    private void leave(Runnable action) {
        if (dirty) confirm("discard", action);
        else action.run();
    }

    void confirm(String key, Runnable action) {
        prompt = key;
        confirmation = action;
        rebuildWidgets();
    }

    private void confirmPanel() {
        int center = top + h / 2, middle = x + w / 2;
        label(x, center - 25, tr(prompt + ".prompt"), GOLD);
        label(x, center - 10, Component.literal(selected != null ? selected.norn().name() : draft.name), TEXT);
        button(middle - 104, center + 15, 100, tr("cancel"), PLAIN, this::onClose);
        button(middle + 4, center + 15, 100, tr(prompt), DANGER, () -> {
            Runnable action = confirmation;
            confirmation = null;
            action.run();
        });
    }

    @Override
    public void onClose() {
        if (confirmation != null) {
            confirmation = null;
            rebuildWidgets();
        } else if (treePanel != null && draft.tree.picking != null) {
            draft.tree.picking = null;
            redraw();
        } else if (submitting) {
            super.onClose();
        } else {
            leave(super::onClose);
        }
    }

    private static Component phase(Entry entry) {
        return tr("phase." + entry.phase().toLowerCase(Locale.ROOT));
    }

    private static Component position(Entry entry) {
        Point p = entry.position();
        return Component.literal(p.x() + "  " + p.y() + "  " + p.z());
    }

    private Component status() {
        if (submitting) return tr("sending");
        if (notice != null) return notice;
        if (draft == null) return tr("choose");
        if (treePanel != null) return treePanel.status();
        if (tab == Tab.ROUTE || tab == Tab.EVENT) {
            if (!draft.determined) return tr("inactive");
            if (minecraft.level != null) {
                int tick = Math.floorMod(minecraft.level.getOverworldClockTime(), 24_000);
                return tr("schedule", tick);
            }
        }
        if (selected == null) return tr("creating");
        return tr("current", phase(selected), position(selected));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        g.fill(x - 10, top, x + w + 10, top + h, 0xFA101B26);
        g.outline(x - 10, top, w + 20, h, 0xFF406070);
        g.fill(x - 9, top + 1, x + w + 9, top + 29, 0xFF192E3D);
        // Small branching tree mark beside the title.
        g.fill(x + 5, top + 10, x + 6, top + 15, MINT);
        g.fill(x + 1, top + 14, x + 10, top + 15, MINT);
        for (int offset : new int[] {0, 8}) {
            g.fill(x + offset + 1, top + 14, x + offset + 2, top + 18, MINT);
            g.fill(x + offset, top + 17, x + offset + 3, top + 20, MINT);
        }
        g.fill(x + 4, top + 9, x + 7, top + 12, GOLD);
        g.text(font, title, x + 17, top + 11, MINT, false);
        if (draft != null && confirmation == null) {
            drawFit(g, Component.literal((dirty ? "* " : "") + draft.name), x + 80, top + 11,
                    w - 244, dirty ? GOLD : TEXT);
        }
        if (confirmation == null || submitting) {
            int line = top + h - 45;
            g.fill(x, line - 5, x + w, line - 4, 0xFF334B59);
            Component status = status();
            drawFit(g, status, x, line, w, notice != null ? GOLD : MUTED);
            if (font.width(status) > w && my >= line - 2 && my <= line + 10) {
                g.setTooltipForNextFrame(status, mx, my);
            }
        }
        super.extractRenderState(g, mx, my, delta);
    }
}
