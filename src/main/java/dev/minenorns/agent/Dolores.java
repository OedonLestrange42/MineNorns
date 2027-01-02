package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.SemanticNetwork.Act;
import dev.minenorns.agent.SemanticNetwork.Cue;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Destination;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.NetworkEdit;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static dev.minenorns.agent.SemanticNetwork.Act.*;

/** The live policy. The body supplies affordances and reports results, never a preferred activity. */
public final class Dolores {
    public interface Body {
        Point wander();
        boolean canAttend(String key);
        boolean attend(String key);
        default boolean canAttackHostile() { return false; }
        default boolean attackHostile() { return false; }
        boolean valid(Place place);
        default List<Destination> destinations() { return List.of(); }
        default boolean askDirections(Destination destination) { return false; }
        default Surroundings resense() { return null; }
        default boolean observe(Place place) { return valid(place); }
        default java.util.Optional<Deeds.Result> perform(Deeds.Kind kind, Place place, boolean keepSeed) {
            return java.util.Optional.empty();
        }
        void meal(String key);
        boolean canSpeak();
        void greet();
        CompletableFuture<double[]> ask(String question, List<String> actions);
    }

    public record Motion(Point goal, boolean watch) {
        public static final Motion STILL = new Motion(null, false);
    }
    private record Option(Act act, Point goal, Place place, String detail, DestinationMatch trip) {
        Option(Act act, Point goal, Place place, String detail) { this(act, goal, place, detail, null); }
        Option(Act act) { this(act, null, null, ""); }
        String label() {
            if (trip != null) return (goal == null ? "Ask for directions to " : "Visit ") + detail
                    + (trip.activity().isBlank() ? "" : " (" + trip.activity() + ")");
            return act.meaning + (detail.isBlank() ? "" : " (" + detail + ")");
        }
    }
    private record Pending(long start, long generation, UUID visitor, List<Option> options,
                           CompletableFuture<double[]> answer) {}
    private record Attempt(SemanticNetwork.Choice choice, Option option, Scene start, long until,
                           int fatigue, int hunger, boolean sheltered, boolean familiar) {}
    private record Attention(UUID visitor, Point spot, long until) {}

    private final Norn npc;
    private final Agent agent;
    private final SemanticNetwork network;
    private final Pursuits pursuits;
    private final EnumMap<Act, Long> cooldowns = new EnumMap<>(Act.class);
    private String action = "IDLE";
    private Pending pending;
    private Attention attention;
    private Attempt attempt;
    private long nextQuestion, nextTrip, nextInquiry;
    private boolean greeted;

    Dolores(Norn npc, Agent agent, SemanticNetwork.Snapshot saved, Pursuits.Snapshot previous, Runnable dirty) {
        this.npc = npc;
        this.agent = agent;
        this.network = new SemanticNetwork(saved, dirty);
        this.pursuits = new Pursuits(npc, previous, dirty);
        if (!network.enabled(EXPLORE)) pursuits.leaveProject();
    }

    public static boolean late(long clock) {
        int t = Math.floorMod(clock, Brain.DAY_TICKS);
        return t >= 18_000 && t < 23_000;
    }

    public static boolean matches(String name) {
        return name != null && switch (name.strip().toLowerCase(Locale.ROOT)) {
            case "dolores", "dolores abernathy", "德洛丽丝" -> true;
            default -> false;
        };
    }

    boolean travelling() {
        return attempt != null && attempt.option().trip() != null && attempt.option().goal() != null;
    }

    SemanticNetwork.Snapshot snapshot() { return network.snapshot(); }
    Pursuits pursuits() { return pursuits; }
    public void editNetwork(NetworkEdit edit) {
        network.edit(edit);
        if (edit.added().isEmpty() && edit.removed().isEmpty()) return;
        // Votes index the old option list. Never interpret them against a changed repertoire.
        if (pending != null || attempt != null && !network.enabled(attempt.option().act())) cancel();
        if (edit.removed().contains(action)) action = "IDLE";
        if (edit.removed().contains(EXPLORE.name())) pursuits.leaveProject();
        if (attention != null && attention.spot() != null && !network.enabled(APPROACH)) {
            release();
            action = "IDLE";
        }
        for (String id : edit.removed()) cooldowns.remove(Act.valueOf(id));
        nextQuestion = 0;
    }
    NetworkView view() { return network.view(action).withProject(pursuits.view()); }
    public String action() { return action; }
    public boolean offerFlower(UUID donor) { return pursuits.deeds().offerFlower(donor); }
    public UUID listener(long now) {
        if (attention != null && now >= attention.until()) release();
        return attention == null ? null : attention.visitor();
    }
    public void release() { attention = null; }

