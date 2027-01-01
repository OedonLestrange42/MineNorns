package dev.minenorns.agent;

import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.Stop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Per-profile needs and memory. Live entities use Dolores for every autonomous decision. */
public final class Agent {
    /** A short-lived wish in the character's own words. It can never authorize an action. */
    public record Aim(String text, long expires) {
        public Aim { text = Context.inline(text, 160); }
    }
    public record Snapshot(Memory.Snapshot memory, int fatigue, int fear, Roleplay.Progress performance,
                           SocialLife.Snapshot social, Appetite.Snapshot appetite, Aim aim, SemanticNetwork.Snapshot network,
                           Pursuits.Snapshot pursuits) {
        public Snapshot withNetwork(SemanticNetwork.Snapshot graph) {
            return new Snapshot(memory, fatigue, fear, performance, social, appetite, aim, graph, pursuits);
        }
        public Snapshot(Memory.Snapshot memory, int fatigue, int fear, Roleplay.Progress performance,
                        SocialLife.Snapshot social, Appetite.Snapshot appetite, Aim aim, SemanticNetwork.Snapshot network) {
            this(memory, fatigue, fear, performance, social, appetite, aim, network, null);
        }
        public Snapshot(Memory.Snapshot memory, int fatigue, int fear, Roleplay.Progress performance,
                        SocialLife.Snapshot social, Appetite.Snapshot appetite, Aim aim) {
            this(memory, fatigue, fear, performance, social, appetite, aim, null);
        }
        public Snapshot(Memory.Snapshot memory, int fatigue, int fear, Roleplay.Progress performance,
                        SocialLife.Snapshot social, Appetite.Snapshot appetite) {
            this(memory, fatigue, fear, performance, social, appetite, null);
        }
        public Snapshot(Memory.Snapshot memory, int fatigue, int fear, Roleplay.Progress performance) {
            this(memory, fatigue, fear, performance, null, null);
        }
        public Snapshot(Memory.Snapshot memory, int fatigue, int fear) { this(memory, fatigue, fear, null); }
    }
    public record Person(UUID id, String name, Point point) {}
    public record Scene(long clock, long now, Point here, boolean rain, Person person, boolean audience) {}
    public enum Intent { ROUTINE, REST, WATCH, APPROACH, RETREAT, VISIT, HOME, ATTEND, PERFORM, EAT, SOCIAL }
    public record Decision(Brain.Step step, Intent intent) {}
    private record Offer(Intent intent, String label, Point target, int value) {}
    private record Plan(List<Offer> choices, UUID person, Point anchor, long start, long generation) {}

    private final Dolores dolores;
    private final Mind mind = new Mind();
    private final Roleplay role;
    private Intent directed;
    private final Memory memory;
    private final SocialLife social;
    private final Appetite appetite;
    private Surroundings surroundings = Surroundings.EMPTY;
    private Aim aim;
    private long nextReflection;
    private final Runnable dirty;
    private final Personality traits;
    private final int stagger;
    private long day = Long.MIN_VALUE, nextNeeds, nextPlan, planAfter, until;
    private int fatigue, fear;
    private Plan pending;
    private Offer doing;
    private UUID focus;
    private Point planAnchor;
    private Point lastStop;

    public Agent(Norn npc, Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        dolores = new Dolores(npc, this, saved == null ? null : saved.network(),
                saved == null ? null : saved.pursuits(), dirty);
        role = new Roleplay(npc, saved == null ? null : saved.performance(), dirty);
        memory = new Memory(saved == null ? null : saved.memory());
        social = new SocialLife(saved == null ? null : saved.social(), dirty);
        appetite = new Appetite(saved == null ? null : saved.appetite(), dirty);
        if (saved != null) {
            aim = saved.aim();
            fatigue = Math.clamp(saved.fatigue(), 0, 100);
            fear = Math.clamp(saved.fear(), 0, 100);
        }
        traits = Personality.of(npc);
        stagger = Math.floorMod(npc.id().hashCode(), 160);
    }

