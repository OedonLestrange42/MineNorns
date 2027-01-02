package dev.minenorns.client.ui;

import dev.minenorns.Packets;
import dev.minenorns.client.render.NornRendering;
import dev.minenorns.client.ui.NornDraft.Tab;
import dev.minenorns.model.Atlas;
import dev.minenorns.model.Edit;
import dev.minenorns.model.Entry;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Life;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/** Profile and network drafts are separate. Graph saves send nodes and changed weights. */
public final class DashboardScreen extends Screen {
    private static final List<String> SKINS = List.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");
    static final int TEXT = 0xFFF2F8F6, MUTED = 0xFFACC4CF, MINT = 0xFF74E5BC, GOLD = 0xFFFFCD85, RED = 0xFFFFA19A;
    static final int PLAIN = 0xFF263B4B, SELECTED = 0xFF19564F, PRIMARY = 0xFF16675B, DANGER = 0xFF64383E;
    private static final int CONTROL = 18;
    private static final List<Tab> TABS = List.of(Tab.NETWORK, Tab.PROFILE, Tab.STORY, Tab.ROUTE, Tab.ADVANCED);

    private final Consumer<Edit> submit;
    private final NornDraft draft;
    private Entry selected;
    private Tab tab;
    private final NetworkPanel network = new NetworkPanel(this);
    private final AtlasDraft atlas;
    private final PlannerPanel planner;
    private Component notice;
    private int noticeTicks;
    private boolean dirty, profileChanged, submitting;
    private Runnable confirmation;
    private String prompt;
    private Component confirmationName;
    private int page, lastPage;
    private int x, top, w, h, y, bodyHeight;

    public DashboardScreen(List<Entry> entries, UUID selectedId, String message, Consumer<Edit> submit) {
        this(entries, selectedId, message, submit, Atlas.EMPTY);
    }

