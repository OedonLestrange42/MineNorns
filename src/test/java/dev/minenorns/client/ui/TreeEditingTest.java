package dev.minenorns.client.ui;

import dev.minenorns.model.Point;
import dev.minenorns.model.Scripts;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.minenorns.client.ui.TreeDraft.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class TreeEditingTest {
    private static final Point HERE = new Point(16, 64, 0);

    @Test
    void moveAndRemoveAWholeBranch() throws Exception {
        var tree = new TreeDraft(Scripts.example(HERE));
        tree.selected = 1;
        tree.rows.get(4).value = "420";
        tree.move(1);
        assertEquals(2, tree.selected);
        assertEquals("routine", tree.rows.get(1).kind());
        assertEquals("sequence", tree.current().kind());
        assertEquals(420, tree.build().getLast().value());
        tree.move(-1);
        assertEquals(1, tree.selected);
        tree.remove();
        assertEquals(2, tree.build().size());
        assertEquals("routine", tree.current().kind());
    }

    @Test
    void addChildSiblingAndRecoverFromAnIncompleteField() throws Exception {
        var tree = new TreeDraft(List.of(Scripts.create("sequence", 0, HERE)));
        assertFalse(tree.canInsert(NEXT));
        assertThrows(NornDraft.Invalid.class, tree::build);
        tree.picking = CHILD;
        tree.choose("walk", HERE);
        assertEquals(HERE, tree.build().getLast().point());
        tree.picking = NEXT;
        tree.choose("wait", HERE);
        tree.current().value = "";
        assertEquals(2, assertThrows(NornDraft.Invalid.class, tree::build).row);
        tree.current().value = "100";
        assertEquals("", Scripts.validate(tree.build()));
        tree.selected = 0;
        tree.picking = TYPE;
        assertFalse(tree.accepts("rain"));
    }
}