    public Snapshot snapshot() {
        return new Snapshot(memory.snapshot(), fatigue, fear, role.snapshot(), social.snapshot(), appetite.snapshot(), aim,
                dolores.snapshot(), dolores.pursuits().snapshot());
    }
    public Dolores dolores() { return dolores; }
    public String project() { return dolores.pursuits().motive(false); }
    public NetworkView networkView() { return dolores.view(); }

    public void metabolism(Scene scene, boolean sleeping) {
        String action = dolores.action();
        boolean walking = switch (action) {
            case "HOME", "VISIT", "WANDER", "APPROACH", "RETREAT", "SEEK_BED" -> true;
            case "EXPLORE" -> !dolores.pursuits().observing();
            default -> false;
        };
        appetite.tick(scene.now(), scene.clock(), walking);
        if (scene.now() < nextNeeds) return;
        nextNeeds = scene.now() + 100;
        int previous = fatigue, fright = fear;
        int change = sleeping ? -18 : action.equals("REST") ? -14 : walking ? 2 : 0;
        fatigue = Math.clamp(fatigue + change, 0, 100);
        fear = Math.max(0, fear - 5);
        if (previous != fatigue || fright != fear) dirty.run();
    }

    public SocialLife social() { return social; }
    public Appetite appetite() { return appetite; }
    public Surroundings surroundings() { return surroundings; }
    public void surroundings(Surroundings view) { surroundings = view; }
    boolean canReflect(long now) { return aim == null && now >= nextReflection; }
    void reflecting(long now) { nextReflection = now + 1200; }
    void adopt(String thought, long now) {
        if (thought == null || thought.isBlank()) return;
        aim = new Aim(thought, now + 3600);
        dirty.run();
    }

    public String want(Norn npc) {
        if (surroundings.danger() || fear >= 50) return "Stay safe";
        if (fatigue >= 90) return "Find a moment to rest";
        if (appetite.hunger() >= 75) return "Find something to eat";
        if (dolores.pursuits().active()) return dolores.pursuits().purpose();
        if (!social.commitment().isEmpty()) return social.commitment();
        if (!role.purpose().isBlank()) return role.purpose();
        if (aim != null) return aim.text();
        // A snack becoming available mid-journey can wait. Hunger, danger and
        // a changed intention above still take precedence over the destination.
        if (!dolores.travelling() && !appetite.options().isEmpty()) return "Choose a meal";
        if (!npc.life().goal().isBlank()) return npc.life().goal();
        return Dolores.matches(npc.name()) ? "Look for an unfamiliar view to sketch" : "Look around";
    }
    public Roleplay role() { return role; }
    public Memory memory() { return memory; }
    public Mind mind() { return mind; }
    public Personality traits() { return traits; }
    public int fatigue() { return fatigue; }
    public int fear() { return fear; }
    public Intent intent() { return directed != null ? directed : doing == null ? Intent.ROUTINE : doing.intent(); }

    public void sync(long clock, long now) {
        if (aim != null && now >= aim.expires()) {
            aim = null;
            dirty.run();
        }
        long current = Math.floorDiv(clock, Brain.DAY_TICKS);
        if (current != day) {
            memory.dawn(current);
            mind.sync(current);
            if (day != Long.MIN_VALUE) fatigue /= 2;
            day = current;
            abort();
            nextPlan = now + stagger;
            nextNeeds = now + 100;
            dirty.run();
        }
        mind.expire(now);
    }

    public void reset() {
        dolores.release();
        dolores.pursuits().reset();
        memory.reset(day);
        social.reset();
        aim = null;
        nextReflection = 0;
        mind.reset();
        role.reset();
        abort();
        fatigue = fear = 0;
        dirty.run();
    }

    /** Invalidate asynchronous work on a new interaction, freeze or change of scene. */
    public void abort() {
        dolores.cancel();
        pending = null;
        doing = null;
        focus = null;
        planAnchor = null;
    }