    /** A request for her time competes with unfinished work, tiredness and her need for space. */
    public boolean willing(UUID visitor, long now) {
        var bond = agent.memory().bond(visitor);
        double interest = .52 + agent.traits().sociability() / 200.
                + (bond.trust() + bond.affection() - bond.resentment()) / 200.;
        double cost = pursuits.focus() * .88 + pursuits.solitude(now) * .42
                + (agent.appetite().hunger() + agent.fatigue()) / 400.;
        return interest > cost && agent.fear() < 50 && !agent.surroundings().danger();
    }

    /** Direct player requests expire and cannot enable a world-changing tool. */
    public boolean listen(Scene scene, Point spot, int ticks) {
        if (scene.person() == null || spot != null && (!network.enabled(APPROACH) || !inside(scene, spot)
                || spot.distance(scene.person().point()) > 3)) return false;
        cancel();
        attention = new Attention(scene.person().id(), spot, scene.now() + ticks);
        cooldowns.put(SPEAK, scene.now() + 1200);
        return true;
    }

    void cancel() {
        pursuits.pause();
        if (pending != null) pending.answer().cancel(true);
        pending = null;
        attempt = null;
        action = "IDLE";
    }

    public void blocked(long now) {
        if (attempt != null) {
            if (attempt.option().act() == EXPLORE) pursuits.blocked(now);
            if (attempt.option().trip() != null) nextTrip = now + 600;
            network.record(attempt.choice(), -.85);
            cooldowns.put(attempt.option().act(), now + 120);
        }
        release();
        cancel();
    }

    public void spoke() { greeted = true; }

    void interaction(UUID person, Memory.Event event, long now) {
        pursuits.contact(now);
        if (attempt != null && event == Memory.Event.HURT) network.record(attempt.choice(), -1);
        else if (attempt != null && person != null && person.equals(visitor(attempt.start()))
                && (attempt.option().act() == WATCH || attempt.option().act() == APPROACH || greeted))
            network.record(attempt.choice(), .95);
        cancel();
        if (event == Memory.Event.HURT) release();
        cooldowns.put(SPEAK, now + 1200);
    }

    /** Called after physical sleep was confirmed. Seeking a bed earns no learning pass. */
    public void suspend(long clock, boolean asleep, boolean frozen) {
        if (pending != null || attempt != null) cancel();
        release();
        action = frozen ? "FROZEN" : asleep ? "SLEEP" : "SEEK_BED";
        if (!frozen && asleep && late(clock) && network.consolidate(Math.floorDiv(clock, Brain.DAY_TICKS)))
            pursuits.bedtime();
    }

    private static UUID visitor(Scene s) { return s.person() == null ? null : s.person().id(); }
    private boolean inside(Scene s, Point p) { return Agent.inside(npc, s.clock(), p); }

    private List<Option> options(Scene s, Body body) {
        var list = new ArrayList<Option>();
        list.add(new Option(IDLE));
        if (network.enabled(REST) && agent.fatigue() >= 12) list.add(new Option(REST));
        if (network.enabled(HOME) && s.here().distance(npc.home()) > 1) list.add(new Option(HOME, npc.home(), null, ""));
        Point nearby = network.enabled(WANDER) ? body.wander() : null;
        if (nearby != null && Agent.local(npc, s.clock(), nearby)) list.add(new Option(WANDER, nearby, null, ""));
        if (s.person() != null) {
            boolean attentive = pursuits.solitude(s.now()) < .6 && agent.fear() < 50;
            if (network.enabled(WATCH) && attentive) list.add(new Option(WATCH));
            double distance = s.here().distance(s.person().point());
            if (network.enabled(APPROACH) && attentive && distance > 2.2 && inside(s, s.person().point()))
                list.add(new Option(APPROACH, s.person().point(), null, ""));
            Point away = Agent.awayFrom(s.here(), s.person().point());
            if (network.enabled(RETREAT) && (agent.fear() > 0 || distance < 1.5) && inside(s, away))
                list.add(new Option(RETREAT, away, null, ""));
            if (network.enabled(SPEAK) && attentive && body.canSpeak() && distance <= 5) list.add(new Option(SPEAK));
        }
        if (network.enabled(WORK) && body.canAttend("work_nearby")) list.add(new Option(WORK));
        if (network.enabled(HORSE) && body.canAttend("watch_horse")) list.add(new Option(HORSE));
        boolean threat = network.enabled(ATTACK) && body.canAttackHostile();
        if (threat) list.add(new Option(ATTACK));
        if (!threat && !agent.surroundings().danger()) {
            String meal = network.enabled(EAT) ? agent.appetite().prefer(npc.life().goal(), npc.backstory()) : "";
            if (!meal.isEmpty()) list.add(new Option(EAT, null, null, meal));
            if (network.enabled(EXPLORE) && agent.fear() < 50 && agent.fatigue() < 90
                    && (meal.isBlank() || agent.appetite().hunger() < 75)) {
                Place p = pursuits.propose(s, agent, place -> inside(s, place.point()) && body.valid(place));
                if (p != null) list.add(new Option(EXPLORE, p.point(), p, Pursuits.describe(p.site(), false)));
            }
        }
        if (network.enabled(VISIT) && cooldowns.getOrDefault(VISIT, 0L) <= s.now()) {
            Option visit = visit(s, body);
            if (visit != null) list.add(visit);
        }
        list.removeIf(o -> o.act() != IDLE && cooldowns.getOrDefault(o.act(), 0L) > s.now());
        return List.copyOf(list);
    }

