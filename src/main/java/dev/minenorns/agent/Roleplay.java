package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Decision;
import dev.minenorns.agent.Agent.Intent;
import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.Repertoire.Action;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.brain.Sense;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.jev.JevClient.Tool;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Per-host function table and motor state. No visitor or model text is evaluated as code.
 * Only the server thread builds offers, checks a returned name and advances its action.
 */
public final class Roleplay {
    public record Progress(String action, Brain.State motor, Map<String, Long> cooldowns, UUID recipient,
                           DailyLife.Progress daily) {}
    public record World(boolean riding, boolean talking, Predicate<Action> available,
                        Function<List<Tool>, CompletableFuture<RoleResponse>> plan, Consumer<String> greet,
                        Predicate<String> canAttend, Predicate<String> attend,
                        Predicate<Surroundings.Place> valid, Consumer<String> meal, boolean background) {
        public World(boolean riding, boolean talking, Predicate<Action> available,
                     Function<List<Tool>, CompletableFuture<RoleResponse>> plan, Consumer<String> greet,
                     Predicate<String> canAttend, Predicate<String> attend) {
            this(riding, talking, available, plan, greet, canAttend, attend, p -> false, key -> {}, false);
        }
        public World(boolean riding, boolean talking, Predicate<Action> available,
                     Function<List<Tool>, CompletableFuture<RoleResponse>> plan, Consumer<String> greet) {
            this(riding, talking, available, plan, greet, key -> false, key -> false);
        }

        static World local(boolean riding) {
            return new World(riding, false, a -> false, null, line -> {});
        }
    }

    private record Plan(UUID visitor, long tick, long generation, String purpose, List<Tool> offered,
                        Surroundings view, CompletableFuture<RoleResponse> answer) {}
    public static final Tool CHAT = new Tool("talk", "Answer a question, chat, or agree NOT to do something.");
    private static final Tool IDLE = new Tool("idle", "Pause briefly and look around.");
    private static final Tool REST = new Tool("rest", "Stop here and rest a while.");
    private static final Tool APPROACH = new Tool("approach", "Walk a little closer to the visitor.");
    private static final Tool BACK = new Tool("step_back", "Step away from the visitor.");
    private static final List<Tool> ATTENTION = List.of(
            new Tool("work_nearby", "Turn to the nearby workstation and reach toward it."),
            new Tool("nod_neighbour", "Exchange a nod with a neighbour."),
            new Tool("watch_horse", "Check on a nearby horse."));

    private final Norn profile;
    private final Norn base;
    private final Repertoire repertoire;
    private final DailyLife daily;
    private final String persona;
    private final Runnable dirty;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final int stagger;
    private long nextPlan = Long.MIN_VALUE, nextGreeting, nextBackground;
    private Plan plan;
    private Action active;
    private Norn motion;
    private Brain motor;
    private UUID recipient;
    private String simple = "";
    private UUID focus;
    private Point target;
    private Surroundings.Place exploring;
    private long until;
    private String recent = "";
    private long recentUntil;
    private record Attention(UUID visitor, Point spot, long until) {}
    private Attention attention;

    Roleplay(Norn npc, Progress saved, Runnable dirty) {
        this.profile = npc;
        this.dirty = dirty;
        base = withTree(List.of(), npc.determined());
        repertoire = Repertoire.of(npc);
        daily = new DailyLife(npc, saved == null ? null : saved.daily(), dirty);
        var life = npc.life();
        persona = Context.inline("You are " + npc.name() + " (" + npc.gender() + "). "
                + (npc.backstory().isBlank() ? "You live in this town." : npc.backstory())
                + (life.goal().isBlank() ? "" : " Goal: " + life.goal())
                + (life.boundary().isBlank() ? "" : " Boundary: " + life.boundary()), 560);
        stagger = Math.floorMod(npc.id().hashCode(), 83);
        if (saved != null) {
            if (saved.cooldowns() != null) cooldowns.putAll(saved.cooldowns());
            Action action = find(saved.action());
            if (action != null && saved.motor() != null
                    && (saved.motor().script() == null || saved.motor().activeNode() >= 1)
                    && saved.motor().activeNode() <= action.steps().size())
                start(action, saved.motor(), saved.recipient());
        }
    }

