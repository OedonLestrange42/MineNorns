package dev.minenorns.agent;

import dev.minenorns.agent.PeerDialogue.Invitation;
import dev.minenorns.agent.SocialLife.Plan;
import dev.minenorns.jev.JevClient.PeerRequest;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/** One non-blocking conversation per dimension. Only the level thread may commit a turn. */
public final class Society {
    public record Resident(Norn npc, Agent agent, Agent.Scene scene, boolean ticking, boolean free) {
        public UUID id() { return npc.id(); }
        SocialLife social() { return agent.social(); }
        boolean inside(Point p) { return Agent.inside(npc, scene.clock(), p); }
        boolean available() {
            return free && npc.alive() && !agent.mind().frozen() && agent.mind().impulse() == null
                    && agent.fear() < 50 && agent.fatigue() < 90 && (!ticking || !agent.surroundings().danger())
                    && social().available(scene.now()) && inside(scene.here()) && agent.role().canSocial(scene);
        }
    }

    public interface World {
        boolean visible(Resident a, Resident b);
        boolean safe(Resident a, Point target, Surroundings.Place landmark);
        void say(Resident speaker, Resident listener, String line);
        default void greet(Resident a, Resident b) {}
        CompletableFuture<RoleResponse> ask(PeerRequest request);
    }

    private record Participant(UUID id, Agent agent, long generation, boolean ticking, Plan agreement) {
        Participant(Resident a) { this(a.id(), a.agent(), a.agent().mind().generation(), a.ticking(), a.social().plan()); }
        boolean current(Resident a) {
            return a != null && a.agent() == agent && agent.mind().generation() == generation
                    && ticking == a.ticking() && a.available() && a.social().plan() == agreement;
        }
    }

    private record Turn(Participant first, Participant second, List<Invitation> offers, Invitation proposed,
                        PeerRequest request, CompletableFuture<RoleResponse> answer, long start, long earliest) {}
    private Turn turn;
    private record Reflection(Participant who, long started, CompletableFuture<String> answer) {}
    private Reflection reflection;
    private long nextReflection;
    private long next;
    private int round;

    public void tick(long now, List<Resident> people, World world) {
        tick(now, people, world, null);
    }

    public void tick(long now, List<Resident> people, World world,
                     BiFunction<String, String, CompletableFuture<String>> reflect) {
        var byId = new LinkedHashMap<UUID, Resident>();
        for (var person : people) byId.put(person.id(), person);
        for (var person : people) if (person.social().plan() != null) meet(now, person, byId, world);
        if (turn != null) advance(now, byId, world);
        else if (now >= next && people.size() >= 2) begin(now, people, world);
        if (reflection != null) {
            var who = reflection.who();
            var future = reflection.answer();
            if (!who.current(byId.get(who.id())) || who.agent().social().busy(now)
                    || now - reflection.started() > 160) future.cancel(false);
            else if (!future.isDone()) return;
            else if (!future.isCompletedExceptionally()) who.agent().adopt(future.join(), now);
            reflection = null;
        }
        // Keep model traffic low. Only actors with fresh observations may form a new aim.
        if (turn != null || reflect == null || now < nextReflection) return;
        nextReflection = now + 100;
        for (var person : people) {
            var agent = person.agent();
            if (!person.ticking() || !agent.canReflect(now) || agent.surroundings() == Surroundings.EMPTY
                    || person.social().busy(now) || person.social().plan() != null || !person.available()) continue;
            agent.reflecting(now);
            reflection = new Reflection(new Participant(person), now,
                    reflect.apply(agent.role().persona(), PeerDialogue.state(person, null)));
            break;
        }
    }

    private boolean together(Resident a, Resident b, World world) {
        if (a.ticking() != b.ticking()) return false;
        double distance = a.scene().here().distance(b.scene().here());
        if (a.ticking()) return distance <= 9 && world.visible(a, b);
        // Between chunk ticks only use saved positions. Never query terrain or invent movement.
        return distance <= 6 && Math.abs(a.scene().here().y() - b.scene().here().y()) <= 1;
    }

