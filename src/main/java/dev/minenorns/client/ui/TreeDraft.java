package dev.minenorns.client.ui;

import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Structural edits keep each node's unfinished text attached to its subtree. */
final class TreeDraft {
    enum Operation { CHILD, NEXT, TYPE }

    static final class Row {
        final ScriptNode node;
        final NornDraft.Coordinates position;
        String value;
        String text;

        Row(ScriptNode node) {
            this.node = node;
            position = node.point() == null ? null : new NornDraft.Coordinates(node.point());
            value = Integer.toString(node.value());
            text = node.text();
        }

        String kind() { return node.kind(); }
        int depth() { return node.depth(); }
    }

    final List<Row> rows = new ArrayList<>();
    int selected, offset;
    Operation picking;

    TreeDraft(List<ScriptNode> initial) {
        replace(initial);
    }

    void replace(List<ScriptNode> nodes) {
        rows.clear();
        nodes.forEach(node -> rows.add(new Row(node)));
        picking = null;
        selected = offset = 0;
    }

    Row current() { return rows.get(selected); }

    private int end(int index) {
        return Scripts.end(rows.stream().map(row -> row.node).toList(), index);
    }

    boolean hasChildren() { return end(selected) > selected + 1; }

    boolean canInsert(Operation op) {
        if (op == Operation.TYPE) return true;
        if (rows.size() >= Scripts.MAX_NODES) return false;
        if (op == Operation.NEXT) return selected != 0;
        return Scripts.branch(current().kind()) && current().depth() < Scripts.MAX_DEPTH;
    }

    private int newDepth() {
        return current().depth() + (picking == Operation.CHILD ? 1 : 0);
    }

    boolean accepts(String kind) {
        if (picking == null || !canInsert(picking)) return false;
        if (Scripts.branch(kind)) return newDepth() < Scripts.MAX_DEPTH;
        return newDepth() > 0 && (picking != Operation.TYPE || !hasChildren());
    }

    void choose(String kind, Point here) {
        if (!accepts(kind)) return;
        var next = new Row(Scripts.create(kind, newDepth(), here));
        if (picking == Operation.TYPE) {
            if (!kind.equals(current().kind())) rows.set(selected, next);
        } else {
            selected = end(selected);
            rows.add(selected, next);
        }
        picking = null;
    }

    void remove() {
        if (selected == 0) return;
        rows.subList(selected, end(selected)).clear();
        selected = Math.min(selected, rows.size() - 1);
    }

    int sibling(int direction) {
        int depth = current().depth();
        int cursor = direction > 0 ? end(selected) : selected - 1;
        while (cursor >= 0 && cursor < rows.size() && rows.get(cursor).depth() > depth) cursor--;
        return cursor >= 0 && cursor < rows.size() && rows.get(cursor).depth() == depth ? cursor : -1;
    }

    void move(int direction) {
        int other = sibling(direction);
        if (other == -1) return;
        int first = Math.min(selected, other);
        int middle = Math.max(selected, other);
        int last = end(middle);
        Collections.rotate(rows.subList(first, last), last - middle);
        selected = direction < 0 ? first : first + last - middle;
    }

    List<ScriptNode> build() throws NornDraft.Invalid {
        var result = new ArrayList<ScriptNode>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (Scripts.branch(row.kind()) && (i + 1 == rows.size() || rows.get(i + 1).depth() <= row.depth()))
                throw new NornDraft.Invalid(NornDraft.Tab.TREE, i, "emptyBranch");
            if (("sense".equals(row.kind()) || "player_item".equals(row.kind()) || "hold".equals(row.kind())
                    || "drop".equals(row.kind()) || "emote".equals(row.kind())) && row.text.isBlank())
                throw new NornDraft.Invalid(NornDraft.Tab.TREE, i, "nodeText");
            if ("listen".equals(row.kind()) && Scripts.parseListen(row.text) == null)
                throw new NornDraft.Invalid(NornDraft.Tab.TREE, i, "nodeText");
            if ("cooldown".equals(row.kind()) && Scripts.parseCooldownRadius(row.text) < 0)
                throw new NornDraft.Invalid(NornDraft.Tab.TREE, i, "nodeText");
            int value = NornDraft.number(row.value, Scripts.min(row.kind()), Scripts.max(row.kind()),
                    NornDraft.Tab.TREE, i, "nodeValue");
            Point point = row.position == null ? null : row.position.parse(NornDraft.Tab.TREE, i);
            result.add(new ScriptNode(row.kind(), row.depth(), value, point, row.text.strip()));
        }
        return result;
    }
}