    public String persona() { return persona; }
    public String guidance() { return repertoire.guidance(); }
    public int currentRitual() { return daily.currentNumber(); }
    public int completedRituals() { return daily.completedMask(); }
    public String action() {
        if (active != null) return active.name();
        if (attention != null) return attention.spot() == null ? "listening" : "gathering";
        return simple.isEmpty() ? daily.purpose() : simple;
    }
    String purpose() { return daily.purpose(); }
    String recent(long now) { return now < recentUntil ? recent : ""; }
    public String activity() {
        if (daily.traveling()) return "On my way to the chosen spot.";
        if (attention != null) return attention.spot() == null ? "Listening to the visitor." : "Joining the visitor.";
        if (active == null) return simple.replace('_', ' ');
        if (!active.name().equals("ride_home")) return active.description();
        int index = motor.state().activeNode() - 1;
        if (index < 0) return "Preparing to ride home.";
        var steps = active.steps();
        int mount = 0;
        while (!steps.get(mount).kind().equals("mount")) mount++;
        if (index <= mount) return "Going to the horse to ride home.";
        if (index == mount + 1) return "Riding home.";
        if (steps.get(index).kind().equals("wait")) return "At home, pausing before the return trip.";
        return "Returning to town after riding home.";
    }
    boolean ranch() {
        return find("ride_home") != null && profile.backstory().toLowerCase(java.util.Locale.ROOT).contains("ranch");
    }
    public UUID recipient() { return recipient; }
    Norn base() { return base; }

    Progress snapshot() {
        return new Progress(active == null ? "" : active.name(), motor == null ? null : motor.state(),
                Map.copyOf(cooldowns), recipient, daily.snapshot());
    }

    private Norn withTree(List<ScriptNode> nodes, boolean determined) {
        return new Norn(profile.id(), profile.name(), profile.skin(), profile.gender(), profile.home(), determined,
                profile.tolerance(), profile.route(), profile.dialogue(), profile.alive(), profile.event(), nodes,
                profile.backstory(), profile.life());
    }

    private Action find(String name) {
        for (var a : repertoire.actions()) if (a.name().equals(name)) return a;
        return null;
    }

    private boolean locked() {
        return active != null && (active.name().equals("ride_home") || active.name().equals("serve_drink"));
    }

    /** A horse can disappear while its rider is paused, hurt or reloading. */
    private boolean lostMount() {
        int cursor = motor.state().activeNode() - 1;
        if (cursor < 0) return false;
        for (int i = cursor; i >= 0; i--) {
            String kind = active.steps().get(i).kind();
            if (kind.equals("dismount")) return false;
            if (kind.equals("mount")) return i != cursor;
        }
        return false;
    }

    private boolean available(Action a, Scene s, boolean riding, Predicate<Action> check) {
        if (a == active || cooldowns.getOrDefault(a.name(), 0L) > s.now()) return false;
        if (riding && !a.name().equals("ride_patrol")) return false;
        if (a.name().equals("serve_drink") && (s.person() == null || distance(s) > 6)) return false;
        if (!a.open(s.clock())) return false;
        if (a.name().equals("carry_supplies") && s.person() == null) return false;
        for (var step : a.steps()) {
            Point point = switch (step.kind()) {
                case "home" -> profile.home();
                case "walk" -> step.point();
                default -> null;
            };
            if (point != null && (profile.determined()
                    ? !Agent.inside(profile, s.clock(), point)
                    : point.distance(profile.home()) > profile.tolerance())) return false;
        }
        return check.test(a);
    }

    private static double distance(Scene s) {
        return s.person().point().distance(s.here());
    }

