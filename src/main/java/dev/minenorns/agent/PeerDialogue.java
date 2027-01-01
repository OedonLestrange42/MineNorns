package dev.minenorns.agent;

import dev.minenorns.agent.Society.Resident;
import dev.minenorns.agent.Society.World;
import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient.PeerRequest;
import dev.minenorns.jev.JevClient.RoleResponse;
import dev.minenorns.jev.JevClient.Tool;
import dev.minenorns.model.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Keep the untrusted words, the agreed activity and its physical destination separate. */
final class PeerDialogue {
    private PeerDialogue() {}

    record Invitation(String label, Point target, Surroundings.Place landmark) {
        String use() { return landmark == null ? "spend time together" : landmark.site().use; }
        String describe() { return Context.inline("Meet at " + label + " soon to " + use(), 145); }

        boolean valid(Resident a, Resident b, World world) {
            return a.inside(target) && b.inside(target)
                    && (!a.ticking() ? landmark == null : world.safe(a, target, landmark));
        }

        int interest(Resident a, Resident b) {
            String goal = a.npc().life().goal() + " " + a.agent().want(a.npc());
            int score = overlap(label + " " + use(), goal) * 30;
            if (landmark != null && landmark.site().matches(goal + " " + a.npc().backstory())) score += 25;
            if (a.agent().memory().remembers(label)) score -= 6;
            var bond = a.social().bond(b.id());
            if (bond != null && bond.event().endsWith(label)) score -= 35;
            return score;
        }
    }

    static int overlap(String a, String b) {
        var terms = Grounding.terms(a);
        terms.retainAll(Grounding.terms(b));
        return terms.size();
    }

    static List<Invitation> places(Resident a, Resident b, World world) {
        var map = new LinkedHashMap<Point, Invitation>();
        for (var host : List.of(a, b)) {
            for (var stop : host.npc().route())
                if (!stop.place().isBlank()) map.putIfAbsent(stop.point(),
                        new Invitation(Context.inline(stop.place(), 64), stop.point(), null));
        }
        if (a.ticking()) for (var p : a.agent().surroundings().places())
            map.putIfAbsent(p.point(), new Invitation(p.label(), p.point(), p));
        for (var host : List.of(a, b)) map.putIfAbsent(host.npc().home(),
                new Invitation(host.npc().name() + "'s place", host.npc().home(), null));
        return map.values().stream().filter(i -> i.valid(a, b, world))
                .sorted(Comparator.comparingInt((Invitation i) -> i.interest(a, b) + i.interest(b, a)).reversed())
                .limit(4).toList();
    }

    static List<Tool> opening(List<Invitation> places) {
        var choices = new ArrayList<Tool>();
        choices.add(new Tool("chat", "Start a conversation about something on my mind."));
        choices.add(new Tool("pass", "Keep to myself for now."));
        for (int i = 0; i < places.size(); i++)
            choices.add(new Tool("invite_" + i, "Invite them. " + places.get(i).describe()));
        return List.copyOf(choices);
    }

    static List<Tool> answers(Invitation proposal) {
        if (proposal == null) return List.of(new Tool("reply", "Answer in character, without making a commitment."));
        return List.of(new Tool("decline", "Decline the invitation for my own reasons."),
                new Tool("accept", "Agree. " + proposal.describe()));
    }

    static PeerRequest request(Resident me, Resident other, String line, List<Tool> choices) {
        return new PeerRequest(me.agent().role().persona(), state(me, other),
                Context.inline(other.npc().name(), 40), line, choices);
    }

    static String state(Resident me, Resident other) {
        var a = me.agent();
        var bond = other == null ? me.social().latest() : me.social().bond(other.id());
        var hour = (Math.floorMod(me.scene().clock(), Brain.DAY_TICKS) / 1000 + 6) % 24;
        var state = new StringBuilder().append(hour).append(":00, ")
                .append(me.scene().rain() ? "rainy. " : "clear. ").append(a.traits().describe())
                .append(". Current priority: ").append(a.want(me.npc())).append(". ").append(a.appetite().describe())
                .append(". Fatigue ").append(a.fatigue()).append("/100. ")
                .append(me.ticking() ? a.surroundings().summary() : "Away from view. No fresh observations.");
        if (!a.role().purpose().isBlank()) state.append(" Current purpose: ").append(a.role().purpose());
        if (other == null) {
            var names = me.npc().route().stream().filter(s -> !s.place().isBlank() && me.inside(s.point()))
                    .map(s -> s.place()).distinct().limit(4).toList();
            if (!names.isEmpty()) state.append(" Known places: ").append(String.join(", ", names)).append(".");
        }
        if (bond == null && other != null) state.append(" We haven't spoken before.");
        if (bond != null) state.append(" Relationship with ").append(bond.name()).append(": ").append(bond.relation())
                .append(". Trust ").append(bond.trust()).append(". ").append(bond.event())
                .append(". ").append(bond.name()).append(" last said “").append(bond.words()).append("”.");
        for (var place : a.memory().visits(me.npc().life().goal(), 2))
            state.append(" ").append(me.npc().name()).append(" visited ").append(place).append(".");
        return Context.inline(state.toString(), 1500);
    }

    private static boolean chinese(Resident me) {
        return me.agent().role().persona().codePoints().anyMatch(c -> Character.UnicodeScript.of(c)
                == Character.UnicodeScript.HAN);
    }

    static RoleResponse localOpening(Resident me, Resident other, List<Invitation> offers) {
        boolean zh = chinese(me);
        var bond = me.social().bond(other.id());
        int sociable = me.agent().traits().sociability() + (bond == null ? 0 : bond.trust());
        if (!offers.isEmpty()) {
            var offer = offers.getFirst();
            int desire = offer.interest(me, other);
            if (desire > 0 || desire >= 0 && sociable >= 65)
                return new RoleResponse("invite_0", zh ? "要不要一起去" + offer.label() + "？"
                        : "Shall we meet at " + offer.label() + " and " + offer.use() + "?");
        }
        if (sociable < 20 && bond == null) return new RoleResponse("pass", "");
        if (bond != null && bond.event().startsWith("Met at ")) {
            String label = bond.event().substring(7);
            return new RoleResponse("chat", zh ? "还记得上回一起去" + label + "吗？" : "Remember our visit to " + label + "?");
        }
        return new RoleResponse("chat", zh ? "今天过得怎么样，" + other.npc().name() + "？"
                : "How's your day going, " + other.npc().name() + "?");
    }

    static RoleResponse localReply(Resident me, Resident other, Invitation proposal) {
        boolean zh = chinese(me);
        if (proposal == null) {
            var visits = me.agent().memory().visits(me.npc().life().goal(), 1);
            if (!visits.isEmpty()) return new RoleResponse("reply",
                    zh ? "我刚去过" + visits.getFirst() + "。" : "I visited " + visits.getFirst() + ".");
            return new RoleResponse("reply", zh ? "见到你真好。" : "It's good to see you.");
        }
        var bond = me.social().bond(other.id());
        int willingness = me.agent().traits().sociability() + proposal.interest(me, other)
                + (bond == null ? 0 : bond.trust()) - me.agent().fatigue() / 2;
        if (willingness < 45 || me.agent().appetite().hunger() >= 75)
            return new RoleResponse("decline", zh ? "我还有点事，下次吧。" : "I've got something to do. Another time?");
        return new RoleResponse("accept", zh ? "好，我们在" + proposal.label() + "见。"
                : "Yes, I'll see you at " + proposal.label() + ".");
    }
}
