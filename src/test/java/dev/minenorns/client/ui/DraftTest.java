package dev.minenorns.client.ui;
import dev.minenorns.model.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class DraftTest {
    private static void reject(NornDraft draft, String key, int row) throws Exception {
        try {
            draft.build();
            throw new AssertionError("Expected " + key);
        } catch (NornDraft.Invalid expected) {
            assert expected.getMessage().equals(key) && expected.row == row;
        }
    }
    @Test
    void roundTripAndValidateDraft() throws Exception {
        Point home = new Point(-1, 100, 0);
        var start = new Norn(UUID.randomUUID(), "示例", "@Name", "女", home, true, 12, List.of(), List.of("Hello!"), true,
                new Excursion(true, 23999, 7, true, new Point(15,100,16), 500));
        var draft = new NornDraft(start);
        assert draft.build().equals(start);
        assert Rules.validate(draft.build()).isEmpty();
        for (int i = 0; i < 32; i++) draft.addStop(home);
        var all = draft.build();
        assert all.route().size() == 32;
        assert Rules.validate(all).isEmpty();
        draft.route.get(28).tick = "00000";
        reject(draft, "duplicate", 28);
        draft = new NornDraft(all);
        draft.tolerance = "0";
        reject(draft, "tolerance", 0);
        draft.tolerance = "128";
        draft.route.get(15).position.x = "-";
        reject(draft, "coordinates", 15);
        draft.route.get(15).position.x = "-12345";
        draft.dialogue.add(" ");
        reject(draft, "line", 1);
        draft.dialogue.set(1,"Test");
        draft.tick = "24000";
        reject(draft, "tick", 0);
        draft.tick = "700";
        draft.radius = "-1";
        reject(draft, "radius", 0);
        draft.radius = "0";
        draft.stay = "24001";
        reject(draft, "stay", 0);
        draft.stay = "0";
        draft.skin = "pack:textures/slim/skin.png";
        assert Rules.validate(draft.build()).isEmpty();

    }
}