    public List<Tool> tools(Scene s, boolean riding, Predicate<Action> check, boolean chat) {
        daily.sync(s);
        var out = new ArrayList<Tool>();
        out.add(chat ? CHAT : IDLE);
        if (locked() || !riding && daily.due(s) >= 0) return List.copyOf(out);
        if (!riding) daily.offer(out, s);
        for (var a : repertoire.actions()) {
            if ((chat ? a.conversational() && !a.ambient() : a.ambient()) && available(a, s, riding, check))
                out.add(new Tool(a.name(), a.description()));
        }
        if (s.person() != null) {
            if (!chat && distance(s) <= 5 && s.now() >= nextGreeting)
                out.add(new Tool("greet", "Welcome the nearby visitor in character."));
            if (!chat) out.add(new Tool("watch", "Watch the visitor briefly."));
            if (!riding && distance(s) > 2.2 && distance(s) <= 12 && inside(s, s.person().point())) out.add(APPROACH);
            if (!riding && inside(s, Agent.awayFrom(s.here(), s.person().point()))) out.add(BACK);
        }
        out.add(REST);
        if (!chat && !riding && !profile.determined() && inside(s, s.here()))
            out.add(new Tool("wander", "Explore the area near home."));
        if (!riding && find("ride_home") == null && s.here().distance(profile.home()) > 2
                && s.here().distance(profile.home()) <= 12 && inside(s, profile.home()))
            out.add(new Tool("go_home", "Walk back to my usual home."));
        if (chat) for (var a : repertoire.actions()) {
            if (a.ambient() && a.conversational() && available(a, s, riding, check))
                out.add(new Tool(a.name(), a.description()));
        }
        if (!riding) for (int i = 0; i < profile.route().size(); i++) {
            var stop = profile.route().get(i);
            double d = stop.point().distance(s.here());
            if (!stop.place().isBlank() && d > 1 && d <= 12 && inside(s, stop.point()))
                out.add(new Tool("visit_" + i, "Visit " + stop.place() + "."));
        }
        return List.copyOf(out.subList(0, Math.min(out.size(), 10)));
    }

    private boolean inside(Scene s, Point p) {
        return Agent.inside(profile, s.clock(), s.here()) && Agent.inside(profile, s.clock(), p);
    }

    private void start(Action action, Brain.State saved, UUID visitor) {
        simple = "";
        active = action;
        recipient = visitor;
        var sequence = new ArrayList<ScriptNode>();
        sequence.add(new ScriptNode("sequence", 0, 0, null));
        sequence.addAll(action.steps());
        motion = withTree(sequence, false);
        motor = new Brain(saved);
    }

    private void finish() {
        simple = "";
        exploring = null;
        if (active == null) return;
        active = null;
        motion = null;
        motor = null;
        recipient = null;
        dirty.run();
    }

    /** Resume a mounted 2.0 outing at its physical step. Never replay the old conversation. */
    void migrate(Brain.State old, boolean mounted) {
        if (active != null || !mounted || old.activeNode() < 0 || old.activeNode() >= profile.tree().size()) return;
        var ride = find("ride_home");
        if (ride == null) return;
        int i = old.activeNode();
        // Match the remaining route back from the dismount, including the ranch wait.
        int post = i;
        while (post < profile.tree().size() && !profile.tree().get(post).kind().equals("dismount")
                && profile.tree().get(post).depth() == profile.tree().get(i).depth()) post++;
        if (post >= profile.tree().size() || !profile.tree().get(post).kind().equals("dismount")) return;
        int end = 0;
        while (end < ride.steps().size() && !ride.steps().get(end).kind().equals("dismount")) end++;
        int resumed = end;
        for (int k = post - 1; k >= i; k--) {
            var oldStep = profile.tree().get(k);
            // The old host could save in the saddle during a spoken cue or its pause.
            if (oldStep.kind().equals("say") || oldStep.kind().equals("wait") && k > 0
                    && profile.tree().get(k - 1).kind().equals("say")) continue;
            if (--resumed < 0) return;
            var step = ride.steps().get(resumed);
            if (!step.kind().equals(oldStep.kind()) || !Objects.equals(step.point(), oldStep.point())) return;
        }
        start(ride, new Brain.State(Brain.Phase.FREE, old.eventDay(), 0, old.leg(),
                new Brain.ScriptState(resumed + 1, ride.steps().get(resumed).kind().equals("wait")
                        ? old.script().until() : 0, 0)), null);
        dirty.run();
    }

    private void cancelPlan() {
        if (plan != null) plan.answer().cancel(false);
        plan = null;
    }

    void interaction(long now) {
        cancelPlan();
        nextPlan = now + 120;
        nextGreeting = now + 1200;
    }

    public UUID listener(long now) {
        if (attention != null && now >= attention.until()) attention = null;
        return attention == null ? null : attention.visitor();
    }

    public void release() { attention = null; }

    /** Player attention can interrupt idle wandering, but never a trip, service or required visit. */
    public boolean listen(Scene s, Point spot, int ticks) {
        daily.sync(s);
        if (s.person() == null || daily.due(s) >= 0 || locked()
                || active != null && (!active.ambient() || active.name().equals("ride_patrol"))
                || spot != null && (!inside(s, spot) || spot.distance(s.person().point()) > 3)) return false;
        interaction(s.now());
        finish();
        long end = s.now() + ticks;
        if (spot == null && s.person().id().equals(listener(s.now()))) end = Math.max(end, attention.until());
        attention = new Attention(s.person().id(), spot, end);
        return true;
    }

