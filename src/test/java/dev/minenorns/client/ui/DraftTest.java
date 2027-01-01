package dev.minenorns.client.ui;

import dev.minenorns.client.ui.NornDraft.Tab;
import dev.minenorns.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static dev.minenorns.model.Ritual.When.*;
import static org.junit.jupiter.api.Assertions.*;

class DraftTest {
    private static final Point HOME = new Point(-1, 100, 0);
    private static final Point MARKET = new Point(3, 100, 2);

    private static void reject(NornDraft draft, Tab tab, String key, int row) {
        var error = assertThrows(NornDraft.Invalid.class, draft::build);
        assertEquals(tab, error.tab);
        assertEquals(key, error.getMessage());
        assertEquals(row, error.row);
    }

    private static Norn existingProfile() {
        return new Norn(UUID.randomUUID(), "Iris", "alex", "Female", HOME, true, 12,
                List.of(new Stop(6000, MARKET, "Market")), List.of("Rye is two emeralds."), true,
                new Excursion(true, 9000, 8, false, MARKET, 200), Scripts.example(HOME), "A baker");
    }

    @Test
    void pinsCanReuseNamedStopsWithoutDependingOnIncompleteFields() {
        var draft = new NornDraft(existingProfile());
        draft.addStop(new Point(5, 100, 5));
        assertEquals(List.of(HOME, MARKET), List.copyOf(draft.places("Home").keySet()));
        assertEquals("Market", draft.places("Home").get(MARKET));
        draft.route.getFirst().position.z = "-";
        assertEquals(List.of(HOME), List.copyOf(draft.places("Home").keySet()));
    }

    @Test
    void addingAndClearingRitualsPreservesTheExistingPlan() throws Exception {
        var original = existingProfile();
        var draft = new NornDraft(original);
        assertEquals(original, draft.build());
        draft.goal = "  Feed the town  ";
        draft.boundary = " Never give away the recipe. ";
        draft.rituals.add(new NornDraft.Habit(new Ritual(" Open the stall ", MORNING, MARKET, true)));
        draft.rituals.add(new NornDraft.Habit(new Ritual("问候邻居", ANYTIME, null, false)));
        var saved = draft.build();
        assertEquals(new Life("Feed the town", "Never give away the recipe.", List.of(
                new Ritual("Open the stall", MORNING, MARKET, true),
                new Ritual("问候邻居", ANYTIME, null, false))), saved.life());
        assertEquals("", Rules.validate(saved));
        var reopened = new NornDraft(saved);
        assertEquals(saved, reopened.build());
        reopened.rituals.removeFirst();
        reopened.rituals.getFirst().purpose = "Visit the mill";
        assertEquals("Visit the mill", reopened.build().life().rituals().getFirst().purpose());
        assertEquals("问候邻居", saved.life().rituals().getLast().purpose());
        reopened.rituals.clear();
        reopened.goal = reopened.boundary = "";
        assertEquals(original, reopened.build());
    }

    @Test
    void clearingThePinAlsoReleasesTheVisitRequirement() throws Exception {
        var draft = new NornDraft(existingProfile());
        var habit = new NornDraft.Habit(new Ritual("Check supplies", AFTERNOON, MARKET, true));
        draft.rituals.add(habit);
        habit.setPlace(HOME);
        assertEquals(new Ritual("Check supplies", AFTERNOON, HOME, true), draft.build().life().rituals().getFirst());
        habit.setPlace(null);
        var unpinned = draft.build();
        assertEquals(new Ritual("Check supplies", AFTERNOON, null, false), unpinned.life().rituals().getFirst());
        assertEquals("", Rules.validate(unpinned));
        habit.setPlace(MARKET);
        assertFalse(draft.build().life().rituals().getFirst().required());
    }

    @Test
    void periodPickerWrapsAndAnUnfinishedRitualOpensTheRightRow() throws Exception {
        var draft = new NornDraft(existingProfile());
        draft.rituals.add(new NornDraft.Habit(new Ritual("Rest", NIGHT, HOME, false)));
        var habit = new NornDraft.Habit(new Ritual(" ", ANYTIME, null, false));
        draft.rituals.add(habit);
        reject(draft, Tab.RITUALS, "purpose", 1);
        habit.purpose = "Ask after the neighbours";
        for (var period : List.of(MORNING, AFTERNOON, EVENING, NIGHT, ANYTIME)) {
            habit.nextPeriod();
            var rituals = draft.build().life().rituals();
            assertEquals(period, rituals.get(1).when());
            assertEquals(NIGHT, rituals.getFirst().when());
        }
    }

    @Test
    void roundTripAndValidateDraft() throws Exception {
        var start = new Norn(UUID.randomUUID(), "示例", "@Name", "女", HOME, true, 12, List.of(), List.of("Hello!"), true,
                new Excursion(true, 23999, 7, true, new Point(15, 100, 16), 500));
        var draft = new NornDraft(start);
        assertEquals(start, draft.build());
        assertEquals("", Rules.validate(draft.build()));
        draft.name = "";
        reject(draft, Tab.PROFILE, "profile", 0);
        draft.name = start.name();
        draft.home.x = "-";
        reject(draft, Tab.ADVANCED, "coordinates", 0);
        draft.home.set(HOME);
        for (int i = 0; i < 32; i++) draft.addStop(HOME);
        draft.route.get(2).place = " General Store ";
        var all = draft.build();
        assertEquals(all, new NornDraft(all).build());
        assertTrue(all.route().stream().anyMatch(stop -> stop.place().equals("General Store")));
        assertEquals(32, all.route().size());
        assertEquals("", Rules.validate(all));
        draft.route.get(28).tick = "00000";
        reject(draft, Tab.ROUTE, "duplicate", 28);
        draft = new NornDraft(all);
        draft.tolerance = "0";
        reject(draft, Tab.ROUTE, "tolerance", 0);
        draft.tolerance = "128";
        draft.route.get(15).position.x = "-";
        reject(draft, Tab.ROUTE, "coordinates", 15);
        draft.route.get(15).position.x = "-12345";
        draft.dialogue.add(" ");
        reject(draft, Tab.DIALOGUE, "line", 1);
        draft.dialogue.set(1, "Test");
        draft.tick = "24000";
        reject(draft, Tab.EVENT, "tick", 0);
        draft.tick = "700";
        draft.radius = "-1";
        reject(draft, Tab.EVENT, "radius", 0);
        draft.radius = "0";
        draft.stay = "24001";
        reject(draft, Tab.EVENT, "stay", 0);
        draft.stay = "0";
        draft.skin = "pack:textures/slim/skin.png";
        draft.tree.replace(List.of(Scripts.create("sequence", 0, HOME)));
        reject(draft, Tab.TREE, "emptyBranch", 0);
        draft.tree.replace(Scripts.example(HOME));
        assertEquals("", Rules.validate(draft.build()));
    }
}
