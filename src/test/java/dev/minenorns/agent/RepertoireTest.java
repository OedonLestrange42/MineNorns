package dev.minenorns.agent;

import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;
import dev.minenorns.model.Scripts;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static dev.minenorns.agent.AgentTest.*;
import static org.junit.jupiter.api.Assertions.*;

class RepertoireTest {
    private static final String RYE = "minecraft:honey_bottle|Rye Whiskey";
    private static final String TIN = "minecraft:iron_nugget|Tin Can";
    private static final String OLD_LINE = "What can I get you, stranger?";

    private static Repertoire compile(List<ScriptNode> tree) {
        return Repertoire.of(new Norn(IRIS.id(), IRIS.name(), "alex", "Female", HOME, false, 100,
                List.of(), List.of(OLD_LINE), true, IRIS.event(), tree, IRIS.backstory()));
    }

    private static Repertoire compile(ScriptNode... nodes) {
        assertEquals("", Scripts.validate(List.of(nodes)));
        return compile(List.of(nodes));
    }

    private static ScriptNode node(String kind, int depth) {
        return Scripts.create(kind, depth, SHOP);
    }

    private static ScriptNode text(String kind, int depth, String text) {
        return new ScriptNode(kind, depth, node(kind, depth).value(), null, text);
    }

    @Test void compilesRoundTripFromTheAuthoredRouteWithoutAnySpeechOrSpeechDelays() {
        var ranch = new Point(1, 64, 132);
        var rep = compile(node("priority", 0), node("sequence", 1),
                text("heard", 2, "Offer to see her home or ride back to the ranch|home|ranch|ride"),
                text("emote", 2, "face"), node("say", 2), node("wait", 2),
                node("walk", 2), node("mount", 2), node("say", 2), node("wait", 2),
                new ScriptNode("walk", 2, 0, ranch), new ScriptNode("wait", 2, 300, null),
                node("walk", 2), node("dismount", 2), new ScriptNode("walk", 2, 0, HOME));
        assertEquals(1, rep.actions().size());
        var ride = rep.actions().getFirst();
        assertEquals("ride_home", ride.name());
        assertTrue(ride.conversational());
        assertFalse(ride.ambient());
        assertEquals(List.of("walk", "mount", "walk", "wait", "walk", "dismount", "walk"),
                ride.steps().stream().map(ScriptNode::kind).toList());
        assertTrue(ride.steps().stream().allMatch(n -> n.depth() == 1));
        assertEquals(ranch, ride.steps().get(2).point());
        assertEquals(300, ride.steps().get(3).value());
        assertTrue(rep.guidance().contains("escort"));
        assertFalse(rep.guidance().contains("132"));
        assertFalse(rep.guidance().contains(OLD_LINE));
    }

    @Test void serviceAndSupplyDropsRequireTheExactPropsAndKeepSeparateCooldowns() {
        var tree = List.of(node("priority", 0),
                node("sequence", 1), text("heard", 2, "Pour the whiskey|pour"), text("emote", 2, "face"),
                node("say", 2), text("hold", 2, RYE), text("emote", 2, "swing"),
                text("drop", 2, RYE), text("hold", 2, "minecraft:glass_bottle"), node("wait", 2),
                node("sequence", 1), node("nearby", 2), new ScriptNode("cooldown", 2, 3200, null, "30"),
                text("hold", 2, "minecraft:bundle"), node("walk", 2), text("drop", 2, TIN),
                text("hold", 2, "empty"), node("wait", 2));
        assertEquals("", Scripts.validate(tree));
        var actions = compile(tree).actions();
        assertEquals(List.of("serve_drink", "carry_supplies"), actions.stream().map(Repertoire.Action::name).toList());
        assertTrue(actions.getFirst().conversational());
        assertFalse(actions.getFirst().ambient());
        assertEquals(200, actions.getFirst().cooldownTicks());
        assertFalse(actions.getLast().conversational());
        assertTrue(actions.getLast().ambient());
        assertEquals(3200, actions.getLast().cooldownTicks());
        var forged = tree.stream().map(n -> n.kind().equals("drop")
                ? text("drop", n.depth(), "minecraft:diamond|Tin Can") : n).toList();
        assertTrue(compile(forged).actions().isEmpty());
    }

