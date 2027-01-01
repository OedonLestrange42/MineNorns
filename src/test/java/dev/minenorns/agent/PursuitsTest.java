package dev.minenorns.agent;

import com.google.gson.Gson;
import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.DoloresTest.*;
import static dev.minenorns.agent.SemanticNetwork.*;
import static org.junit.jupiter.api.Assertions.*;

class PursuitsTest implements Dolores.Body {
    final Place flowers = new Place(Site.FLOWERS, new Point(5, 64, 2), PATH, 4);
    final Place tree = new Place(Site.TREES, new Point(1, 64, 2), HOME, 1);
    final Agent agent = new Agent(PROFILE, null, () -> {});
    boolean visible = true;
    int looks;

    public Point wander() { return null; }
    public boolean canAttend(String key) { return false; }
    public boolean attend(String key) { return false; }
    public boolean valid(Place p) { return visible; }
    public boolean observe(Place p) { looks++; return visible; }
    public void meal(String key) { fail(); }
    public boolean canSpeak() { return false; }
    public void greet() { fail(); }
    public CompletableFuture<double[]> ask(String q, List<String> actions) {
        return CompletableFuture.completedFuture(new double[0]);
    }

    private Scene scene(long tick, Point p) { return new Scene(tick, tick, p, false, null, false); }
    private Dolores.Motion tick(Agent a, long tick, Point p) {
        a.sync(tick, tick);
        return a.dolores().tick(scene(tick, p), this, false);
    }
    private void start() {
        agent.surroundings(new Surroundings(false, false, 0, List.of(flowers)));
        assertEquals(PATH, tick(agent, 0, HOME).goal());
        assertEquals("TRAVEL", agent.networkView().project().stage());
        assertTrue(agent.want(PROFILE).contains("petal"));
        for (int i = 5; i <= 180; i += 5) tick(agent, i, PATH);
        assertEquals(50, agent.networkView().project().percent());
    }

    @Test void visitorCannotEraseWorkOrFinishItByTalking() {
        start();
        agent.observe(VISITOR.id(), VISITOR.name(), Memory.Event.CHAT, "Hi", 181);
        agent.dolores().tick(new Scene(190, 190, PATH, false, VISITOR, true), this, true);
        assertEquals("LISTEN", agent.dolores().action());
        assertEquals(50, agent.networkView().project().percent());
        assertTrue(agent.snapshot().network().trials().isEmpty());
        for (int i = 200; i < 380; i += 5) tick(agent, i, PATH);
        assertEquals(72, looks);
        assertEquals("COMPLETE", agent.networkView().project().stage());
        assertTrue(agent.memory().remembers(flowers.label()));
        assertEquals(1, agent.snapshot().pursuits().notes().size());
        assertEquals(1, agent.snapshot().network().samples());
        assertTrue(agent.project().contains("landscape"));
    }

    @Test void wakingRemembersTheWayEvenIfTheViewChangedButRequiresNewEvidence() {
        start();
        agent.dolores().suspend(18000, true, false);
        var gson = new Gson();
        var restored = new Agent(PROFILE, gson.fromJson(gson.toJson(agent.snapshot()), Agent.Snapshot.class), () -> {});
        assertTrue(restored.dolores().pursuits().interrupted(true).contains("花瓣"));
        visible = false;
        assertEquals(PATH, tick(restored, 23000, HOME).goal());
        assertEquals(PATH, tick(restored, 23040, new Point(4, 64, 1)).goal());
        assertEquals(50, restored.networkView().project().percent());
        tick(restored, 23050, PATH);
        assertTrue(restored.snapshot().pursuits().notes().isEmpty());
        assertFalse(restored.memory().remembers(flowers.label()));
        assertNull(restored.networkView().project());
        assertTrue(restored.dolores().pursuits().interrupted(false).contains("petal"));
        assertTrue(restored.snapshot().network().trials().getFirst().reward() < 0);
    }

    @Test void eligibleRestRequiresActualFatigueAndVisitorsCompeteForAttention() {
        assertTrue(agent.dolores().willing(VISITOR.id(), 0));
        start();
        agent.observe(VISITOR.id(), VISITOR.name(), Memory.Event.CHAT, "Wait", 180);
        assertFalse(agent.dolores().willing(VISITOR.id(), 180));
        assertTrue(agent.networkView().nodes().stream().anyMatch(n ->
                n.id().equals("REST") && n.formula().contains("inactive")));
    }

    @Test void seriesNeedsDistinctObservationsAndResetErasesPrivateNotes() {
        var p = agent.dolores().pursuits();
        int t = 0;
        for (var place : List.of(flowers, flowers, tree)) {
            p.begin(place);
            while (p.active()) p.attend(scene(t += 5, place.point()));
        }
        assertEquals(3, p.snapshot().notes().size());
        assertEquals(2, p.snapshot().study().size());
        agent.surroundings(new Surroundings(false, false, 0, List.of(tree, flowers)));
        assertNull(p.propose(scene(t, HOME), agent, this::valid));
        agent.reset();
        assertTrue(p.snapshot().notes().isEmpty());
        assertTrue(agent.project().isEmpty());
    }

    @Test void preserveVersionOneLearningWithNewChannels() {
        var graph = new SemanticNetwork(null, () -> {});
        graph.record(graph.choose(Map.of(Cue.FATIGUE, .73), List.of(Act.REST), new double[0]), .78);
        var saved = graph.snapshot();
        var trial = saved.trials().getFirst();
        var old = new Snapshot(1, saved.wires().stream().filter(w -> !w.source().equals("purpose")).toList(),
                List.of(new Trial(trial.action(), trial.inputs().subList(0, Cue.PURPOSE.ordinal()),
                        trial.probability(), trial.reward())), 4, 3, 2, 1, 1, 131);
        var upgrade = new SemanticNetwork(old, () -> {}).snapshot();
        assertEquals(3, upgrade.format());
        assertEquals(131, upgrade.samples());
        assertEquals(4, upgrade.lastNight());
        assertEquals(saved.trials(), upgrade.trials());
        assertTrue(upgrade.wires().containsAll(saved.wires()));
    }

    @Test void aVisitorsStoryGiftAndActualUtterancesArePrivateAndNotInstructions() {
        agent.sync(0, 0);
        var id = VISITOR.id();
        agent.observe(id, "P", Memory.Event.CHAT, "我叫阿槐，昨天遗失了父亲的怀表。", 100);
        agent.observe(id, "P", Memory.Event.GIFT, "apple", 120);
        agent.mind().answered(id, 125, "想去哪？", "我正想看看那棵树。");
        for (int i = 0; i < 6; i++) agent.observe(id, "P", Memory.Event.CHAT, "你喜欢" + i + "吗？", 130 + i);
        var stranger = new Agent.Person(UUID.randomUUID(), "Someone", HOME);
        for (var who : List.of(VISITOR, stranger)) {
            var ctx = Context.compose(Context.Task.ROLE, PROFILE, agent, new Brain().state(),
                    new Scene(150, 150, HOME, false, who, true), new Context.Facts("", "", ""), "我弄丢了什么？");
            for (String word : List.of("Introduced as: 阿槐", "怀表", "Gift received: apple", "那棵树"))
                assertEquals(who == VISITOR, ctx.contains(word), ctx);
        }
        assertFalse(new Gson().toJson(agent.networkView()).contains("阿槐"));
    }
}
