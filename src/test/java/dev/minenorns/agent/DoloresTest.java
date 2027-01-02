package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Person;
import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class DoloresTest {
    static final Point HOME = new Point(1, 64, 1), PATH = new Point(5, 64, 1);
    static final Norn PROFILE = new Norn(new UUID(1, 2), "Dolores", "alex", "female", HOME, false, 12,
            List.of(), List.of(), true, new Excursion(false, 0, 0, false, HOME, 0), List.of(), "Curious");
    static final Person VISITOR = new Person(new UUID(2, 3), "Player", PATH);
    // Keep the offline path decision independent of a random initial hunger of
    // 44 becoming 45 (a meal candidate) after the first 200 simulated ticks.
    final Agent agent = new Agent(PROFILE, new Agent.Snapshot(null, 0, 0, null, null,
            new Appetite.Snapshot(30, 0, 0, 0, null, java.util.Map.of())), () -> {});
    final Dolores policy = agent.dolores();
    final Body body = new Body();

    static final class Body implements Dolores.Body {
        int calls, meals, greetings;
        boolean hostile, hit;
        int attacks;
        List<String> lastOptions = List.of();
        public boolean canAttackHostile() { return hostile; }
        public boolean attackHostile() { attacks++; return hit; }
        boolean hang, offline, speaking;
        String preferred = "Walk somewhere new nearby";
        CompletableFuture<double[]> answer;

        public Point wander() { return PATH; }
        public boolean canAttend(String key) { return false; }
        public boolean attend(String key) { fail("No such affordance"); return false; }
        public boolean valid(Surroundings.Place place) { return false; }
        public void meal(String key) { meals++; }
        public boolean canSpeak() { return speaking; }
        public void greet() { greetings++; }
        public CompletableFuture<double[]> ask(String question, List<String> actions) {
            lastOptions = actions;
            calls++;
            assertTrue(question.endsWith("?"));
            answer = new CompletableFuture<>();
            if (hang) return answer;
            if (offline) answer.completeExceptionally(new IllegalStateException("offline"));
            else {
                double[] p = new double[actions.size()];
                for (int i = 0; i < actions.size(); i++) if (actions.get(i).startsWith(preferred)) p[i] = 1;
                answer.complete(p);
            }
            return answer;
        }
    }

    private Dolores.Motion tick(long now, Point pos, Person visitor) {
        agent.sync(now, now);
        var scene = new Scene(now, now, pos, false, visitor, true);
        agent.metabolism(scene, false);
        return policy.tick(scene, body, false);
    }

    private void remove(Act act) {
        var changes = policy.snapshot().wires().stream().filter(w -> w.to() == act)
                .map(w -> new NetworkEdit.Change(w.source(), act.name(), w.weight(), null)).toList();
        policy.editNetwork(new NetworkEdit(PROFILE.id(), changes, List.of(), List.of(act.name())));
    }

    @Test
    void removingAnOptionInvalidatesAnInflightVoteAndCancelsAMovingAction() {
        body.hang = true;
        tick(5, HOME, null);
        var answer = body.answer;
        remove(Act.WORK);
        assertTrue(answer.isCancelled());
        body.hang = false;
        assertEquals(PATH, tick(10, HOME, null).goal());
        remove(Act.WANDER);
        assertEquals("IDLE", policy.action());
        assertNull(tick(20, HOME, null).goal());
        assertTrue(policy.snapshot().trials().isEmpty());
    }

    @Test
    void attackIsOptInNeedsRealReachAndLearnsFromTheHitOnly() {
        body.preferred = "Strike";
        body.hostile = true;
        tick(0, HOME, null);
        assertTrue(body.lastOptions.stream().noneMatch(o -> o.startsWith("Strike")));
        assertEquals(0, body.attacks);
        policy.cancel();
        var add = NetworkRules.preset("ATTACK").stream().map(w ->
                new NetworkEdit.Change(w.source(), "ATTACK", null, w.weight())).toList();
        policy.editNetwork(new NetworkEdit(PROFILE.id(), add, List.of("ATTACK"), List.of()));
        assertTrue(new Agent(PROFILE, agent.snapshot(), () -> {}).networkView().nodes().stream()
                .anyMatch(n -> n.id().equals("ATTACK")));
        body.hostile = false;
        tick(5, HOME, null);
        assertTrue(body.lastOptions.stream().noneMatch(o -> o.startsWith("Strike")));
        policy.cancel();
        body.hostile = body.hit = true;
        tick(120, HOME, null);
        assertTrue(body.lastOptions.stream().anyMatch(o -> o.startsWith("Strike")));
        assertEquals(1, body.attacks);
        assertTrue(policy.snapshot().trials().getLast().reward() > 0);
        tick(125, HOME, null);
        assertEquals(1, body.attacks);
        policy.cancel();
        body.hit = false;
        tick(240, HOME, null);
        assertEquals(2, body.attacks);
        assertTrue(policy.snapshot().trials().getLast().reward() < 0);
        remove(Act.ATTACK);
        tick(360, HOME, null);
        assertEquals(2, body.attacks);
        assertTrue(body.lastOptions.stream().noneMatch(o -> o.startsWith("Strike")));
    }

    @Test
    void sleepNeedsPhysicalConfirmationAndIsIdempotentEvenAfterInterruption() {
        assertFalse(Dolores.late(17999));
        assertTrue(Dolores.late(18000));
        assertTrue(Dolores.late(22999));
        assertFalse(Dolores.late(23000));
        assertTrue(Dolores.late(42000));
        body.hang = true;
        tick(17995, HOME, null);
        policy.suspend(18000, false, false);
        assertEquals("SEEK_BED", policy.action());
        assertTrue(body.answer.isCancelled());
        assertEquals(0, policy.snapshot().nights());
        policy.suspend(18005, false, true);
        assertEquals(0, policy.snapshot().nights());
        policy.suspend(18010, true, false);
        assertTrue(agent.networkView().sleeping());
        var reloaded = new Agent(PROFILE, agent.snapshot(), () -> {});
        reloaded.dolores().suspend(18015, true, false);
        assertEquals(1, reloaded.networkView().nights());
        reloaded.dolores().suspend(42000, true, false);
        assertEquals(2, reloaded.networkView().nights());
    }

    @Test
    void pathSuccessAndFailureTrainFromObservedOutcome() {
        assertEquals(PATH, tick(0, HOME, null).goal());
        assertTrue(policy.snapshot().trials().isEmpty());
        tick(40, PATH, null);
        assertTrue(policy.snapshot().trials().getFirst().reward() > 0);
        assertEquals(PATH, tick(120, HOME, null).goal());
        policy.blocked(125);
        var failed = policy.snapshot().trials().getLast();
        assertEquals(Act.WANDER, failed.action());
        assertTrue(failed.reward() < 0);
        assertNull(tick(130, HOME, null).goal());
    }

    @Test
    void timeoutFallsBackAndLateOrSupersededSpeechCannotCommit() {
        body.hang = body.speaking = true;
        tick(5, HOME, VISITOR);
        var request = body.answer;
        assertFalse(request.isDone());
        tick(10, HOME, null);
        assertTrue(request.isCancelled());
        assertEquals(0, body.greetings);
        assertEquals(1, body.calls);
        policy.cancel();
        tick(150, HOME, null);
        assertEquals(PATH, tick(210, HOME, null).goal());
        assertTrue(body.answer.isCancelled());
        body.offline = true;
        body.hang = false;
        policy.cancel();
        assertEquals(PATH, tick(300, HOME, null).goal());
        assertEquals(0, body.greetings);
    }

    @Test
    void foodRequiresStockAndReliefAffectsReplay() {
        var hungry = new Agent(PROFILE, new Agent.Snapshot(null, 0, 0, null, null,
                new Appetite.Snapshot(91, 0, 0, 0, null, java.util.Map.of(Appetite.Food.BREAD, 1))), () -> {});
        hungry.sync(5, 5);
        body.preferred = "Eat";
        var scene = new Scene(5, 5, HOME, false, null, true);
        hungry.metabolism(scene, false);
        hungry.dolores().tick(scene, body, false);
        assertEquals("EAT", hungry.dolores().action());
        assertEquals(41, hungry.appetite().hunger());
        assertEquals(1, body.meals);
        hungry.dolores().tick(new Scene(60, 60, HOME, false, null, true), body, false);
        assertEquals(100, hungry.snapshot().network().trials().getFirst().reward());
        assertEquals(0, hungry.appetite().snapshot().stock().get(Appetite.Food.BREAD));
        assertEquals(1, body.meals);
    }

    @Test
    void freeChoiceStopsWhileListeningOrFrozen() {
        tick(5, HOME, VISITOR);
        assertTrue(policy.listen(new Scene(10, 10, HOME, false, VISITOR, true), null, 100));
        assertTrue(tick(15, HOME, VISITOR).watch());
        assertEquals("LISTEN", policy.action());
        agent.mind().freeze(90);
        assertEquals(Dolores.Motion.STILL, tick(20, HOME, VISITOR));
        assertEquals("FROZEN", policy.action());
        assertNull(policy.listener(30));
        assertEquals(1, body.calls);
        tick(130, HOME, null);
        assertEquals(2, body.calls);
    }
}