    private void begin(long now, List<Resident> people, World world) {
        next = now + 40;
        var pool = people.stream().filter(a -> (!a.ticking() || a.social().plan() == null)
                && a.social().ready(now) && a.available()).toList();
        if (pool.size() < 2) return;
        Resident first = null, second = null;
        int best = Integer.MIN_VALUE;
        // Rotate the starting speaker. Prefer new encounters and shared interests as well as old friends.
        int offset = Math.floorMod(round++, pool.size());
        for (int i = 0; i < pool.size(); i++) {
            var a = pool.get((i + offset) % pool.size());
            for (int j = i + 1; j < pool.size(); j++) {
                var b = pool.get((j + offset) % pool.size());
                if (a.social().plan() != null && !a.social().plan().partner().equals(b.id())
                        || b.social().plan() != null && !b.social().plan().partner().equals(a.id())) continue;
                if (!together(a, b, world)) continue;
                var bond = a.social().bond(b.id());
                int score = a.agent().traits().sociability() + b.agent().traits().sociability() / 2
                        + (bond == null ? 15 : Math.min(25, bond.trust()) - (now - bond.last() < 2400 ? 25 : 0))
                        + 10 * PeerDialogue.overlap(a.npc().life().goal(), b.npc().life().goal()) - i * 3;
                if (score > best) {
                    best = score;
                    first = a;
                    second = b;
                }
            }
        }
        if (first == null) return;
        var offers = first.social().plan() == null ? PeerDialogue.places(first, second, world) : List.<Invitation>of();
        var request = PeerDialogue.request(first, second, "", PeerDialogue.opening(offers));
        hold(first, second, now, 20);
        turn = new Turn(new Participant(first), new Participant(second), offers, null,
                request, world.ask(request), now, now);
        next = now + 100;
    }

    private void hold(Resident a, Resident b, long now, int ticks) {
        a.social().hold(now, ticks, null);
        b.social().hold(now, ticks, null);
    }

    private void drop(long now) {
        turn.answer().cancel(false);
        for (var who : List.of(turn.first(), turn.second())) {
            who.agent().social().release();
            who.agent().social().cooldown(now);
        }
        turn = null;
    }

    private void advance(long now, Map<UUID, Resident> residents, World world) {
        var a = residents.get(turn.first().id());
        var b = residents.get(turn.second().id());
        if (!turn.first().current(a) || !turn.second().current(b) || !together(a, b, world)) {
            drop(now);
            return;
        }
        hold(a, b, now, 20);
        var future = turn.answer();
        if (now < turn.earliest() || !future.isDone() && now - turn.start() < 160) return;
        boolean opening = turn.request().message().isEmpty();
        var proposed = turn.proposed();
        RoleResponse answer;
        if (!future.isDone() || future.isCompletedExceptionally()) {
            future.cancel(false);
            answer = opening ? PeerDialogue.localOpening(a, b, turn.offers()) : PeerDialogue.localReply(b, a, proposed);
        } else answer = future.join();
        if (answer == null || turn.request().choices().stream().noneMatch(t -> t.name().equals(answer.tool()))
                || answer.tool().equals("pass") || answer.text() == null || answer.text().isBlank()) {
            drop(now);
            return;
        }
        if (opening && answer.tool().startsWith("invite_"))
            proposed = turn.offers().get(Integer.parseInt(answer.tool().substring(7)));
        if (proposed != null && !proposed.valid(a, b, world)) {
            drop(now);
            return;
        }
        if (opening) {
            if (a.ticking()) world.say(a, b, answer.text());
            var request = PeerDialogue.request(b, a, answer.text(), PeerDialogue.answers(proposed));
            turn = new Turn(turn.first(), turn.second(), turn.offers(), proposed, request,
                    world.ask(request), now, now + 40);
            return;
        }
        if (a.ticking()) world.say(b, a, answer.text());
        boolean yes = answer.tool().equals("accept");
        String event = proposed == null ? "Talked together" :
                (yes ? "Agreed to meet at " : "Declined a meeting at ") + proposed.label();
        a.social().exchanged(b.npc(), answer.text(), event, yes ? plan(b, proposed, now) : null, now);
        b.social().exchanged(a.npc(), turn.request().message(), event, yes ? plan(a, proposed, now) : null, now);
        hold(a, b, now, 50);
        turn = null;
    }

    private static Plan plan(Resident partner, Invitation offer, long now) {
        return new Plan(partner.id(), offer.label(), offer.target(), now + 100, now + 24000, offer.landmark());
    }

    private void meet(long now, Resident a, Map<UUID, Resident> residents, World world) {
        var plan = a.social().plan();
        var b = residents.get(plan.partner());
        if (b == null || b == a || !plan.matches(a.id(), b.social().plan())) {
            a.social().end(false, now);
            return;
        }
        if (a.id().compareTo(b.id()) > 0) return;
        if (now >= plan.expires() || !a.npc().alive() || !b.npc().alive()) {
            a.social().end(false, now);
            b.social().end(false, now);
            return;
        }
        if (now < plan.ready() || !a.ticking() || !b.ticking() || !a.available() || !b.available()
                || !a.inside(plan.target()) || !b.inside(plan.target())) return;
        if (!world.safe(a, plan.target(), plan.landmark())) {
            a.social().end(false, now);
            b.social().end(false, now);
            return;
        }
        if (a.scene().here().distance(plan.target()) <= 1.5 && b.scene().here().distance(plan.target()) <= 1.5
                && together(a, b, world)) {
            a.social().end(true, now);
            b.social().end(true, now);
            world.greet(a, b);
            hold(a, b, now, 80);
        } else {
            a.social().hold(now, 20, plan.target());
            b.social().hold(now, 20, plan.target());
        }
    }
}