    public DashboardScreen(List<Entry> entries, UUID selectedId, String message, Consumer<Edit> submit, Atlas places) {
        super(Component.literal("MineNorns"));
        this.submit = submit;
        selected = entries.stream().filter(e -> e.norn().id().equals(selectedId))
                .findFirst().orElse(entries.isEmpty() ? null : entries.getFirst());
        draft = selected == null ? newDraft() : new NornDraft(selected.norn());
        atlas = new AtlasDraft(draft, places == null ? Atlas.EMPTY : places);
        planner = new PlannerPanel(this, atlas);
        tab = selected == null ? Tab.PROFILE : Tab.NETWORK;
        if (message != null && !message.isBlank()) {
            notice = message.startsWith("minenorns.") ? Component.translatable(message) : Component.literal(message);
            if (message.equals("minenorns.msg.atlas.saved")) {
                tab = Tab.ROUTE;
                noticeTicks = 60;
            }
            if (message.equals("minenorns.msg.saved") || message.equals("minenorns.msg.created")
                    || message.equals("minenorns.msg.network.saved")) noticeTicks = 60;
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
        return new NornDraft(new Norn(UUID.randomUUID(), "Dolores",
                "alex", tr("default.gender").getString(), home, false, 12, List.of(), List.of(), true,
                new Excursion(false, 12000, 8, false, home, 200)));
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean isInGameUi() { return true; }

    @Override
    public void tick() {
        super.tick();
        if (noticeTicks > 0 && --noticeTicks == 0) notice = null;
    }

    @Override
    protected void init() {
        // All positions use scaled GUI pixels. A 320x240 screen still has 118 pixels for the form.
        boolean canvas = (tab == Tab.NETWORK || tab == Tab.ROUTE) && confirmation == null;
        boolean wide = canvas && width >= 510;
        w = canvas ? width - 26 : Math.clamp(width - 30, 290, 512);
        h = canvas ? height - 8 : Math.clamp(height - 10, 230, 330);
        x = (width - w) / 2;
        top = (height - h) / 2;
        y = top + (wide ? 31 : canvas ? 51 : 58);
        bodyHeight = h - (y - top) - 54;
        lastPage = 0;
        if (confirmation != null) {
            confirmPanel();
            return;
        }
        if (network.editing()) {
            network.buildEditor(x, top, w, h);
            return;
        }

        int right = x + w;
        button(right - 100, top + 6, 75, tr("reload"), PLAIN,
                () -> leave(() -> send(new Edit("refresh", null, 0))));
        button(right - 21, top + 6, 21, Component.literal("×"), PLAIN, this::onClose).tip("close");
        int tabsLeft = wide ? x + 139 : x;
        int tabsRight = wide ? right - 108 : right;
        int tabWidth = (tabsRight - tabsLeft + 3) / TABS.size();
        for (int i = 0; i < TABS.size(); i++) {
            Tab target = TABS.get(i);
            int left = tabsLeft + i * tabWidth;
            boolean current = target == tab || target == Tab.STORY && tab == Tab.DIALOGUE;
            String key = target == Tab.ADVANCED ? "manage" : target.name().toLowerCase(Locale.ROOT);
            button(left, top + (wide ? 6 : 31), i == TABS.size() - 1 ? tabsRight - left : tabWidth - 3,
                    tr("tab." + key), current ? SELECTED : PLAIN, () -> show(target))
                    .active = target != Tab.NETWORK || selected != null;
        }
        switch (tab) {
            case PROFILE -> profile();
            case STORY -> story();
            case ADVANCED -> manage();
            case ROUTE -> planner.build(x, y, w, bodyHeight, selected);
            case DIALOGUE -> dialogue();
            case NETWORK -> network.build(selected, x, y, w, bodyHeight, dirty);
        }

        int actions = top + h - 27;
        if (selected != null && tab == Tab.ADVANCED) {
            button(x, actions, 62, tr("delete"), DANGER,
                    () -> confirm("delete", () -> send(Edit.delete(selected))));
            button(right - 179, actions, 99, tr("move"), PLAIN, () -> save(true))
                    .tip("move.help").active = draft.alive;
        }
        if (tab != Tab.NETWORK || dirty) {
            button(right - 76, actions, 76, tr(worldOnly() ? "map.save" : selected == null ? "create" : "save"), PRIMARY,
                    () -> save(false)).tip(worldOnly() ? "map.save.help" : "save.help");
        }
    }

    private void show(Tab target) {
        if (tab == Tab.ROUTE && target != tab) planner.close();
        tab = target;
        page = 0;
        redraw();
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
        label(left, y, tr("name"), MUTED);
        layer((g, mx, my, delta) -> drawFit(g, Component.literal(draft.name), left, y + 16, half, TEXT));
        field(left + half + 5, y, span - half - 5, "gender", draft.gender, 24, s -> draft.gender = s);
        label(left, y + row, tr("skin"), MUTED);
        int sy = y + row + 11;
        button(left, sy, 20, Component.literal("<"), PLAIN, () -> cycle(-1)).tip("skin.prev");
        input(left + 23, sy, span - 46, tr("skin"), draft.skin, 128, s -> draft.skin = s)
                .setTooltip(Tooltip.create(tr("skin.help")));
        button(x + w - 20, sy, 20, Component.literal(">"), PLAIN, () -> cycle(1)).tip("skin.next");
        label(left, y + row * 2, tr("home.label"), MUTED);
        int bottom = y + row * 2 + 11;
        layer((g, mx, my, delta) -> drawFit(g, tr("home.short", draft.home.x, draft.home.y, draft.home.z),
                left, bottom + 5, span - 82, MUTED));
        button(x + w - 78, bottom, 78, tr("home.here"), PLAIN, () -> change(() -> draft.home.set(here())))
                .tip("home.help");
        button(left, y + row * 3, span, tr("next.story"), PLAIN, () -> show(Tab.STORY));
    }

    private void manage() {
        label(x, y, tr("home.label"), MINT);
        layer((g, mx, my, delta) -> drawFit(g, tr("home.short", draft.home.x, draft.home.y, draft.home.z),
                x, y + 17, w - 112, TEXT));
        button(x + w - 108, y + 12, 108, tr("map.homeEdit"), PRIMARY, () -> {
            planner.choose(atlas.home, true);
            show(Tab.ROUTE);
        });
        int half = (w - 6) / 2;
        int row = y + bodyHeight / 3;
        button(x, row, half, tr(draft.alive ? "alive" : "dead"),
                draft.alive ? SELECTED : DANGER, () -> change(() -> draft.alive = !draft.alive)).tip("life.help");
        var limit = tr("tolerance");
        label(x + half + 6, row + 5, limit, MUTED);
        input(x + w - 40, row, 40, limit, draft.tolerance, 3, s -> draft.tolerance = s)
                .setTooltip(Tooltip.create(tr("tolerance.help")));
        label(x, row + 26, tr("home.range"), MUTED);
        button(x, y + bodyHeight - CONTROL, w, tr("map.open", atlas.pins.size()), PLAIN, () -> show(Tab.ROUTE));
    }

    private void story() {
        int row = (bodyHeight - 18) / 3;
        field(x, y, w, "backstory", draft.backstory, 200, s -> draft.backstory = s)
                .setHint(tr("backstory.example"));
        field(x, y + row, w, "goal", draft.goal, Life.MAX_GOAL, s -> draft.goal = s)
                .setHint(tr("goal.example"));
        field(x, y + row * 2, w, "boundary", draft.boundary, Life.MAX_BOUNDARY, s -> draft.boundary = s)
                .setHint(tr("boundary.example"));
        button(x, y + bodyHeight - CONTROL, w, tr("facts", draft.dialogue.size()), PLAIN, () -> show(Tab.DIALOGUE));
    }

    private void cycle(int direction) {
        int index = SKINS.indexOf(draft.skin);
        change(() -> draft.skin = SKINS.get(index < 0 ? 0 : Math.floorMod(index + direction, SKINS.size())));
    }

    private int lineRows() { return (bodyHeight - 43) / 22; }

    private void dialogue() {
        int right = x + w, rows = lineRows();
        button(x, y, 56, tr("back"), PLAIN, () -> show(Tab.STORY));
        label(x + 65, y + 5, tr("lines", draft.dialogue.size()), MINT);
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

    private EditBox field(int left, int row, int size, String key, String value, int length, Consumer<String> update) {
        label(left, row, tr(key), MUTED);
        return input(left, row + 11, size, tr(key), value, length, update);
    }

    EditBox input(int left, int row, int size, Component label, String value, int length, Consumer<String> update) {
        return fieldBox(left, row, size, label, value, length, text -> {
            update.accept(text);
            profileChanged = dirty = true;
        });
    }

    EditBox fieldBox(int left, int row, int size, Component label, String value, int length, Consumer<String> update) {
        EditBox box = new EditBox(font, left, row, size, CONTROL, label);
        box.setMaxLength(length);
        box.setValue(value);
        box.setTextColor(TEXT);
        box.setTextShadow(false);
        box.setResponder(text -> {
            if (submitting) return;
            update.accept(text);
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
        return canvasOpen() && !network.editing()
                ? selected.norn().id() : null;
    }

    public void showSavedNetwork(DashboardScreen previous) {
        if (selected != null && previous.selected != null && selected.norn().id().equals(previous.selected.norn().id()))
            network.afterSave(previous.network);
    }

    private boolean canvasOpen() {
        return tab == Tab.NETWORK && selected != null && confirmation == null && !submitting;
    }

    private boolean mapOpen() {
        return tab == Tab.ROUTE && confirmation == null && !submitting;
    }

    boolean worldOnly() {
        return tab == Tab.ROUTE && selected == null && !profileChanged;
    }

    void mapChange(boolean personal) {
        profileChanged |= personal;
        dirty = true;
        notice = null;
    }

    @Override
    public void removed() {
        planner.close();
        super.removed();
    }

    void message(Component text) {
        notice = text;
        noticeTicks = 0;
    }

    public void updateActivity(Packets.Activity activity) {
        if (!activity.id().equals(watching())) return;
        if (selected.revision() != activity.revision()) {
            notice = Component.translatable("minenorns.msg.stale");
            noticeTicks = 0;
            return;
        }
        selected = new Entry(selected.norn(), activity.position(), activity.phase(), activity.revision(),
                activity.activeNode(), activity.network());
        if (network.update(selected)) rebuildWidgets();
    }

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
    public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (mapOpen() && planner.press(event.x(), event.y(), event.button(), twice)) {
            setFocused(null);
            return true;
        }
        if (canvasOpen() && network.press(event.x(), event.y(), event.button(), twice)) {
            setFocused(null);
            return true;
        }
        return super.mouseClicked(event, twice);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (mapOpen() && planner.drag(event.x(), event.y(), dx, dy)) return true;
        if (canvasOpen() && network.drag(dx, dy)) return true;
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (mapOpen() && planner.release(event.x(), event.y())) return true;
        if (canvasOpen() && network.release(event.x(), event.y())) return true;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (mapOpen() && vertical != 0 && planner.scroll(mx, my, vertical)) return true;
        if (!submitting && tab == Tab.NETWORK && confirmation == null && vertical != 0
                && network.scroll(mx, my, vertical)) return true;
        if (lastPage == 0 || vertical == 0 || submitting) return super.mouseScrolled(mx, my, horizontal, vertical);
        turn(vertical < 0 ? 1 : -1);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (mapOpen() && !(getFocused() instanceof EditBox) && planner.key(event.key())) return true;
        if (canvasOpen() && network.editing() && event.hasControlDownWithQuirk() && event.shortcutKey() == 's') {
            network.save();
            return true;
        }
        if (canvasOpen() && !(getFocused() instanceof EditBox) && network.key(event.key())) return true;
        if ((tab != Tab.NETWORK || dirty) && confirmation == null && !submitting
                && event.hasControlDownWithQuirk() && event.shortcutKey() == 's') {
            save(false);
            return true;
        }
        return super.keyPressed(event);
    }

    void change(Runnable edit) {
        edit.run();
        profileChanged = dirty = true;
        notice = null;
        rebuildWidgets();
    }

    private void save(boolean move) {
        noticeTicks = 0;
        try {
            var changes = atlas.changes();
            if (worldOnly() && changes == null) {
                message(tr("map.noChange"));
                return;
            }
            String action = worldOnly() ? "atlas" : selected == null ? "create" : move ? "move" : "save";
            var edit = new Edit(action, worldOnly() ? null : draft.build(), selected == null ? 0 : selected.revision())
                    .withAtlas(changes);
            String error = Packets.validate(edit);
            if (!error.isEmpty()) {
                notice = Component.translatable(error);
                if (error.equals("minenorns.msg.skin")) tab = Tab.PROFILE;
                if (error.equals("minenorns.msg.life")) tab = Tab.STORY;
                if (error.startsWith("minenorns.msg.atlas.")) tab = Tab.ROUTE;
                rebuildWidgets();
                return;
            }
            send(edit);
        } catch (NornDraft.Invalid error) {
            notice = tr("invalid." + error.getMessage());
            tab = error.getMessage().equals("tolerance") ? Tab.ADVANCED : error.tab;
            if (tab == Tab.ROUTE && error.row < atlas.pins.size()) planner.choose(atlas.pins.get(error.row), true);
            page = tab == Tab.DIALOGUE ? error.row / lineRows() : 0;
            rebuildWidgets();
        }
    }

    void send(Edit edit) {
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
        confirmationName = Component.literal(selected != null ? selected.norn().name() : draft.name);
        confirmation = action;
        rebuildWidgets();
    }

    void confirmMap(Component name, Runnable action) {
        prompt = "map.remove";
        confirmationName = name;
        confirmation = action;
        rebuildWidgets();
    }

    private void confirmPanel() {
        int center = top + h / 2, middle = x + w / 2;
        label(x, center - 25, tr(prompt + ".prompt"), GOLD);
        label(x, center - 10, confirmationName, TEXT);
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
        } else if (tab == Tab.DIALOGUE) {
            show(Tab.STORY);
        } else if (submitting) {
            super.onClose();
        } else if (network.editing()) {
            network.cancel();
        } else {
            leave(super::onClose);
        }
    }

    private static Component position(Entry entry) {
        Point p = entry.position();
        return Component.literal(p.x() + "  " + p.y() + "  " + p.z());
    }

    private Component status() {
        if (submitting) return tr("sending");
        if (notice != null) return notice;
        if (tab == Tab.NETWORK) return network.status();
        if (tab == Tab.STORY) return tr("story.help");
        if (tab == Tab.ROUTE) return planner.status();
        if (selected == null) return tr("creating");
        return tr("current", NetworkPanel.phase(selected), position(selected));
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
        if (confirmation == null) {
            if (!network.editing()) drawFit(g, Component.literal((dirty ? "* " : "") + draft.name), x + 80, top + 11,
                    (tab == Tab.NETWORK || tab == Tab.ROUTE) && width >= 510 ? 55 : w - 185, dirty ? GOLD : TEXT);
        }
        if (confirmation == null || submitting) {
            int line = top + h - 45;
            g.fill(x, line - 5, x + w, line - 4, 0xFF334B59);
            Component status = status();
            drawFit(g, status, x, line, w, notice != null ? GOLD : MUTED);
            if (mx >= x && mx < x + w && my >= line - 2 && my <= line + 10) {
                var details = tab == Tab.NETWORK && notice == null && !submitting ? network.details() : null;
                if (details != null || font.width(status) > w) {
                    var tip = details == null ? status : Component.empty().append(status).append("\n").append(details);
                    g.setTooltipForNextFrame(font.split(tip, Math.min(270, w - 20)), mx, my);
                }
            }
        }
        super.extractRenderState(g, mx, my, delta);
    }
}
