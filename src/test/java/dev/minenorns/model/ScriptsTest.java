package dev.minenorns.model;

import com.google.gson.Gson;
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

    @Test
    void validatesJevNodesAndLegacyDeserialization() {
        assertEquals("", Scripts.validate(List.of(
                new ScriptNode("choose", 0, 25, null, "What next?"),
                new ScriptNode("sense", 1, 60, null, "Player looks friendly"),
                HOME)));
        invalid(List.of(ROOT, new ScriptNode("sense", 1, 60, null, "")));
        invalid(List.of(ROOT, new ScriptNode("sense", 1, 60, null, "   ")));
        invalid(List.of(ROOT, new ScriptNode("walk", 1, 0, HERE, "Go there")));
        invalid(List.of(new ScriptNode("choose", 0, 101, null, ""), HOME));

        ScriptNode legacy = new Gson().fromJson("""
                {"kind":"wait","depth":1,"value":5}
                """, ScriptNode.class);
        assertEquals("", legacy.text());
    }

    @Test
    void validatesPhysicalActionAndSceneSenseNodes() {
        assertEquals(48, Scripts.MAX_NODES);
        assertEquals("", Scripts.validate(List.of(
                ROOT,
                new ScriptNode("heard", 1, 600, null, "whiskey"),
                new ScriptNode("player_item", 1, 8, null, "Tin Can"),
                new ScriptNode("hold", 1, 0, null, "minecraft:stick"),
                new ScriptNode("drop", 1, 0, null, "minecraft:iron_nugget|Tin Can"),
                new ScriptNode("emote", 1, 20, null, "crouch"),
                new ScriptNode("mount", 1, 6, null, ""),
                new ScriptNode("dismount", 1, 0, null, ""))));
        invalid(List.of(ROOT, new ScriptNode("player_item", 1, 8, null, "")));
        invalid(List.of(ROOT, new ScriptNode("hold", 1, 0, null, "")));
        invalid(List.of(ROOT, new ScriptNode("drop", 1, 0, null, "")));
        invalid(List.of(ROOT, new ScriptNode("emote", 1, 0, null, "")));
        invalid(List.of(ROOT, new ScriptNode("emote", 1, 0, null, "dance")));
        invalid(List.of(ROOT, new ScriptNode("mount", 1, 0, null, "")));
        invalid(List.of(ROOT, new ScriptNode("dismount", 1, 0, null, "horse")));
    }

    @Test
    void validatesPriorityListenAndCooldownNodes() {
        assertEquals("", Scripts.validate(List.of(
                new ScriptNode("priority", 0, 0, null, ""),
                new ScriptNode("cooldown", 1, 1200, null, ""),
                new ScriptNode("cooldown", 1, 1200, null, "14"),
                new ScriptNode("listen", 1, 400, null, ""),
                new ScriptNode("listen", 1, 400, null, "1,2,3@12"),
                new ScriptNode("listen", 1, 400, null, "@8"))));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 19, null, "")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "0")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "17")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "1,@12")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "1@0")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "1@129")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "1@12@5")));
        invalid(List.of(ROOT, new ScriptNode("listen", 1, 400, null, "abc")));
        invalid(List.of(ROOT, new ScriptNode("cooldown", 1, 0, null, "")));
        invalid(List.of(ROOT, new ScriptNode("cooldown", 1, 1200, null, "0")));
        invalid(List.of(ROOT, new ScriptNode("cooldown", 1, 1200, null, "129")));
        invalid(List.of(ROOT, new ScriptNode("cooldown", 1, 1200, null, "abc")));
    }

    private static void invalid(List<ScriptNode> nodes) {
        assertFalse(Scripts.validate(nodes).isEmpty());
    }
}
