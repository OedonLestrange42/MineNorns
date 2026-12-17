package dev.minenorns.brain;

import dev.minenorns.model.Excursion;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Stop;

import java.util.Map;
import java.util.function.BooleanSupplier;

import static dev.minenorns.brain.Node.*;
import static dev.minenorns.brain.Node.Status.*;

/** One instance per NPC. The game adapter handles pathfinding and teleports. */
public final class Brain {
    public enum Action { IDLE, WALK, WANDER, CORRECT }
    public enum Phase { ROUTINE, TO_HOME, OUTBOUND, VISIT, RETURN, FREE, DEAD }
    public record Impulse(Kind kind, Point target) {
        public enum Kind { PAUSE, APPROACH, AVOID }
    }
    public record Effect(String kind, String arg, int value) {}
    /** line is a one-based dialogue index, or zero when there is nothing to say. */
    public record Step(Action action, Point target, Phase phase, int line, Effect effect) {
        public Step(Action action, Point target, Phase phase) {
            this(action, target, phase, 0, null);
        }

        public Step(Action action, Point target, Phase phase, int line) {
            this(action, target, phase, line, null);
        }
    }

    /** A zero-length leg confines an arrived NPC to the tolerance around its anchor. */
    public record Leg(Point start, Point target, double bestDistance, long progressTick) {}

    /** Memory for a visual tree. Deadlines and heard timestamps use simulation ticks. */
    public record ScriptState(
            int index,
            long until,
            long speechAfter,
            Long consumedHeardTick,
            Long listenStartHeardTick,
            Long listenHandledHeardTick,
            int listenStep,
            Map<Integer, Long> cooldowns) {
        public ScriptState {
            cooldowns = cooldowns == null || cooldowns.isEmpty() ? Map.of() : Map.copyOf(cooldowns);
        }

        public ScriptState(int index, long until, long speechAfter) {
            this(index, until, speechAfter, null, null, null, 0, Map.of());
        }
    }

    /** Old saves have no script state. An absent leg means navigation hasn't started. */
    public record State(Phase phase, long eventDay, long visitUntil, Leg leg, ScriptState script) {
        public State(Phase phase, long eventDay, long visitUntil, Leg leg) {
            this(phase, eventDay, visitUntil, leg, null);
        }

        public int activeNode() {
            return script == null ? -1 : script.index();
        }
    }

    public static final int DAY_TICKS = 24_000;
    public static final int STALL_TICKS = 200;
    private static final double ARRIVAL = 1.0;

    private static final Node<Frame> ROOT = selector(
            sequence(condition(f -> !f.npc.alive()), Frame::dead),
            sequence(condition(f -> f.npc.determined()), selector(
                    sequence(condition(Frame::offCourse), Frame::correct),
                    sequence(Frame::startOrResume, Frame::reachHome, Frame::headOut, Frame::visit, Frame::rejoin)
            )),
            Frame::impulse,
            Frame::runScript,
            Frame::routine
    );

    private State state;

    public Brain() {
        this(null);
    }

    public Brain(State saved) {
        state = saved == null ? new State(Phase.ROUTINE, Long.MIN_VALUE, 0, null) : saved;
    }

    public State state() {
        return state;
    }

    /** Discard running actions on edits without granting a second event that day. */
    public void reset() {
        state = new State(Phase.ROUTINE, state.eventDay(), 0, null);
    }

    /** Compatibility overload for adapters reporting only whether a player is in range. */
    public Step tick(Norn npc, Point position, long dayTime, long gameTime, boolean playerNear, boolean raining) {
        return tick(npc, position, dayTime, gameTime, playerNear ? 0.0 : Double.POSITIVE_INFINITY, raining);
    }

    public Step tick(Norn npc, Point position, long dayTime, long gameTime, double nearestPlayerDistance,
                     boolean raining) {
        return tick(npc, position, dayTime, gameTime, nearestPlayerDistance, raining, () -> true);
    }

    /**
     * dayTime is the absolute daylight clock, gameTime the monotonic simulation clock.
     * Pass positive infinity when no player is nearby. The hook only gates new trips.
     */
    public Step tick(Norn npc, Point position, long dayTime, long gameTime, double nearestPlayerDistance,
                     boolean raining, BooleanSupplier allowExcursion) {
        return tick(npc, position, dayTime, gameTime, nearestPlayerDistance, raining, allowExcursion, Oracle.NONE, null);
    }