    public void observe(UUID person, String name, Memory.Event event, String detail, long now) {
        if (mind.frozen()) return;
        memory.observe(person, name, event, detail, day, now);
        switch (event) {
            case CHAT, TOUCH, HURT -> {
                dolores.interaction(person, event, now);
                social.interrupt(now);
                role.interaction(now);
                // A question can change the next decision while the current errand continues.
                if (event == Memory.Event.HURT || intent() != Intent.VISIT && intent() != Intent.HOME) abort();
                mind.invalidate();
                if (event == Memory.Event.HURT) {
                    role.reset();
                    fear = Math.min(100, fear + 95 - traits.confidence() / 2);
                    mind.clearImpulse();
                }
                // A burst of speech revises the conversation immediately. Limit replanning to once per second.
                nextPlan = event == Memory.Event.HURT ? now : Math.max(now, planAfter);
            }
            case SPOKE -> mind.remember(person, now, "You said “" + detail + "”");
            case GIFT -> mind.remember(person, now, "This visitor gave me " + detail + ".");
            case VISIT -> mind.remember(now, "You visited " + detail + ".");
        }
        dirty.run();
    }

    /** Compatibility entry point for standalone scripted simulations. Never called by the game adapter. */
    public Decision tick(Norn npc, Brain body, Scene scene, double nearest, BooleanSupplier excursion,
                         Oracle oracle, Sense senses) {
        return tick(npc, body, scene, nearest, excursion, oracle, senses, null);
    }

    public Decision tick(Norn npc, Brain body, Scene scene, double nearest, BooleanSupplier excursion,
                         Oracle oracle, Sense senses, Roleplay.World world) {
        long now = scene.now();
        sync(scene.clock(), now);
        if (npc.alive() && mind.frozen()) {
            role.release();
            abort();
            return routine(new Brain.Step(Brain.Action.IDLE, scene.here(), body.state().phase()));
        }
        Brain.Impulse pause = mind.impulse() == null ? null : new Brain.Impulse(Brain.Impulse.Kind.PAUSE, null);
        // Explicit scripted mode keeps the visual tree in charge. With no tree,
        // locally chosen rituals still work even when inference is disabled.
        if (world == null && npc.tree().isEmpty() && !npc.life().rituals().isEmpty())
            world = Roleplay.World.local(senses.riding());
        if (world != null) role.migrate(body.state(), senses.riding());
        Brain.Step step = body.tick(world == null ? npc : role.base(), scene.here(), scene.clock(), now, nearest, scene.rain(),
                excursion, oracle, pause, senses);
        if (!npc.alive()) {
            abort();
            return routine(step);
        }
        noticeArrival(npc, scene);
        appetite.tick(now, scene.clock(), step.action() == Brain.Action.WANDER || step.action() == Brain.Action.WALK
                || intent() == Intent.VISIT || intent() == Intent.APPROACH);
        if (world != null) {
            // Physical safety, operator pauses and explicitly enabled trips retain authority.
            boolean free = pause == null && step.action() != Brain.Action.CORRECT
                    && (step.phase() == Brain.Phase.ROUTINE || step.phase() == Brain.Phase.FREE);
            if (!free) role.release();
            var choice = free ? role.tick(this, scene, world, senses, step) : routine(step);
            directed = choice.intent();
            updateNeeds(scene, choice.step());
            return choice;
        }
        directed = null;
        updateNeeds(scene, step);
        // A new authored beat, an excursion or a correction preempts even an accepted offer.
        if (pause != null || senses.riding() || step.effect() != null || step.line() != 0
                || body.state().activeNode() >= 0 || step.phase() != Brain.Phase.ROUTINE && step.phase() != Brain.Phase.FREE
                || step.action() != Brain.Action.IDLE && step.action() != Brain.Action.WANDER
                    && !(doing != null && step.action() == Brain.Action.WALK
                         && npc.determined() && step.target().equals(Brain.scheduled(npc, scene.clock())))
                || !inside(npc, scene.clock(), scene.here())) {
            abort();
            return routine(step);
        }

        Person person = scene.person();
        UUID id = person == null ? null : person.id();
        Point anchor = npc.determined() ? Brain.scheduled(npc, scene.clock()) : npc.home();
        if (doing != null && (now >= until || !anchor.equals(planAnchor) || focus != null && !focus.equals(id)
                || doing.target() != null && !inside(npc, scene.clock(), doing.target()))) abort();

        if (pending != null && (pending.generation() != mind.generation()
                || !java.util.Objects.equals(pending.person(), id) || !pending.anchor().equals(anchor))) abort();
        if (doing == null && pending == null && now >= nextPlan) {
            nextPlan = now + 240 + stagger;
            planAfter = now + 20;
            pending = new Plan(offers(npc, scene), id, anchor, now, mind.generation());
        }
        if (pending != null) {
            List<Offer> choices = pending.choices();
            // Immediate physical reactions should not wait for the model.
            Offer reflex = choices.stream().filter(Agent::urgent)
                    .max(Comparator.comparing(o -> o.intent() == Intent.RETREAT)).orElse(null);
            double[] scores = reflex == null && scene.audience() && now - pending.start() < 60
                    ? oracle.ask("plan:" + pending.start(), "What should you do next?",
                            choices.stream().map(Offer::label).toList())
                    : Oracle.UNAVAILABLE;
            if (scores == null) return routine(step);
            Offer chosen = reflex != null ? reflex : choose(choices, scores);
            pending = null;
            if (chosen.intent() != Intent.ROUTINE) {
                doing = chosen;
                planAnchor = anchor;
                focus = switch (chosen.intent()) {
                    case WATCH, APPROACH, RETREAT -> id;
                    default -> null;
                };
                until = now + (chosen.target() != null ? 140 : chosen.intent() == Intent.REST ? 100 : 45);
            }
        }
        if (doing == null) return routine(step);
        Point goal = doing.target();
        if (doing.intent() == Intent.APPROACH) goal = person.point();
        if (goal != null && (!inside(npc, scene.clock(), goal) || goal.distance(scene.here()) > 12)) {
            abort();
            return routine(step);
        }
        boolean walk = goal != null && goal.distance(scene.here()) > (doing.intent() == Intent.APPROACH ? 2.2 : 1);
        return new Decision(new Brain.Step(walk ? Brain.Action.WALK : Brain.Action.IDLE,
                walk ? goal : scene.here(), step.phase()), doing.intent());
    }

