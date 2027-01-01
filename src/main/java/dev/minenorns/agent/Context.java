package dev.minenorns.agent;

import dev.minenorns.brain.Brain;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Stop;

import java.util.List;
import java.util.UUID;

/** Per-task budgets in UTF-16 units. Reserve each field before adding optional facts. */
public final class Context {
    public enum Task {
        MATCH(420), SENSE(950), CHOOSE(1050), REPLY(1120), PLAN(960), SPEAK(1350),
        ROLE(1400), ACT(1150);
        public final int budget;
        Task(int budget) { this.budget = budget; }

        public static Task forKey(String key) {
            return switch (key.split(":", 2)[0]) {
                case "heard" -> MATCH;
                case "sense" -> SENSE;
                case "reply" -> REPLY;
                case "plan" -> PLAN;
                default -> CHOOSE;
            };
        }
    }

    public record Facts(String surroundings, String held, String personItem) {}

    private final StringBuilder out = new StringBuilder();
    private final Task task;

    private Context(Task task) { this.task = task; }

    public static String compose(Task task, Norn npc, Agent agent, Brain.State state,
                                 Agent.Scene scene, Facts facts, String query) {
        Context ctx = new Context(task);
        var p = scene.person();
        Mind.Heard heard = agent.mind().heard(scene.now());
        if (task == Task.MATCH) {
            if (heard != null) ctx.add("Latest message from " + inline(heard.speakerName(), 32), heard.text(), 300);
            return ctx.out.toString();
        }
        UUID who = p == null ? null : p.id();
        boolean current = heard != null && heard.speakerId().equals(who);
        boolean role = task == Task.ROLE || task == Task.ACT;
        boolean dialogue = task == Task.SPEAK || task == Task.REPLY || task == Task.ROLE;
        if (!role) ctx.add("You are " + inline(npc.name(), 40) + " (" + inline(npc.gender(), 24) + ").",
                npc.backstory().isBlank() ? "You live in this town." : npc.backstory(), task == Task.PLAN ? 112 : 200);
        if (!role && current && task != Task.SPEAK && (heard.addressed() || task == Task.SENSE)) {
            ctx.add(heard.addressed() ? "Addressed to you" : "Overheard", heard.text(), dialogue ? 256 : 148);
        }
        String mood = agent.traits().describe() + (agent.fatigue() > 60 ? ", tired" : "")
                + (agent.fear() > 25 ? ", frightened" : "");
        ctx.add("Mood", mood, 75);
        if (p != null) {
            var bond = agent.memory().bond(who);
            String relation = bond.familiarity() == 0 ? "unfamiliar"
                    : bond.resentment() >= 20 || bond.trust() < 0 ? "distrusted"
                    : bond.affection() >= 20 ? "a dear friend" : bond.trust() >= 5 ? "trusted" : "acquaintance";
            ctx.add("Visitor", p.name() + ", " + Math.round(scene.here().distance(p.point())) + " blocks away, "
                    + relation + ". " + agent.memory().reverie(who), 130);
        }

        int hour = (Math.floorMod(scene.clock(), Brain.DAY_TICKS) / 1000 + 6) % 24;
        String where = scene.here().distance(npc.home()) <= 1 ? "at my usual post" : "away from my post";
        for (Stop s : npc.route()) {
            if (!s.place().isEmpty() && s.point().distance(scene.here()) <= 1) {
                where = "at " + s.place();
                break;
            }
        }
        ctx.add("Now", hour + ":00, " + (scene.rain() ? "rain, " : "") + where + ", "
                + state.phase().name().toLowerCase(java.util.Locale.ROOT), 90);
        if (task == Task.SPEAK) ctx.add("Voice / facts", Grounding.relevant(query, npc.dialogue()), 160);
        if (role) {
            ctx.add("Current purpose", agent.role().purpose(), 80);
            ctx.add("Currently doing", agent.role().activity().isBlank() ? agent.dolores().action() : agent.role().activity(), 96);
            ctx.add("Recent activity", agent.role().recent(scene.now()), 80);
        }
        if (task == Task.ROLE) {
            boolean zh = (query.isBlank() ? npc.backstory() : query).codePoints()
                    .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
            Pursuits work = agent.dolores().pursuits();
            ctx.add("Work log", work.deeds().evidence(scene, npc.home(),
                    query.matches("(?is).*(昨天|昨日|昨晚|yesterday|last night).*")), 252);
            ctx.add("Your flower", work.deeds().flower(who, scene, npc.home()), 44);
            ctx.add("Horse in view", agent.surroundings().places().stream()
                    .anyMatch(site -> site.site() == Surroundings.Site.HORSE) ? "seen" : "unconfirmed", 16);
            ctx.add("Own plan", work.active() ? work.intention(zh) : agent.want(npc), 135);
            ctx.add("Personal project", work.motive(zh), 145);
            ctx.add("At bedtime", work.interrupted(zh), 105);
            if (who != null) ctx.add("Will put work aside", agent.dolores().willing(who, scene.now()) ? "maybe" : "no", 12);
            ctx.add("Field notes", work.recent(zh, Math.floorDiv(scene.clock(), Brain.DAY_TICKS)), 160);
            if (who != null) {
                var history = agent.memory().snapshot().episodes().reversed().stream()
                        .filter(e -> who.equals(e.person()) && e.tick() < (current ? heard.tick() : scene.now())).toList();
                history.stream().map(Memory.Episode::introduction).filter(x -> !x.isEmpty())
                        .findFirst().ifPresent(n -> ctx.add("Introduced as", n, 24));
                history.stream().filter(e -> e.event() == Memory.Event.GIFT).findFirst()
                        .ifPresent(e -> ctx.add("Gift received", e.detail(), 32));
                agent.memory().statements(who, query, current ? heard.tick() : scene.now())
                        .forEach(e -> ctx.add("Remembered words", e, 96));
            }
            int price = Grounding.price(query, npc.dialogue());
            if (price >= 0) ctx.add("Price fact", npc.dialogue().get(price), 190);
            if (who != null && Grounding.recallQuestion(query))
                ctx.add("Promise record", Grounding.recall(agent.memory(), who, query,
                        current ? heard.tick() : scene.now()), 240);
            if (who != null) {
                var turns = agent.mind().conversation(who, scene.now());
                // Prefer the last full exchange when the state is near its wire budget.
                for (var turn : turns.reversed()) {
                    if (task.budget - ctx.out.length() < 206) break;
                    ctx.add("Earlier visitor", turn.heard().isBlank() ? "…" : turn.heard(), 80);
                    ctx.add("Already said", turn.said(), 85);
                }
            }
        }
        if (task == Task.SENSE || task == Task.CHOOSE || role) {
            if (role) {
                ctx.add("Want", agent.want(npc), 160);
                ctx.add("Appetite", agent.appetite().describe(), 80);
                ctx.add("Meeting", agent.social().commitment(), 120);
                var peer = agent.social().latest();
                if (peer != null) ctx.add("Neighbour", peer.name() + " (" + peer.relation() + "). " + peer.event(), 120);
                ctx.add("Nearby", agent.surroundings().summary(), 260);
            }
            ctx.add("In sight", facts.surroundings(), 100);
            ctx.add("You hold", facts.held(), 42);
        }
        ctx.add("Visitor holds", facts.personItem(), 48);

        if (task != Task.SENSE) {
            String topic = current && task != Task.SPEAK && !role ? heard.text() : query;
            long before = current ? heard.tick() : scene.now();
            List<String> recall = agent.memory().recall(who, topic, dialogue ? 2 : 1, before);
            for (String episode : recall) ctx.add("Memory", episode, 155);
            for (String moment : agent.mind().recent(who, scene.now())) {
                if (current && moment.contains(heard.text()) || recall.stream().anyMatch(s -> s.contains(moment))) continue;
                ctx.add("Recent", moment, 120);
                break;
            }
        }
        if (task == Task.ROLE && agent.role().ranch()) ctx.add("Your home", "The ranch outside town.", 48);
        return ctx.out.toString();
    }

    private void add(String key, String value, int cap) {
        if (value == null || value.isBlank()) return;
        String prefix = (out.isEmpty() ? "" : "\n") + key + (key.endsWith(".") ? " " : ": ");
        int space = task.budget - out.length() - prefix.length();
        if (space >= 16) out.append(prefix).append(inline(value, Math.min(space, cap)));
    }

    public static String inline(String value, int max) {
        if (value == null) return "";
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < value.length();) {
            int c = value.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isISOControl(c) || Character.isWhitespace(c) || Character.getType(c) == Character.FORMAT
                    || Character.getType(c) == Character.SURROGATE || c == '§') c = ' ';
            if (line.length() + Character.charCount(c) > max) break;
            line.appendCodePoint(c);
        }
        return line.toString().strip();
    }
}