    public void reset() {
        cancelPlan();
        release();
        recent = "";
        if (active == null || !active.name().equals("ride_home")) finish();
    }

    public void blocked(long now) {
        daily.blocked(now);
        reset();
    }

    boolean canSocial(Scene s) {
        daily.sync(s);
        return listener(s.now()) == null && active == null && (simple.isEmpty() || simple.equals("idle") || simple.equals("wander")
                || s.now() >= until) && daily.due(s) < 0 && !daily.settling(s.now());
    }

    private List<Tool> ambient(Agent agent, Scene scene, World world) {
        var choices = tools(scene, world.riding(), world.available(), false);
        if (choices.size() < 2 || world.riding()) return choices;
        var out = new ArrayList<>(choices);
        // Keep the default and any pending purposes first. Leave room for the
        // character to notice the world even on a profile with a long route.
        int i = 1;
        while (i < out.size() && out.get(i).name().startsWith("ritual_")) i++;
        if (!agent.surroundings().danger()) {
            for (var food : agent.appetite().options()) out.add(i++, food);
            String aim = agent.want(profile) + " " + profile.backstory();
            var places = agent.surroundings().places().stream()
                    .filter(p -> inside(scene, p.point()) && cooldowns.getOrDefault(p.key(), 0L) <= scene.now())
                    .sorted(java.util.Comparator.comparingInt(p -> -interest(agent, p, aim, scene.rain())))
                    .limit(3).toList();
            for (var place : places) out.add(i++, new Tool(place.key(), "Visit " + place.describe() + "."));
        }
        for (var option : ATTENTION)
            if (world.canAttend().test(option.name())) out.add(i++, option);
        return List.copyOf(out.subList(0, Math.min(out.size(), 10)));
    }

    /** Rebuild the offer at commit time. A stale target or absent horse cannot start a new action. */
    public boolean accept(String name, Scene s, boolean riding, Predicate<Action> check, boolean chat) {
        if (name.equals("talk")) return chat;
        if (tools(s, riding, check, chat).stream().noneMatch(t -> t.name().equals(name))) return false;
        release();
        cancelPlan();
        finish();
        nextPlan = s.now() + 120 + stagger;
        if (name.startsWith("ritual_")) {
            // The exact key was just matched against the server's bounded offers.
            daily.start(Integer.parseInt(name.substring("ritual_".length())), s);
            return true;
        }
        recent = name.replace('_', ' ');
        recentUntil = s.now() + 600;
        Action a = find(name);
        if (a != null) {
            recent = a.description();
            start(a, null, a.name().equals("serve_drink") ? s.person().id() : null);
            if (a.cooldownTicks() > 0) cooldowns.put(name, s.now() + a.cooldownTicks());
            dirty.run();
            return true;
        }
        simple = name;
        focus = null;
        target = null;
        until = s.now() + 100;
        switch (name) {
            case "watch", "approach", "step_back" -> {
                focus = s.person().id();
                if (name.equals("step_back")) target = Agent.awayFrom(s.here(), s.person().point());
            }
            case "go_home" -> target = profile.home();
            default -> {
                for (int i = 0; i < profile.route().size(); i++) {
                    if (!name.equals("visit_" + i)) continue;
                    target = profile.route().get(i).point();
                    recent = "Heading to " + profile.route().get(i).place();
                }
            }
        }
        return true;
    }