    private static Decision routine(Brain.Step step) { return new Decision(step, Intent.ROUTINE); }

    /** Navigation, perception and actuation share the same hard travel boundary. */
    public static boolean inside(Norn npc, long clock, Point point) {
        Point anchor = npc.determined() ? Brain.scheduled(npc, clock) : npc.home();
        double limit = npc.determined() ? npc.tolerance() / 2.0 : npc.tolerance();
        return point.distance(anchor) <= Math.min(128, limit);
    }

    /** A destination may be far away. Idle wandering still stays local. */
    public static boolean local(Norn npc, long clock, Point point) {
        Point anchor = npc.determined() ? Brain.scheduled(npc, clock) : npc.home();
        return point.distance(anchor) <= 14 && inside(npc, clock, point);
    }

    private void updateNeeds(Scene scene, Brain.Step step) {
        if (scene.now() < nextNeeds) return;
        nextNeeds = scene.now() + 100;
        int oldFatigue = fatigue, oldFear = fear;
        int hour = Math.floorMod(scene.clock(), Brain.DAY_TICKS);
        boolean late = hour >= 13000 && hour < 23000;
        int effort = step.action() == Brain.Action.WALK || step.action() == Brain.Action.WANDER ? 2 : 0;
        fatigue = Math.clamp(fatigue + (intent() == Intent.REST ? -14 : effort + (late ? 3 : -1)), 0, 100);
        fear = Math.max(0, fear - 5);
        if (oldFatigue != fatigue || oldFear != fear) dirty.run();
    }

    private void noticeArrival(Norn npc, Scene scene) {
        if (lastStop != null && lastStop.distance(scene.here()) <= 1) return;
        lastStop = null;
        for (Stop stop : npc.route()) {
            if (stop.place().isEmpty() || stop.point().distance(scene.here()) > 1) continue;
            lastStop = stop.point();
            observe(null, "", Memory.Event.VISIT, stop.place(), scene.now());
            break;
        }
    }

