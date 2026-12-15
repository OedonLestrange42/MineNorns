package dev.minenorns.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScriptsTest {
    private static final Point HERE = new Point(-8, 65, 31);
    private static final ScriptNode ROOT = Scripts.create("selector", 0, HERE);
    private static final ScriptNode HOME = Scripts.create("home", 1, HERE);

    @Test
    void presetHasTwoCompleteAlternatives() {
        var example = Scripts.example(HERE);
        assertEquals("", Scripts.validate(example));
        assertEquals(example.size(), Scripts.end(example, 0));
        assertEquals(5, Scripts.end(example, 1));
        assertEquals("routine", example.get(Scripts.end(example, 1)).kind());
        assertEquals("", Scripts.validate(List.of()));
    }

    @Test
    void rejectsDisconnectedNodesUnboundedDepthAndInvalidParameters() {
        assertEquals("minenorns.msg.emptyBranch", Scripts.validate(List.of(ROOT)));
        invalid(List.of(HOME));
        invalid(List.of(ROOT, HOME, ROOT, HOME));
        invalid(List.of(ROOT, HOME, Scripts.create("rain", 2, HERE)));
        invalid(List.of(ROOT, Scripts.create("home", 2, HERE)));
        invalid(List.of(ROOT, new ScriptNode("wait", 1, 0, null)));
        invalid(List.of(ROOT, new ScriptNode("after", 1, 24000, null)));
        invalid(List.of(ROOT, new ScriptNode("walk", 1, 0, null)));
        invalid(List.of(ROOT, new ScriptNode("invalid", 1, 0, null)));
        invalid(List.of(ROOT, new ScriptNode(null, 1, 0, null)));
        var deep = new ArrayList<ScriptNode>();
        for (int i = 0; i <= Scripts.MAX_DEPTH; i++) deep.add(Scripts.create("sequence", i, HERE));
        deep.add(Scripts.create("home", Scripts.MAX_DEPTH + 1, HERE));
        invalid(deep);
        var wide = new ArrayList<>(List.of(ROOT));
        for (int i = 1; i < Scripts.MAX_NODES; i++) wide.add(HOME);
        assertEquals("", Scripts.validate(wide));
        wide.add(HOME);
        invalid(wide);
    }

    private static void invalid(List<ScriptNode> nodes) {
        assertFalse(Scripts.validate(nodes).isEmpty());
    }
}