    private void plan(Agent agent, Scene s, World w) {
        UUID visitor = s.person() == null ? null : s.person().id();
        if (w.talking() || plan != null && !s.audience() && !w.background()) {
            cancelPlan();
            return;
        }
        if (nextPlan == Long.MIN_VALUE) nextPlan = s.now() + stagger;
        if (plan == null && s.now() >= nextPlan) {
            nextPlan = s.now() + 160 + stagger;
            var options = ambient(agent, s, w);
            if (options.size() < 2) return;
            if (w.plan() == null || !s.audience() && (!w.background() || s.now() < nextBackground)) {
                local(agent, s, w, options);
                return;
            }
            nextBackground = s.now() + 800 + stagger * 4;
            plan = new Plan(visitor, s.now(), agent.mind().generation(), purpose(), options,
                    agent.surroundings(), w.plan().apply(options));
        }
        if (plan == null) return;
        if (plan.generation() != agent.mind().generation() || !Objects.equals(visitor, plan.visitor())
                || !purpose().equals(plan.purpose()) || s.now() - plan.tick() > 120) {
            cancelPlan();
            return;
        }
        if (!plan.answer().isDone()) return;
        var pending = plan;
        var answer = pending.answer();
        plan = null;
        if (answer.isCancelled()) return;
        if (answer.isCompletedExceptionally()) {
            local(agent, s, w, ambient(agent, s, w));
            return;
        }
        var response = answer.join();
        if (pending.offered().stream().noneMatch(t -> t.name().equals(response.tool()))) return;
        if (response.tool().startsWith("eat_") || response.tool().startsWith("explore_")) {
            pursue(agent, s, w, response.tool(), pending.view());
        } else if (ATTENTION.stream().anyMatch(t -> t.name().equals(response.tool()))) {
            if (!w.riding() && w.canAttend().test(response.tool()) && w.attend().test(response.tool())) {
                simple = response.tool();
                focus = null;
                target = null;
                until = s.now() + 45;
                recent = simple.replace('_', ' ');
                recentUntil = s.now() + 600;
            }
        } else if (response.tool().equals("greet")) {
            if (s.person() != null && distance(s) <= 5 && s.now() >= nextGreeting) {
                nextGreeting = s.now() + 1200;
                recent = "Greeted the visitor";
                recentUntil = s.now() + 600;
                w.greet().accept(response.text());
            }
        } else accept(response.tool(), s, w.riding(), w.available(), false);
    }

    private void local(Agent agent, Scene s, World w, List<Tool> options) {
        if (w.riding()) return;
        var offered = options.stream().map(Tool::name).toList();
        if (agent.fear() < 45 && agent.fatigue() < 90 && !agent.surroundings().danger()) {
            String meal = agent.appetite().prefer(agent.want(profile) + " " + profile.life().goal(), profile.backstory());
            if (offered.contains(meal)) {
                pursue(agent, s, w, meal, agent.surroundings());
                return;
            }
            String aim = agent.want(profile) + " " + profile.backstory();
            for (var key : offered) for (var p : agent.surroundings().places()) {
                if (key.equals(p.key()) && interest(agent, p, aim, s.rain()) >= 50) {
                    pursue(agent, s, w, key, agent.surroundings());
                    return;
                }
            }
        }
        String choice = agent.localChoice(profile, s, offered);
        if (!choice.isEmpty()) accept(choice, s, false, w.available(), false);
    }

    private static int interest(Agent agent, Surroundings.Place p, String aim, boolean rain) {
        if (rain && p.site() == Surroundings.Site.SHELTER) return 150;
        return agent.traits().curiosity() - p.distance() * 2 + (p.site().matches(aim) ? 80 : 0)
                - (agent.memory().remembers(p.label()) ? 70 : 0);
    }

    /** Ambient-only actions. A matching category cannot redirect a stale decision to a different block. */
    private void pursue(Agent agent, Scene s, World w, String key, Surroundings original) {
        if (w.riding() || w.talking() || agent.surroundings().danger() || daily.due(s) >= 0) return;
        if (key.startsWith("eat_")) {
            if (!agent.appetite().eat(key, s.now())) return;
            w.meal().accept(key);
            target = null;
            until = s.now() + 35;
            recent = "Ate " + key.substring(4);
        } else {
            var place = original.places().stream().filter(p -> p.key().equals(key)).findFirst().orElse(null);
            if (place == null || !inside(s, place.point()) || !w.valid().test(place)
                    || agent.surroundings().places().stream().noneMatch(p -> p.key().equals(key)
                    && p.point().equals(place.point()) && p.source().equals(place.source()))) return;
            exploring = place;
            target = place.point();
            until = s.now() + 160;
            recent = "Heading to " + place.label();
            cooldowns.put(key, s.now() + 900);
            dirty.run();
        }
        simple = key;
        focus = null;
        recentUntil = s.now() + 600;
    }

