package dev.minenorns;

import com.google.gson.JsonParser;
import dev.minenorns.model.*;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class TransferTest {
    @Test
    void maximumDraftAndRosterFitInTheirPacketLimits() {
        Point p = new Point(-29_999_999, -2028, -29_999_999);
        var route = IntStream.range(0, 32).mapToObj(i -> new Stop(20_000 + i, p)).toList();
        var tree = new ArrayList<>(List.of(Scripts.create("sequence", 0, p)));
        for (int i = 1; i < Scripts.MAX_NODES; i++) tree.add(Scripts.create("walk", 1, p));
        for (var character : List.of("\"", "界")) {
            var norn = new Norn(UUID.randomUUID(), character.repeat(40), "alex", "Unspecified",
                    p, true, 128, route, Collections.nCopies(16, character.repeat(200)), true,
                    new Excursion(true, 23_999, 128, true, p, 24_000), tree);
            assertEquals("", Rules.validate(norn));
            var edit = new Edit("create", norn, 0);
            var data = Packets.JSON.toJson(edit);
            assertEquals(edit, Packets.JSON.fromJson(data, Edit.class));
            assertTrue(data.length() <= 16_384);
            assertTrue(data.getBytes(StandardCharsets.UTF_8).length < 32_000);
            var row = new Entry(norn, p, "OUTBOUND", Long.MAX_VALUE, 23);
            var snapshot = new Packets.Snapshot(Collections.nCopies(32, row), norn.id(), "", false);
            var json = Packets.JSON.toJson(snapshot);
            assertTrue(json.length() <= 600_000);
            assertTrue(json.getBytes(StandardCharsets.UTF_8).length < 1_000_000);
        }
    }

    @Test
    void matchingTranslationsIncludeEveryNode() throws Exception {
        var keys = translations("en_us");
        assertEquals(keys, translations("zh_cn"));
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