    public Step tick(Norn npc, Point position, long dayTime, long gameTime, double nearestPlayerDistance,
                     boolean raining, BooleanSupplier allowExcursion, Oracle oracle, Impulse impulse) {
        return tick(npc, position, dayTime, gameTime, nearestPlayerDistance, raining, allowExcursion,
                oracle, impulse, Sense.NONE);
    }

    public Step tick(Norn npc, Point position, long dayTime, long gameTime, double nearestPlayerDistance,
                     boolean raining, BooleanSupplier allowExcursion, Oracle oracle, Impulse impulse, Sense sense) {
        Frame frame = new Frame(npc, position, dayTime, gameTime, nearestPlayerDistance, raining, allowExcursion,
                oracle == null ? Oracle.NONE : oracle, impulse, sense == null ? Sense.NONE : sense, state);
        ROOT.tick(frame);
        state = new State(frame.phase, frame.eventDay, frame.visitUntil, frame.leg, frame.script);
        return new Step(frame.action, frame.target, frame.phase, frame.line, frame.effect);
    }

    /** Stops are sorted by departure tick. Dawn starts a fresh route at home. */
    public static Point scheduled(Norn npc, long dayTime) {
        int tick = Math.floorMod(dayTime, DAY_TICKS);
        Point target = npc.home();
        for (Stop stop : npc.route()) {
            if (stop.tick() > tick) break;
            target = stop.point();
        }
        return target;
    }

    static final class Frame {
        final Norn npc;
        final Point position, scheduled;
        final long dayTime, now;
        final double nearestPlayerDistance;
        final boolean raining;
        final BooleanSupplier allowExcursion;
        final Oracle oracle;
        final Impulse pendingImpulse;
        final Sense sense;
        Phase phase;
        long eventDay, visitUntil;
        Leg leg;
        ScriptState script;
        int line;
        Effect effect;
        Action action;
        Point target;

        Frame(Norn npc, Point position, long dayTime, long now, double nearestPlayerDistance,
              boolean raining, BooleanSupplier allowExcursion, Oracle oracle, Impulse impulse, Sense sense, State state) {
            this.npc = npc;
            this.position = position;
            this.scheduled = scheduled(npc, dayTime);
            this.dayTime = dayTime;
            this.now = now;
            this.nearestPlayerDistance = nearestPlayerDistance;
            this.raining = raining;
            this.allowExcursion = allowExcursion;
            this.oracle = oracle;
            this.pendingImpulse = impulse;
            this.sense = sense;
            phase = state.phase();
            eventDay = state.eventDay();
            visitUntil = state.visitUntil();
            leg = state.leg();
            script = state.script();
        }

        Status dead() {
            phase = Phase.DEAD;
            action = Action.IDLE;
            target = position;
            visitUntil = 0;
            leg = null;
            script = null;
            return SUCCESS;
        }

        boolean offCourse() {
            // Validate the old leg BEFORE accepting a new route stop or event.
            // A schedule transition must not legitimize an unrelated displacement.
            int tolerance = npc.tolerance();
            double arrival = sense.riding() ? 2.2 : ARRIVAL;
            if (leg == null) return distanceToLeg(position, npc.home(), scheduled) > tolerance;
            double remaining = position.distance(leg.target());
            if (remaining <= arrival) return false;
            if (remaining > leg.bestDistance() + tolerance
                    || distanceToLeg(position, leg.start(), leg.target()) > tolerance) return true;
            return leg.bestDistance() > arrival && remaining >= leg.bestDistance()
                    && now - leg.progressTick() >= STALL_TICKS;
        }

        Status correct() {
            phase = Phase.ROUTINE;
            script = null;
            visitUntil = 0;
            action = Action.CORRECT;
            target = scheduled;
            leg = new Leg(target, target, 0, now);
            return SUCCESS;
        }

        Status startOrResume() {
            Excursion event = npc.event();
            if (!event.enabled()) return FAILURE;
            if (phase == Phase.TO_HOME || phase == Phase.OUTBOUND || phase == Phase.VISIT || phase == Phase.RETURN)
                return SUCCESS;
            long day = Math.floorDiv(dayTime, DAY_TICKS);
            if (eventDay == day || Math.floorMod(dayTime, DAY_TICKS) < event.tick()
                    || (event.radius() > 0 && nearestPlayerDistance > event.radius())
                    || (event.rain() && !raining) || !allowExcursion.getAsBoolean()) return FAILURE;
            // Latch on unlock, so losing proximity or weather won't interrupt the trip.
            eventDay = day;
            script = null;
            phase = Phase.TO_HOME;
            return SUCCESS;
        }