    /** One VISIT bid. Personal memories are available without a task, public places are not. */
    private Option visit(Scene s, Body body) {
        var personal = npc.route().stream().filter(stop -> !stop.place().isBlank() && inside(s, stop.point())
                        && stop.point().distance(s.here()) > 1)
                .min(Comparator.comparingDouble(stop -> stop.point().distance(s.here())
                        - (agent.memory().promisedAt(visitor(s), stop.place()) ? 30 : 0)
                        + (agent.memory().remembers(stop.place()) ? 15 : 0)))
                .map(stop -> new Option(VISIT, stop.point(), null, stop.place())).orElse(null);
        if (s.now() < nextTrip || !canTravel() || personal != null
                && agent.memory().promisedAt(visitor(s), personal.detail())) return personal;
        String desire = agent.want(npc);
        Option best = personal;
        double cost = Double.POSITIVE_INFINITY;
        for (Destination place : body.destinations()) {
            Point goal = place.point();
            if (goal == null ? s.now() < nextInquiry : !inside(s, goal)) continue;
            DestinationMatch match = DestinationMatch.match(desire, place);
            if (match == null) continue;
            // An explicit destination takes precedence. Otherwise prefer a known,
            // nearby opportunity to an inquiry. Never estimate a hidden distance.
            double value = (match.named() ? -512 : 0) + (goal == null ? 300 : goal.distance(s.here()))
                    + (agent.memory().remembers(place.name()) ? 15 : 0);
            if (value < cost) {
                cost = value;
                best = new Option(VISIT, goal, null, place.name(), match);
            }
        }
        return best;
    }

    private boolean canTravel() {
        return !pursuits.active() && !agent.surroundings().danger() && agent.fear() < 50
                && agent.fatigue() < 90 && agent.appetite().hunger() < 75;
    }

    private EnumMap<Cue, Double> read(Scene s, List<Option> options) {
        var cues = new EnumMap<Cue, Double>(Cue.class);
        var view = agent.surroundings();
        cues.put(Cue.FATIGUE, agent.fatigue() / 100.);
        cues.put(Cue.FEAR, agent.fear() / 100.);
        cues.put(Cue.HUNGER, agent.appetite().hunger() / 100.);
        cues.put(Cue.RAIN, s.rain() ? 1. : 0.);
        cues.put(Cue.EXPOSED, view.sheltered() ? 0. : 1.);
        cues.put(Cue.DANGER, view.danger() || options.stream().anyMatch(o -> o.act() == ATTACK) ? 1. : 0.);
        int tick = Math.floorMod(s.clock(), Brain.DAY_TICKS);
        cues.put(Cue.DUSK, tick < 18000 ? (tick - 11000) / 7000. : 0.);
        cues.put(Cue.AWAY, s.here().distance(npc.home()) / Math.min(128, npc.tolerance()));
        cues.put(Cue.CURIOUS, agent.traits().curiosity() / 100.);
        cues.put(Cue.SOCIAL, agent.traits().sociability() / 100.);
        cues.put(Cue.ANIMALS, view.animals() / 3.);
        cues.put(Cue.SOLITUDE, pursuits.solitude(s.now()));
        for (Option o : options) if (o.trip() != null) cues.put(Cue.DESTINATION, o.goal() == null ? .8 : 1.);
        for (Option o : options) if (o.place() != null) {
            cues.put(Cue.PURPOSE, pursuits.drive());
            cues.put(Cue.FOCUS, pursuits.focus());
            cues.put(Cue.VARIETY, pursuits.novelty());
            if (!agent.memory().remembers(o.place().label())) cues.put(Cue.NOVEL, 1.);
            if (o.place().site() == Surroundings.Site.SHELTER) cues.put(Cue.SHELTER, 1.);
        }
        if (s.person() != null) {
            UUID who = visitor(s);
            var bond = agent.memory().bond(who);
            cues.put(Cue.COMPANY, 1.);
            cues.put(Cue.NEAR, 1 - s.here().distance(s.person().point()) / 12.);
            cues.put(Cue.TRUST, (50 + bond.trust() + bond.affection() - bond.resentment()) / 100.);
            long recent = agent.mind().recentTurn(who, s.now());
            if (recent != Long.MIN_VALUE) cues.put(Cue.CONTACT, 1 - (s.now() - recent) / 400.);
            if (options.stream().anyMatch(o -> o.act() == VISIT && agent.memory().promisedAt(who, o.detail())))
                cues.put(Cue.PROMISE, 1.);
        }
        return cues;
    }