    private List<Offer> offers(Norn npc, Scene scene) {
        List<Offer> options = new ArrayList<>();
        options.add(new Offer(Intent.ROUTINE, "Continue my routine", null, 50));
        options.add(new Offer(Intent.REST, "Stop and rest briefly", null, fatigue + (scene.rain() ? 12 : 0)));
        Person p = scene.person();
        UUID id = p == null ? null : p.id();
        if (p != null) {
            var bond = memory.bond(id);
            int warmth = bond.affection() + bond.trust() + memory.feeling(id) / 2;
            boolean wary = memory.feeling(id) <= -40 || fear + bond.resentment() - warmth > traits.confidence() / 2 + 15;
            options.add(new Offer(Intent.WATCH, "Watch " + p.name(), null, traits.curiosity() / 2 + 10));
            if (wary) {
                Point away = awayFrom(scene.here(), p.point());
                if (inside(npc, scene.clock(), away))
                    options.add(new Offer(Intent.RETREAT, "Back away from " + p.name(), away, 100));
            } else if (p.point().distance(scene.here()) > 2.2 && inside(npc, scene.clock(), p.point())) {
                options.add(new Offer(Intent.APPROACH, "Go closer to " + p.name(), p.point(),
                        traits.sociability() / 2 + warmth - fatigue / 3));
            }
        }
        if (!npc.determined() && scene.here().distance(npc.home()) > 2 && scene.here().distance(npc.home()) <= 12)
            options.add(new Offer(Intent.HOME, "Walk home", npc.home(), scene.rain() ? 72 : 15));
        List<Offer> places = new ArrayList<>();
        for (Stop stop : npc.route()) {
            Point goal = stop.point();
            if (stop.place().isBlank() || goal.distance(scene.here()) <= 1 || goal.distance(scene.here()) > 12
                    || !inside(npc, scene.clock(), goal)) continue;
            String label = "Visit " + stop.place();
            if (places.stream().anyMatch(o -> o.label().equals(label))) continue;
            int value = traits.curiosity() - fatigue / 2 + (memory.promisedAt(id, stop.place()) ? 55 : 0)
                    - (memory.remembers(stop.place()) ? 35 : 0);
            places.add(new Offer(Intent.VISIT, label, goal, value));
        }
        places.stream().sorted(Comparator.comparingInt(Offer::value).reversed()).limit(2).forEach(options::add);
        return List.copyOf(options);
    }

    static Point awayFrom(Point here, Point other) {
        int x = here.x() - other.x(), z = here.z() - other.z();
        if (x == 0 && z == 0) x = 1;
        double length = Math.hypot(x, z);
        return new Point(here.x() + (int) Math.round(4 * x / length), here.y(), here.z() + (int) Math.round(4 * z / length));
    }

    private static boolean urgent(Offer o) {
        return o.intent() == Intent.RETREAT || o.intent() == Intent.REST && o.value() >= 95;
    }

    /** Between visitors, or while inference is offline, keep the same local needs
     * and memories. Never synthesize speech, an item effect or a scripted outing. */
    String localChoice(Norn npc, Scene scene, List<String> offered) {
        var choices = offers(npc, scene);
        var best = choose(choices, Oracle.UNAVAILABLE);
        if (!urgent(best)) {
            var habits = offered.stream().filter(key -> key.startsWith("ritual_")).toList();
            if (!habits.isEmpty()) {
                // Keep a preference for an in-game hour instead of rerolling every AI tick.
                var chance = new java.util.SplittableRandom(Objects.hash(npc.id(), Math.floorDiv(scene.clock(), 1000)));
                if (chance.nextInt(100) < traits.curiosity() - fatigue / 2)
                    return habits.get(chance.nextInt(habits.size()));
            }
        }
        return switch (best.intent()) {
            case APPROACH -> "approach";
            case WATCH -> "watch";
            case RETREAT -> "step_back";
            case REST -> "rest";
            case HOME -> "go_home";
            case VISIT -> {
                for (int i = 0; i < npc.route().size(); i++)
                    if (npc.route().get(i).point().equals(best.target())) yield "visit_" + i;
                yield "";
            }
            default -> "";
        };
    }

    private static Offer choose(List<Offer> options, double[] scores) {
        // A confident proposal can sway an ordinary preference. Fear and exhaustion take priority.
        Offer best = options.getFirst();
        double highest = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < options.size(); i++) {
            Offer o = options.get(i);
            double score = o.value() + (scores.length == options.size() ? 90 * scores[i] : 0);
            if (score > highest) {
                best = o;
                highest = score;
            }
        }
        return best;
    }
}