    Decision tick(Agent agent, Scene s, World w, Sense sense, Brain.Step routine) {
        daily.sync(s);
        if (active == null && s.now() >= until) finish();
        if (listener(s.now()) != null) {
            Point spot = attention.spot();
            if (s.person() == null || !s.person().id().equals(attention.visitor()) || w.riding()
                    || daily.due(s) >= 0 || agent.fear() >= 50 || agent.surroundings().danger()
                    || spot != null && (!inside(s, spot) || spot.distance(s.person().point()) > 5)) {
                release();
            } else {
                boolean walking = spot != null && !spot.equals(s.here()) && distance(s) > 2.5;
                return new Decision(new Brain.Step(walking ? Brain.Action.WALK : Brain.Action.IDLE,
                        walking ? spot : s.here(), routine.phase()), walking ? Intent.APPROACH : Intent.WATCH);
            }
        }
        if (agent.social().busy(s.now()) && !w.riding() && !w.talking() && canSocial(s)) {
            cancelPlan();
            finish();
            var meeting = agent.social().walk();
            boolean walk = meeting != null && inside(s, meeting) && meeting.distance(s.here()) > 1.5;
            return new Decision(new Brain.Step(walk ? Brain.Action.WALK : Brain.Action.IDLE,
                    walk ? meeting : s.here(), routine.phase()), Intent.SOCIAL);
        }
        if (active == null && !w.riding()) {
            int due = daily.due(s);
            if (due >= 0 && !daily.traveling()) {
                cancelPlan();
                finish();
                daily.start(due, s);
            }
        }
        if (active == null && simple.isEmpty() && !daily.traveling()) plan(agent, s, w);
        if (daily.traveling() && !w.riding()) {
            if (!daily.arrive(agent, s))
                return new Decision(new Brain.Step(Brain.Action.WALK, daily.destination(), routine.phase()), Intent.VISIT);
            // Give the character a moment to take in the place, then decide how to pursue the goal.
            nextPlan = s.now() + 20;
            return new Decision(new Brain.Step(Brain.Action.IDLE, s.here(), routine.phase()), Intent.VISIT);
        }
        if (active != null) {
            if ((!w.riding() && lostMount()) || (recipient != null &&
                    (s.person() == null || !recipient.equals(s.person().id()) || distance(s) > 6))) {
                finish();
                return new Decision(routine, Intent.ROUTINE);
            }
            var step = motor.tick(motion, s.here(), s.clock(), s.now(), Double.POSITIVE_INFINITY,
                    s.rain(), () -> false, Oracle.NONE, null, sense);
            if (motor.state().activeNode() < 0) {
                finish();
                nextPlan = s.now() + 20;
            }
            dirty.run();
            return new Decision(step, Intent.PERFORM);
        }
        if (simple.isEmpty() && daily.settling(s.now()))
            return new Decision(new Brain.Step(Brain.Action.IDLE, s.here(), routine.phase()), Intent.VISIT);
        if (simple.isEmpty()) return new Decision(routine, Intent.ROUTINE);
        if (simple.startsWith("eat_"))
            return new Decision(new Brain.Step(Brain.Action.IDLE, s.here(), routine.phase()), Intent.EAT);
        if (exploring != null && (agent.surroundings().danger() || !w.valid().test(exploring))) {
            finish();
            return new Decision(routine, Intent.ROUTINE);
        }
        if (exploring != null && target.distance(s.here()) <= 1) {
            agent.observe(null, "", Memory.Event.VISIT, exploring.label(), s.now());
            recent = "Visited " + exploring.label();
            exploring = null;
            target = null;
            until = s.now() + 50;
        }
        if (simple.equals("wander")) return new Decision(routine, Intent.ROUTINE);
        if (focus != null && (s.person() == null || !focus.equals(s.person().id()))) {
            finish();
            return new Decision(routine, Intent.ROUTINE);
        }
        var intent = switch (simple) {
            case "watch" -> Intent.WATCH;
            case "approach" -> Intent.APPROACH;
            case "step_back" -> Intent.RETREAT;
            case "rest", "idle" -> Intent.REST;
            case "go_home" -> Intent.HOME;
            case "work_nearby", "nod_neighbour", "watch_horse" -> Intent.ATTEND;
            default -> Intent.VISIT;
        };
        Point goal = intent == Intent.APPROACH ? s.person().point() : target;
        if (goal != null && (!inside(s, goal) || goal.distance(s.here()) > 12)) {
            finish();
            return new Decision(routine, Intent.ROUTINE);
        }
        boolean walk = goal != null && goal.distance(s.here()) > (intent == Intent.APPROACH ? 2.2 : 1);
        return new Decision(new Brain.Step(walk ? Brain.Action.WALK : Brain.Action.IDLE,
                walk ? goal : s.here(), routine.phase()), intent);
    }
}