    /** Server-thread polling only. A changed speaker, turn or clock invalidates the whole pending question. */
    public Motion tick(Scene s, Body body, boolean talking) {
        long now = s.now();
        if (agent.mind().frozen()) {
            suspend(s.clock(), false, true);
            return Motion.STILL;
        }
        if (listener(now) != null) {
            Point spot = attention.spot();
            if (!attention.visitor().equals(visitor(s)) || agent.fear() >= 50 || agent.surroundings().danger()
                    || spot != null && spot.distance(s.person().point()) > 5) release();
            else {
                boolean gather = spot != null && !spot.equals(s.here()) && s.here().distance(s.person().point()) > 2.5;
                action = gather ? "APPROACH" : "LISTEN";
                return new Motion(gather ? spot : null, true);
            }
        }
        if (talking) {
            action = attempt != null && attempt.option().act() == SPEAK ? "SPEAK" : "LISTEN";
            return new Motion(null, true);
        }
        if (attempt != null) return advance(s, body);
        action = "IDLE";
        if (pending != null && (pending.generation() != agent.mind().generation()
                || !Objects.equals(pending.visitor(), visitor(s)) || now < pending.start())) cancel();
        if (pending == null) {
            var options = options(s, body);
            boolean ask = now >= nextQuestion && options.size() >= 2;
            if (ask) nextQuestion = now + (s.audience() ? 100 : 600);
            pending = new Pending(now, agent.mind().generation(), visitor(s), options, ask
                    ? body.ask(SemanticNetwork.QUESTION, options.stream().map(Option::label).toList())
                    : CompletableFuture.completedFuture(new double[0]));
        }
        if (!pending.answer().isDone() && now - pending.start() < 60) return Motion.STILL;
        var plan = pending;
        pending = null;
        if (!plan.answer().isDone()) plan.answer().cancel(true);
        double[] scores = plan.answer().isCompletedExceptionally() ? new double[0] : plan.answer().join();
        List<Option> options = plan.options();
        var choice = network.choose(read(s, options), options.stream().map(Option::act).toList(), scores);
        Option option = options.stream().filter(o -> o.act() == choice.action()).findFirst().orElseThrow();
        int ticks = option.goal() != null ? Math.max(180, (int) Math.ceil(16 * option.goal().distance(s.here())))
                : option.act() == REST ? 110 : 55;
        attempt = new Attempt(choice, option, s, now + ticks, agent.fatigue(), agent.appetite().hunger(),
                agent.surroundings().sheltered(), agent.memory().remembers(option.detail()));
        action = option.act().name();
        greeted = false;
        if (choice.action() == ATTACK) {
            cooldowns.put(ATTACK, now + 20);
            // The body checks range and line of sight again. Thorns can synchronously interrupt us.
            boolean hit = body.attackHostile();
            if (attempt != null) {
                network.record(choice, hit ? .85 : -.35);
                attempt = null;
                if (!hit) action = "IDLE";
            }
            return Motion.STILL;
        }
        boolean accepted = switch (choice.action()) {
            case EXPLORE -> {
                pursuits.begin(option.place());
                yield true;
            }
            case EAT -> {
                if (agent.surroundings().danger() || !agent.appetite().eat(option.detail(), now)) yield false;
                body.meal(option.detail());
                yield true;
            }
            case WORK, HORSE -> body.attend(choice.action() == WORK ? "work_nearby" : "watch_horse");
            case SPEAK -> {
                if (s.person() == null || !body.canSpeak() || s.here().distance(s.person().point()) > 5) yield false;
                cooldowns.put(SPEAK, now + 1200);
                body.greet();
                yield true;
            }
            default -> true;
        };
        if (!accepted) {
            blocked(now);
            return Motion.STILL;
        }
        return advance(s, body);
    }

