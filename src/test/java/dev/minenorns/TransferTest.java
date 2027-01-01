package dev.minenorns;

import com.google.gson.JsonParser;
import dev.minenorns.agent.Pursuits;
import dev.minenorns.agent.SemanticNetwork;
import dev.minenorns.agent.Surroundings;
import dev.minenorns.model.*;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class TransferTest {
    @Test
    void legacyStopsHaveNoAutonomousPlaceName() {
        var stop = Packets.JSON.fromJson("{\"tick\":25,\"point\":{\"x\":1,\"y\":2,\"z\":3}}", Stop.class);
        assertEquals(new Stop(25, new Point(1, 2, 3), ""), stop);
    }

    @Test
    void oldSavesDefaultToAnEmptyBriefAndOldEditorsPreserveTheCurrentOne() {
        var npc = fullProfile("界", List.of());
        var oldJson = Packets.JSON.toJsonTree(new Edit("save", npc, 4)).getAsJsonObject();
        oldJson.remove("editsLife");
        oldJson.getAsJsonObject("norn").remove("life");
        var legacy = Packets.JSON.fromJson(oldJson, Edit.class);
        assertEquals(Life.EMPTY, legacy.norn().life());
        assertEquals(npc, legacy.preservingBriefOf(npc));
        var clear = new Edit("save", legacy.norn(), 4);
        assertEquals(Life.EMPTY, clear.preservingBriefOf(npc).life());
    }

    private static final Point FAR = new Point(-29_999_999, -2028, -29_999_999);

    private static Norn fullProfile(String c, List<ScriptNode> tree) {
        var route = IntStream.range(0, 32).mapToObj(i -> new Stop(20_000 + i, FAR, c.repeat(24))).toList();
        var visit = new Ritual(c.repeat(Ritual.MAX_PURPOSE), Ritual.When.AFTERNOON, FAR, false);
        var life = new Life(c.repeat(Life.MAX_GOAL), c.repeat(Life.MAX_BOUNDARY),
                Collections.nCopies(Life.MAX_RITUALS, visit));
        return new Norn(UUID.randomUUID(), c.repeat(40), "t:textures/" + "a".repeat(113) + ".png", c.repeat(24),
                FAR, false, 128, route, Collections.nCopies(16, c.repeat(200)), false,
                new Excursion(false, 23_999, 128, false, FAR, 24_000), tree, c.repeat(200), life);
    }

    @Test
    void maximumDraftAndRosterFitInTheirPacketLimits() {
        var tree = new ArrayList<>(List.of(Scripts.create("sequence", 0, FAR)));
        for (int i = 1; i < Scripts.MAX_NODES; i++) tree.add(Scripts.create("walk", 1, FAR));
        for (var character : List.of("\"", "界")) assertFits(fullProfile(character, tree));
    }

    @Test
    void limitsAccountForUtf8BytesAcrossAllFields() {
        var tree = new ArrayList<>(List.of(Scripts.create("sequence", 0, FAR)));
        for (int i = 1; i < Scripts.MAX_NODES; i++)
            tree.add(new ScriptNode("player_item", 1, 32, null, "界".repeat(120)));
        var oversized = fullProfile("界", tree);
        assertEquals("", Rules.validate(oversized));
        assertEquals("minenorns.msg.tooLarge", Packets.validate(oversized));
        var delete = Edit.delete(new Entry(oversized, FAR, "UNLOADED", 7, -1));
        assertEquals(oversized.id(), delete.norn().id());
        assertEquals(7, delete.revision());
        assertEquals("", Packets.validate(delete.norn()));

        // Shorten individual labels until the entire profile fits exactly.
        int excess = bytes(oversized) - Packets.PROFILE_BYTES;
        for (int i = 1; excess > 0; i++) {
            int cut = Math.min(359, excess);
            int remaining = 360 - cut;
            String label = "界".repeat(remaining / 3) + List.of("", "x", "é").get(remaining % 3);
            tree.set(i, new ScriptNode("player_item", 1, 32, null, label));
            excess -= cut;
        }
        var exact = fullProfile("界", tree);
        assertEquals(Packets.PROFILE_BYTES, bytes(exact));
        assertFits(exact);
    }

    private static int bytes(Object value) {
        return Packets.JSON.toJson(value).getBytes(StandardCharsets.UTF_8).length;
    }

    private static void assertFits(Norn norn) {
        assertEquals("", Packets.validate(norn));
        var edit = new Edit("save", norn, Long.MAX_VALUE);
        var data = Packets.JSON.toJson(edit);
        assertEquals(edit, Packets.JSON.fromJson(data, Edit.class));
        assertTrue(data.length() <= Packets.EDIT_CHARS);
        assertTrue(bytes(edit) + 3 <= 32_767);
        var row = new Entry(norn, FAR, "OUTBOUND", Long.MAX_VALUE, 47);
        var snapshot = new Packets.Snapshot(Collections.nCopies(32, row), norn.id(), "minenorns.msg.tooLarge", false);
        assertTrue(Packets.JSON.toJson(snapshot).length() <= Packets.ROSTER_CHARS);
        assertTrue(bytes(snapshot) + 3 <= 1_048_576);
    }

    @Test
    void readOnlyNetworkFitsLiveUpdatesAndCannotBeSubmittedAsAnEdit() {
        var nodes = IntStream.range(0, 64).mapToObj(i ->
                new NetworkView.Node("condition*feature" + i, "感".repeat(85), -0.075, true)).toList();
        var links = IntStream.range(0, 110).mapToObj(i ->
                new NetworkView.Edge(nodes.get(i % 63).id(), nodes.getLast().id(), 0.529)).toList();
        var legacy = new NetworkView("SLEEP", true, 5, 9, 3, 2, nodes, links);
        assertFalse(Packets.JSON.toJsonTree(legacy).getAsJsonObject().has("project"));
        assertEquals(legacy, Packets.JSON.fromJson(Packets.JSON.toJson(legacy), NetworkView.class));
        var view = legacy.withProject(new NetworkView.Project("CRAFT", "COMPLETE", "WORKSHOP", 100));
        assertEquals(legacy, view.withProject(null));
        var norn = fullProfile("界", List.of());
        var entry = new Entry(norn, FAR, "FREE", 7, -1, view);
        var json = Packets.JSON.toJson(view);
        assertEquals(view, Packets.JSON.fromJson(json, NetworkView.class));
        assertTrue(json.length() + 256 <= Packets.ACTIVITY_CHARS); // UUID, position and revision
        assertFalse(json.contains("backstory"));
        var snapshot = new Packets.Snapshot(List.of(entry), norn.id(), "", false);
        assertEquals(snapshot, Packets.JSON.fromJson(Packets.JSON.toJson(snapshot), Packets.Snapshot.class));
        var edit = new Edit("save", entry.norn(), entry.revision());
        assertFalse(Packets.JSON.toJsonTree(edit).getAsJsonObject().has("network"));
        assertTrue(bytes(snapshot) < Packets.ROSTER_CHARS);
    }

    @Test
    void matchingTranslationsIncludeEveryNode() throws Exception {
        var keys = translations("en_us");
        assertEquals(keys, translations("zh_cn"));
        for (var action : SemanticNetwork.Act.values()) {
            assertTrue(keys.contains("minenorns.ui.action." + action.name().toLowerCase(Locale.ROOT)), action.name());
        }
        for (var cue : SemanticNetwork.Cue.values()) {
            assertTrue(keys.contains("minenorns.ui.cue." + cue.name().toLowerCase(Locale.ROOT)), cue.name());
        }
        for (var project : Pursuits.Kind.values()) {
            assertTrue(keys.contains("minenorns.ui.project.kind." + project.name().toLowerCase(Locale.ROOT)), project.name());
        }
        for (var site : Surroundings.Site.values()) {
            assertTrue(keys.contains("minenorns.ui.project.site." + site.name().toLowerCase(Locale.ROOT)), site.name());
        }
        for (var stage : List.of("travel", "observe", "complete", "paused")) {
            assertTrue(keys.contains("minenorns.ui.project.stage." + stage), stage);
        }
        for (var kind : Scripts.KINDS) {
            assertTrue(keys.contains("minenorns.ui.tree.kind." + kind), kind);
            assertTrue(keys.contains("minenorns.ui.tree.help." + kind), kind);
        }
    }

    private Set<String> translations(String language) throws Exception {
        var stream = getClass().getResourceAsStream("/assets/minenorns/lang/" + language + ".json");
        try (var reader = new InputStreamReader(Objects.requireNonNull(stream), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject().keySet();
        }
    }
}