        Status reachHome() {
            if (phase != Phase.TO_HOME) return SUCCESS;
            if (move(npc.home()) == RUNNING) return RUNNING;
            phase = Phase.OUTBOUND;
            return SUCCESS;
        }

        Status headOut() {
            if (phase != Phase.OUTBOUND) return SUCCESS;
            if (move(npc.event().destination()) == RUNNING) return RUNNING;
            phase = Phase.VISIT;
            visitUntil = now + npc.event().stay();
            return SUCCESS;
        }

        Status visit() {
            if (phase != Phase.VISIT) return SUCCESS;
            if (now < visitUntil) {
                move(npc.event().destination());
                return RUNNING;
            }
            visitUntil = 0;
            phase = Phase.RETURN;
            return SUCCESS;
        }

        Status rejoin() {
            if (move(scheduled) == RUNNING) return RUNNING;
            phase = Phase.ROUTINE;
            return SUCCESS;
        }

        Status impulse() {
            if (pendingImpulse == null) return FAILURE;
            if (npc.determined() && straying()) return FAILURE;
            phase = npc.determined() ? Phase.ROUTINE : Phase.FREE;
            visitUntil = 0;
            if (pendingImpulse.kind() == Impulse.Kind.PAUSE || pendingImpulse.target() == null
                    || position.distance(pendingImpulse.target()) <= 2.0) {
                action = Action.IDLE;
                target = position;
            } else {
                action = Action.WALK;
                target = pendingImpulse.target();
            }
            if (!npc.determined()) leg = null;
            return RUNNING;
        }

        private boolean straying() {
            double limit = npc.tolerance() / 2.0;
            return leg == null
                    ? distanceToLeg(position, npc.home(), scheduled) > limit
                    : distanceToLeg(position, leg.start(), leg.target()) > limit;
        }

        Status runScript() {
            phase = npc.determined() ? Phase.ROUTINE : Phase.FREE;
            visitUntil = 0;
            if (npc.tree().isEmpty()) {
                script = null;
                return FAILURE;
            }
            return new ScriptRunner(this).tick();
        }

        Status routine() {
            if (npc.determined()) return move(scheduled);
            wander();
            return SUCCESS;
        }

        void wander() {
            action = Action.WANDER;
            target = position;
            leg = null;
        }

        void hold() {
            // A wait can interrupt a route between stops. Keep a stable anchor
            // throughout the wait so repeated pushes can't redefine the route.
            if (npc.determined()) {
                move(leg != null && leg.start().equals(leg.target()) ? leg.target() : position);
            } else {
                action = Action.IDLE;
                target = position;
                leg = null;
            }
        }

        Status move(Point goal) {
            target = goal;
            double arrival = sense.riding() ? 2.2 : ARRIVAL;
            double distance = position.distance(goal);
            if (distance <= arrival) {
                action = Action.IDLE;
                // Collapse the corridor so that drifting back along it isn't legal.
                if (leg == null || leg.bestDistance() > 0 || !goal.equals(leg.target()))
                    leg = new Leg(goal, goal, 0, now);
                return SUCCESS;
            }
            action = Action.WALK;
            if (leg == null || !goal.equals(leg.target())) {
                leg = new Leg(position, goal, distance, now);
            } else if (leg.bestDistance() == 0 || distance < leg.bestDistance() || now < leg.progressTick()) {
                // Preserve the original corridor even when recovering from a small push.
                leg = new Leg(leg.start(), goal, distance, now);
            }
            return RUNNING;
        }
    }

    /** Distance to the finite 3D route segment, including both end caps. */
    private static double distanceToLeg(Point p, Point from, Point to) {
        double dx = (double) to.x() - from.x(), dy = (double) to.y() - from.y(), dz = (double) to.z() - from.z();
        double x = (double) p.x() - from.x(), y = (double) p.y() - from.y(), z = (double) p.z() - from.z();
        double length2 = dx * dx + dy * dy + dz * dz;
        if (length2 == 0) return p.distance(from);
        double t = Math.clamp((x * dx + y * dy + z * dz) / length2, 0, 1);
        x -= t * dx;
        y -= t * dy;
        z -= t * dz;
        return Math.sqrt(x * x + y * y + z * z);
    }
}