    private Motion advance(Scene s, Body body) {
        Option o = attempt.option();
        Act act = o.act();
        if (o.trip() != null) {
            var destination = o.trip().place();
            // The choice may predate an edit, a newly learned position or an urgent need.
            if (!canTravel() || !body.destinations().contains(destination)
                    || !o.trip().desire().equals(agent.want(npc))
                    || o.goal() != null && !inside(s, o.goal())) {
                cancel();
                return Motion.STILL;
            }
            if (o.goal() == null) {
                boolean learned = body.askDirections(destination);
                nextInquiry = s.now() + 600;
                network.record(attempt.choice(), learned ? .6 : -.1);
                attempt = null;
                action = "IDLE";
                return Motion.STILL;
            }
        }
        boolean social = act == WATCH || act == SPEAK || act == APPROACH || act == RETREAT;
        if (social && !Objects.equals(visitor(s), visitor(attempt.start()))
                || o.place() != null && (agent.surroundings().danger() || agent.fear() >= 50 || !inside(s, o.goal()))) {
            blocked(s.now());
            return Motion.STILL;
        }
        Point goal = act == APPROACH ? s.person().point() : o.goal();
        boolean arrived = goal != null && goal.distance(s.here()) <= (act == APPROACH ? 2.2 : 1);
        boolean surveying = pursuits.surveyingWater();
        if (act == EXPLORE) {
            // A neighbouring tile can be on the wrong side of a corner. In that
            // case finish the approach instead of discarding a remembered task.
            boolean looking = arrived && body.observe(o.place());
            if (!looking && (s.here().equals(goal) || s.now() >= attempt.until())) {
                blocked(s.now());
                return Motion.STILL;
            }
            if (!looking) {
                pursuits.pause();
                return new Motion(goal, false);
            }
            if (!pursuits.attend(s)) return Motion.STILL;
        }
        if (s.now() < attempt.until() && !arrived)
            return new Motion(goal, act == WATCH || act == APPROACH || act == SPEAK);
        double result;
        if (goal != null && !arrived) {
            if (o.trip() != null) nextTrip = s.now() + 600;
            result = -.65;
        }
        else result = switch (act) {
            case REST -> Math.min(.90, (attempt.fatigue() - agent.fatigue()) / 15.);
            case EAT -> (attempt.hunger() - agent.appetite().hunger()) / 50.;
            case SPEAK -> greeted ? .38 : -.25;
            case WATCH -> .12;
            case IDLE -> 0;
            case HOME -> .25 + (s.rain() || agent.surroundings().danger() ? .45 : 0);
            case APPROACH -> .35 + agent.memory().bond(visitor(s)).trust() / 200.;
            case RETREAT -> agent.fear() / 100.;
            case EXPLORE -> {
                boolean changed = !surveying && pursuits.deeds().finish(s, o.place(), body);
                agent.observe(null, "", Memory.Event.VISIT, o.place().label(), s.now());
                cooldowns.put(act, s.now() + 40);
                yield changed ? 1. : .68 + .3 * pursuits.novelty();
            }
            case VISIT -> {
                agent.observe(null, "", Memory.Event.VISIT, o.detail(), s.now());
                cooldowns.put(act, s.now() + 300);
                if (o.trip() != null) {
                    nextTrip = s.now() + 2400;
                    var fresh = body.resense();
                    if (fresh != null) agent.surroundings(fresh);
                    if (network.enabled(EXPLORE)) pursuits.arrive(o.trip(), s.here(), agent.surroundings(),
                            p -> inside(s, p.point()) && body.valid(p));
                    yield pursuits.active() ? .96 : .35;
                }
                yield attempt.familiar() ? .12 : .68;
            }
            case WANDER -> Math.min(.45, attempt.start().here().distance(s.here()) / 12.);
            case HORSE, WORK -> .25;
            case ATTACK -> throw new IllegalStateException("A melee strike resolves in one tick");
        };
        if (!attempt.sheltered() && s.rain() && agent.surroundings().sheltered()) result += .35;
        network.record(attempt.choice(), result);
        if (act == SPEAK || act == APPROACH || act == WATCH) pursuits.contact(s.now());
        if (act == WORK || act == HORSE) cooldowns.put(act, s.now() + 400);
        attempt = null;
        action = "IDLE";
        return Motion.STILL;
    }
}
