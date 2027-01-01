package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.Deeds.Kind;
import dev.minenorns.agent.Deeds.Result;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.DoloresTest.*;
import static org.junit.jupiter.api.Assertions.*;

class DeedsTest implements Dolores.Body {
    private final Deeds deeds = new Deeds(null, () -> {});
    private static final Place WHEAT = new Place(Site.CROPS, new Point(1,64,2), HOME, 1);
    private static final Place FIELD = new Place(Site.FIELD, WHEAT.source(), HOME, 1);
    private static final Place VIEW = new Place(Site.OUTLOOK, new Point(2,65,1), HOME, 1);
    private boolean denied;
    private int writes;

    private static Scene scene(long t) { return new Scene(t, t, HOME, false, null, false); }
    public Point wander() { return null; }
    public boolean canAttend(String key) { return false; }
    public boolean attend(String key) { return false; }
    public boolean valid(Place p) { return true; }
    public void meal(String key) { fail(); }
    public boolean canSpeak() { return false; }
    public void greet() { fail(); }
    public CompletableFuture<double[]> ask(String q, List<String> options) {
        return CompletableFuture.completedFuture(new double[0]);
    }
    public Optional<Result> perform(Kind kind, Place place, boolean capacity) {
        if (denied || kind == Kind.CLEAR) return Optional.empty();
        writes++;
        return Optional.of(switch (kind) {
            case PAINT -> new Result(kind, HOME, "landscape", 1, false);
            case REAP -> new Result(kind, WHEAT.source(), "wheat", 1, true, capacity);
            case SOW -> new Result(kind, PATH, "wheat", 1, false);
            case PLANT -> new Result(kind, PATH, "dandelion", 1, false);
            case CLEAR -> throw new AssertionError();
        });
    }

    @Test void failureAndDistanceCannotCreateAWorldFactOrSpendAGift() {
        assertTrue(deeds.offerFlower(VISITOR.id()));
        var far = new Scene(0, 0, PATH, false, null, false);
        assertFalse(deeds.finish(far, FIELD, this));
        denied = true;
        assertFalse(deeds.finish(scene(10), FIELD, this));
        assertEquals(0, writes);
        assertEquals("v1|", deeds.evidence(scene(10), HOME, false));
        assertEquals("waiting", deeds.flower(VISITOR.id(), scene(10), HOME));
        denied = false;
        assertTrue(deeds.finish(scene(20), FIELD, this));
        assertEquals(1, writes);
        assertEquals(0, deeds.snapshot().flowers().size());
        assertTrue(deeds.flower(VISITOR.id(), scene(20), HOME).contains("PLANT,0,dandelion,1,0,E"));
        assertEquals("", deeds.flower(new UUID(2, 5), scene(20), HOME));
        assertFalse(deeds.finish(scene(25), FIELD, this));
    }

    @Test void repeatedGiftsDistinguishPlantedFlowersFromThoseStillInThePocket() {
        var second = new UUID(2, 5);
        assertTrue(deeds.offerFlower(VISITOR.id()));
        assertTrue(deeds.offerFlower(second));
        assertTrue(deeds.offerFlower(VISITOR.id()));
        assertTrue(deeds.finish(scene(20), FIELD, this));
        var restored = new Deeds(deeds.snapshot(), () -> {});
        assertEquals("waiting", restored.flower(second, scene(30), HOME));
        assertTrue(restored.flower(VISITOR.id(), scene(30), HOME).startsWith("waiting+v1|PLANT,"));
        assertTrue(restored.finish(scene(40), FIELD, this));
        assertTrue(restored.flower(second, scene(45), HOME).startsWith("v1|PLANT,"));
    }

    @Test void harvestSeedsAreFiniteAndDailyTotalsSurviveEviction() {
        assertFalse(deeds.finish(scene(5), FIELD, this));
        for (int i=1; i<=27; i++) assertTrue(deeds.finish(scene(i*400), WHEAT, this));
        assertEquals(4, deeds.snapshot().seeds());
        assertEquals(24, deeds.snapshot().entries().size());
        for (int i=0; i<4; i++) assertTrue(deeds.finish(scene(12000+i*100), FIELD, this));
        assertFalse(deeds.finish(scene(13000), FIELD, this));
        assertTrue(deeds.evidence(scene(13000), HOME, false).contains("REAP,0,wheat,1,1,H,27"));
        assertTrue(deeds.finish(scene(25000), WHEAT, this));
        assertTrue(deeds.evidence(scene(25001), HOME, false).contains("REAP,0,wheat,1,1,H,1"));
        assertTrue(deeds.evidence(scene(25001), HOME, true).contains("REAP,1,wheat,1,1,H,27"));
    }

    @Test void onlyAnArrivedCompletedProjectCreatesOneDurablePainting() {
        var a = new Agent(PROFILE, null, () -> {});
        a.surroundings(new Surroundings(false, false, 0, List.of(VIEW)));
        for (int t=0; t<165; t+=5) a.dolores().tick(scene(t), this, false);
        assertEquals(0, writes);
        a.dolores().tick(scene(165), this, false);
        assertEquals(1, writes);
        var gson = new Gson();
        var saved = gson.fromJson(gson.toJson(a.snapshot()), Agent.Snapshot.class);
        var loaded = new Agent(PROFILE, saved, () -> {});
        var restored = loaded.dolores().pursuits().deeds();
        assertFalse(restored.finish(scene(2000), VIEW, this));
        assertEquals(1, writes);
        var dialogue = Context.compose(Context.Task.ROLE, PROFILE, loaded, new Brain().state(), scene(2001),
                new Context.Facts("", "", ""), "你画了什么？");
        assertTrue(dialogue.contains("Work log: v1|PAINT,0,landscape,1,0,H,1"), dialogue);
        assertFalse(gson.toJson(loaded.networkView()).contains("landscape,1"));
        var legacy = new Deeds.Snapshot(List.of(), 0, restored.snapshot().entries());
        var migrated = new Deeds(legacy, () -> {});
        migrated.forget();
        var reset = new Deeds(migrated.snapshot(), () -> {});
        assertEquals("v1|", reset.evidence(scene(2100), HOME, false));
        assertFalse(reset.finish(scene(2100), VIEW, this));
        assertTrue(reset.finish(scene(25000), VIEW, this));
        assertEquals(2, writes);
    }

    @Test void oldNotebookLoadsWithEmptySuppliesAndInvalidEventsAreDropped() {
        var old = new Gson().fromJson("{\"effort\":1,\"notes\":[]}", Pursuits.Snapshot.class);
        var work = new Pursuits(PROFILE, old, () -> {});
        assertTrue(work.deeds().snapshot().entries().isEmpty());
        var corrupt = new Deeds.Snapshot(List.of(), -1, List.of(new Deeds.Entry(15, 0,
                new Result(Kind.CLEAR, HOME, "chest", 1, false), 1, null)));
        assertTrue(new Deeds(corrupt, () -> {}).snapshot().entries().isEmpty());
    }
}
