package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.jev.JevClient.Tool;
import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.AgentTest.*;
import static org.junit.jupiter.api.Assertions.*;

class SurroundingsTest {
    private static final Place OVEN = new Place(Site.HEARTH, new Point(5, 64, 1), SHOP, 6);
    private final Brain body = new Brain();
    private Agent agent = new Agent(IRIS, null, () -> {});
    private final List<List<Tool>> prompts = new ArrayList<>();
    private final List<String> meals = new ArrayList<>();
    private final CompletableFuture<RoleResponse> answer = new CompletableFuture<>();
    private boolean valid = true, offline;

    private Agent.Scene scene(long now, Point here) {
        return new Agent.Scene(now, now, here, false, null, false);
    }

    private Agent.Decision tick(long now, Point here) {
        var world = new Roleplay.World(false, false, action -> false,
                offline ? null : tools -> { prompts.add(tools); return answer; }, line -> fail(),
                key -> false, key -> false, p -> valid, meals::add, true);
        return agent.tick(IRIS, body, scene(now, here), Double.POSITIVE_INFINITY, () -> false,
                Oracle.NONE, Sense.NONE, world);
    }

    private void see(Place place) {
        agent.surroundings(new Surroundings(false, false, 2, List.of(place)));
    }

    @Test void actorChoosesFromRealPlacesWithoutPlayerAndRecordsArrivalOnlyOnceThere() {
        see(OVEN);
        tick(0, HOME);
        var choices = prompts.getFirst();
        assertTrue(choices.stream().anyMatch(t -> t.name().equals("explore_hearth")));
        assertFalse(choices.toString().contains("64"));
        assertTrue(choices.size() <= 10);
        assertFalse(agent.role().accept(OVEN.key(), scene(0, HOME), false, a -> true, true));
        answer.complete(new RoleResponse(OVEN.key(), ""));
        assertEquals(SHOP, tick(5, HOME).step().target());
        assertFalse(agent.memory().remembers(OVEN.label()));
        assertEquals(Agent.Intent.VISIT, tick(25, SHOP).intent());
        assertTrue(agent.memory().remembers(OVEN.label()));
        tick(230, SHOP);
        assertEquals(1, prompts.size());
        String facts = Context.compose(Context.Task.ACT, IRIS, agent, body.state(), scene(230, SHOP),
                new Context.Facts("", "", ""), "");
        assertTrue(facts.contains("animals nearby"));
        assertTrue(facts.contains("cooking"));
        assertTrue(facts.contains("hunger"));
        assertFalse(facts.contains("x="));
    }

    @Test void aReplacementBlockOrAnObstructionCannotRedirectAStaleChoice() {
        see(OVEN);
        tick(0, HOME);
        see(new Place(Site.HEARTH, HOME, HOME, 0));
        answer.complete(new RoleResponse(OVEN.key(), ""));
        assertNotEquals(Agent.Intent.VISIT, tick(10, HOME).intent());
        assertFalse(agent.memory().remembers(OVEN.label()));
        see(OVEN);
        valid = false;
        assertNotEquals(Agent.Intent.VISIT, tick(900, HOME).intent());
    }

    @Test void localInterestUsesTheCharacterAndStopsWhenTheSiteDisappears() {
        offline = true;
        see(OVEN);
        assertEquals(Agent.Intent.VISIT, tick(0, HOME).intent());
        valid = false;
        assertNotEquals(Agent.Intent.VISIT, tick(5, SHOP).intent());
        assertFalse(agent.memory().remembers(OVEN.label()));
        assertTrue(Site.CROPS.matches("我想帮农民收获庄稼"));
        assertTrue(Site.STUDY.matches("Read books"));
    }

    @Test void fieldSketchesMatchInterestsAndNeverImplyHarvestingOrPossession() {
        assertTrue(Site.FIELD.matches("看看地里的幼苗"));
        assertTrue(Site.FLOWERS.matches("野花写生"));
        assertTrue(Site.TREES.matches("sketch tree bark"));
        assertTrue(Site.WATER.matches("paint water reflections"));
        assertTrue(Site.HORSE.matches("牧场里的马儿"));
        assertTrue(Site.OUTLOOK.matches("我想画画，看看风景"));
        assertNotEquals(Site.FIELD.label, Site.CROPS.label);
        assertNotEquals(Site.HORSE.label, Site.STABLE.label);
    }

    @Test void differentSightLinesAreDistinctChoicesButShareOneDescriptionInTheScene() {
        var east = new Place(Site.OUTLOOK, new Point(1289, 65, 42), new Point(1288, 64, 42), 4);
        var west = new Place(Site.OUTLOOK, new Point(1279, 65, 42), new Point(1280, 64, 42), 4);
        assertNotEquals(east.key(), west.key());
        var all = new ArrayList<>(List.of(east, west));
        for (var site : List.of(Site.FLOWERS, Site.TREES, Site.WATER, Site.FIELD, Site.HORSE, Site.STUDY, Site.STABLE))
            all.add(new Place(site, east.source(), east.point(), 3));
        String summary = new Surroundings(false, false, 1, all).summary();
        assertTrue(summary.length() <= 260);
        assertFalse((east.key() + summary).contains("1289"));
        assertEquals(summary.indexOf(east.label()), summary.lastIndexOf(east.label()));
        for (var p : all) assertTrue(summary.contains(p.label()));
    }

    @Test void mealConsumesOneRationAndSurvivesReload() {
        agent = new Agent(IRIS, new Agent.Snapshot(null, 0, 0, null, null,
                new Appetite.Snapshot(60, 0, 0, 0, null, null)), () -> {});
        tick(0, HOME);
        assertTrue(prompts.getFirst().stream().anyMatch(t -> t.name().equals("eat_apple")));
        answer.complete(new RoleResponse("eat_apple", ""));
        assertEquals(Agent.Intent.EAT, tick(10, HOME).intent());
        tick(20, HOME);
        assertEquals(List.of("eat_apple"), meals);
        var gson = new Gson();
        var saved = gson.fromJson(gson.toJson(agent.snapshot()), Agent.Snapshot.class);
        agent = new Agent(IRIS, saved, () -> {});
        assertEquals(20, agent.appetite().hunger());
        assertEquals(1, agent.appetite().snapshot().stock().get(Appetite.Food.APPLE));
        assertTrue(agent.appetite().options().isEmpty());
    }

    @Test void unofferedActionsDoNothingAndOldSavesStartWithNoInventedRelationships() {
        var saved = new Gson().fromJson("{\"fatigue\":14,\"fear\":4}", Agent.Snapshot.class);
        agent = new Agent(IRIS, saved, () -> {});
        assertNull(agent.social().latest());
        assertEquals(14, agent.fatigue());
        tick(0, HOME);
        see(OVEN);
        answer.complete(new RoleResponse(OVEN.key(), ""));
        assertNotEquals(Agent.Intent.VISIT, tick(10, HOME).intent());
        assertTrue(meals.isEmpty());
    }
}
