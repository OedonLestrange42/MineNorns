package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Context;
import dev.minenorns.agent.Dolores;
import dev.minenorns.agent.Deeds;
import dev.minenorns.agent.Surroundings;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Point;
import dev.minenorns.model.Destination;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.item.component.SwingAnimation;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** One server-thread observation. Only strings and numeric answers cross the asynchronous boundary. */
record PhysicalChoices(ServerLevel level, NornEntity actor, Agent.Scene scene, Brain.State state) implements Dolores.Body {
    @Override public List<Destination> destinations() {
        return Roster.of(level).atlas.destinations(actor.profile());
    }
    @Override public boolean askDirections(Destination request) {
        return Directions.ask(level, actor, request);
    }
    @Override public Surroundings resense() { return Perception.sense(level, actor); }

    @Override public Point wander() {
        int range = Math.min(6, actor.norn().tolerance());
        for (int i = 0; i < 8; i++) {
            int x = scene.here().x() + actor.getRandom().nextIntBetweenInclusive(-range, range);
            int z = scene.here().z() + actor.getRandom().nextIntBetweenInclusive(-range, range);
            Point p = Ground.landing(level, new Point(x, scene.here().y(), z));
            if (p != null && p.distance(scene.here()) > 1 && Agent.local(actor.norn(), scene.clock(), p)) return p;
        }
        return null;
    }

    @Override public boolean canAttend(String key) { return actor.presence().canAttend(level, key); }
    @Override public boolean attend(String key) { return actor.presence().attend(level, key); }

    /** Only monsters in vanilla melee reach. Never install a target or start a chase. */
    private Optional<Monster> nearbyHostile() {
        if (!actor.isAlive() || actor.isFrozen() || actor.restingAtNight() || actor.isPassenger()
                || actor.isTalking() || actor.duplex().active()) return Optional.empty();
        return level.getEntitiesOfClass(Monster.class, actor.getBoundingBox().inflate(2), monster -> {
            if ((monster instanceof NeutralMob || monster instanceof Piglin || monster instanceof Spider)
                    && monster.getTarget() == null) return false;
            return monster.isAlive() && !monster.isInvisible() && monster.isAttackable()
                    && !actor.isAlliedTo(monster) && !monster.isAlliedTo(actor) && actor.canAttack(monster)
                    && actor.isWithinMeleeAttackRange(monster)
                    && Perception.loaded(level, actor.blockPosition(), monster.blockPosition())
                    && actor.hasLineOfSight(monster);
        }).stream().min(Comparator.comparingDouble(actor::distanceToSqr));
    }

    @Override public boolean canAttackHostile() { return nearbyHostile().isPresent(); }

    @Override public boolean attackHostile() {
        // A model response may come back after the target moved or disappeared.
        var target = nearbyHostile().orElse(null);
        if (target == null) return false;
        actor.presence().facePeer(target, level.getGameTime(), 12, false);
        actor.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        return actor.doHurtTarget(level, target);
    }

    @Override public boolean valid(Surroundings.Place place) { return Perception.valid(level, actor, place); }
    @Override public boolean observe(Surroundings.Place place) { return actor.presence().observe(level, place); }
    @Override public Optional<Deeds.Result> perform(Deeds.Kind kind, Surroundings.Place place, boolean keepSeed) {
        if (!actor.isAlive() || actor.isFrozen() || actor.isSleeping() || !valid(place)
                || actor.point().distance(place.point()) > 1 || actor.agent().surroundings().danger()
                || !Agent.inside(actor.norn(), scene.clock(), place.point())) return Optional.empty();
        var result = switch (kind) {
            case REAP -> Husbandry.reap(level, actor, place, keepSeed);
            case CLEAR -> Husbandry.clear(level, actor, place);
            case PLANT -> Husbandry.plant(level, actor, place);
            case SOW -> Husbandry.sow(level, actor, place);
            case PAINT -> Sketchbook.draw(level, actor, place);
        };
        if (result.isPresent()) {
            if (kind == Deeds.Kind.PAINT) actor.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
            actor.agent().surroundings(Surroundings.EMPTY);
        }
        return result;
    }
    @Override public void meal(String key) { Meals.show(level, actor, key); }
    @Override public boolean canSpeak() { return Jev.client().available() && Jev.client().roleplay(); }

    @Override public void greet() {
        actor.duplex().receive(scene.person().id(), actor.agent().mind().generation(), scene.now(), "", false, false);
    }

    @Override public CompletableFuture<double[]> ask(String question, List<String> actions) {
        var client = Jev.client();
        if (!client.available()) return CompletableFuture.completedFuture(new double[0]);
        var agent = actor.agent();
        String context = Situation.describe(Context.Task.CHOOSE, level, actor, agent, state, scene, question)
                + "\nGoal: " + agent.want(actor.norn()) + "\nLong-term goal: " + actor.norn().life().goal()
                + "\nPersonal project: " + agent.project()
                + "\nBoundary: " + actor.norn().life().boundary()
                + "\nAppetite: " + agent.appetite().describe() + "\nNearby: " + agent.surroundings().summary();
        return client.decide(context, question, actions);
    }
}