    @Test void nestedScenesOfferGuidanceButCannotBypassOuterGuards() {
        var rep = compile(node("sequence", 0), node("rain", 1), text("sense", 1, "A hungry traveler"),
                text("choose", 1, "How could I help?"), text("sequence", 2, "Check the bakery"),
                node("walk", 3), node("wait", 3), node("sequence", 2), node("say", 3));
        assertTrue(rep.actions().isEmpty());
        for (String hint : List.of("rain", "hungry traveler", "Check the bakery", "How could I help?"))
            assertTrue(rep.guidance().contains(hint), rep.guidance());
        assertFalse(rep.guidance().contains(OLD_LINE));
        assertTrue(compile(node("sequence", 0), text("player_item", 1, "Ticket"), node("walk", 1)).actions().isEmpty());
        assertTrue(compile(node("sequence", 0), node("walk", 1), text("emote", 1, "approach")).actions().isEmpty());
    }

    @Test void keepsDaytimeWorkAndNormalWalkSeparateFromMountedPatrol() {
        var rep = compile(node("priority", 0),
                node("sequence", 1), new ScriptNode("after", 2, 3100, null), node("before", 2),
                new ScriptNode("cooldown", 2, 1400, null), text("hold", 2, "minecraft:map"),
                node("walk", 2), node("wait", 2), text("hold", 2, "empty"),
                node("sequence", 1), new ScriptNode("after", 2, 13500, null), node("home", 2), node("wait", 2),
                node("sequence", 1), node("walk", 2), node("wait", 2),
                node("sequence", 1), node("walk", 2));
        assertEquals(List.of("work", "evening_rest", "walk_route"),
                rep.actions().stream().map(Repertoire.Action::name).toList());
        assertEquals(1400, rep.actions().getFirst().cooldownTicks());
        assertTrue(rep.guidance().contains("map"));
        assertTrue(rep.actions().stream().allMatch(Repertoire.Action::ambient));
        assertTrue(rep.actions().getLast().conversational());
        var rider = compile(node("sequence", 0), node("mount", 1), node("walk", 1), node("wait", 1));
        assertEquals("ride_patrol", rider.actions().getFirst().name());
    }

    @Test void invalidTreesFailClosedAndGuidanceIsBounded() {
        assertTrue(compile(List.of(node("sequence", 0))).actions().isEmpty());
        assertTrue(compile(List.of()).guidance().isEmpty());
        var tree = new ArrayList<ScriptNode>();
        tree.add(node("priority", 0));
        for (int i = 0; i < 20; i++) {
            tree.add(text("sequence", 1, "routine " + i + "🍎".repeat(45)));
            tree.add(node("walk", 2));
        }
        assertEquals("", Scripts.validate(tree));
        var rep = compile(tree);
        assertEquals(1, rep.actions().size());
        assertTrue(rep.guidance().length() <= 760);
        assertFalse(rep.guidance().codePoints().anyMatch(c -> Character.getType(c) == Character.SURROGATE));
    }

    @Test void namedAlternativesKeepTheirOwnDestinationsAndTimeWindows() {
        var rep = compile(node("priority", 0),
                text("sequence", 1, "Inspect the ovens"), new ScriptNode("before", 2, 6000, null), node("walk", 2),
                text("sequence", 1, "Check the garden"), new ScriptNode("after", 2, 6000, null),
                new ScriptNode("walk", 2, 0, HOME));
        assertEquals(2, rep.actions().size());
        var ovens = rep.actions().getFirst();
        var garden = rep.actions().getLast();
        assertEquals("work", ovens.name());
        assertEquals("work_4", garden.name());
        assertTrue(garden.description().contains("Check the garden"));
        assertTrue(ovens.open(5999));
        assertFalse(ovens.open(6000));
        assertFalse(garden.open(5999));
        assertTrue(garden.open(30000));
        assertEquals(HOME, garden.steps().getFirst().point());
    }
}
