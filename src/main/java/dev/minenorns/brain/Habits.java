package dev.minenorns.brain;

import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import dev.minenorns.model.ScriptNode;

import java.util.Locale;
import java.util.SplittableRandom;

/** Small per-actor decisions between authored actions. Nothing here writes the script cursor. */
public final class Habits {
    public enum Interest { NEIGHBOUR, VISITOR, WORK, HORSE, WATCH, REST }
    public enum Trade { GUARD, RANCH, SERVICE, CRAFT, TRAVELLER, SLEEPER, LOCAL }
    public record Beat(Interest interest, int ticks) {}

    private final Norn npc;
    private final Trade trade;
    private final SplittableRandom random;
    private final double pace;
    private Interest previous;
    private long visitorAfter;
    private long socialAfter;

    public Habits(Norn npc) {
        this.npc = npc;
        random = new SplittableRandom(npc.id().getLeastSignificantBits() ^ npc.id().getMostSignificantBits());
        trade = occupation((npc.name() + " " + npc.backstory()).toLowerCase(Locale.ROOT));
        pace = switch (trade) {
            case SLEEPER -> 0.48;
            case GUARD, TRAVELLER -> 0.82;
            default -> 0.7;
        } + random.nextDouble(-0.04, 0.05);
    }

    private static Trade occupation(String text) {
        if (text.matches(".*\\b(sheriff|guard|deputy|patrol|watchman)\\b.*")) return Trade.GUARD;
        if (text.matches(".*\\b(rancher|cowboy|stable|farmer|herder)\\b.*")) return Trade.RANCH;
        if (text.matches(".*\\b(bartender|innkeeper|shopkeeper|merchant|hostess|madam)\\b.*")) return Trade.SERVICE;
        if (text.matches(".*\\b(smith|blacksmith|baker|carpenter|card player|librarian)\\b.*")) return Trade.CRAFT;
        if (text.matches(".*\\b(newcomer|guest|traveller|traveler|excited|mischievous)\\b.*")) return Trade.TRAVELLER;
        if (text.matches(".*\\b(sleeping|sleepy|exhausted)\\b.*")) return Trade.SLEEPER;
        return Trade.LOCAL;
    }

    public Trade trade() { return trade; }

    public boolean resting(long day) {
        int time = Math.floorMod(day, Brain.DAY_TICKS);
        return trade == Trade.SLEEPER || (trade != Trade.GUARD && trade != Trade.SERVICE
                && time >= 13_000 && time < 23_000);
    }

    /** Free wandering never uses the previous random destination as the centre of its range. */
    public int radius(long day, boolean raining) {
        int cap = resting(day) ? 3 : raining ? 5 : 14;
        return Math.min(cap, npc.tolerance());
    }

    public boolean inside(Point point, int radius) {
        return npc.home().distance(point) <= radius;
    }

    /** A script may deliberately pause at the end of a long trip. Do not pull it home mid-scene. */
    public boolean atAllowedStop(Point point) {
        if (inside(point, Math.min(14, npc.tolerance()))) return true;
        return npc.tree().stream().anyMatch(node -> node.kind().equals("walk")
                && node.point().distance(point) <= Math.min(3, npc.tolerance()));
    }

    public int pause(long day) {
        return resting(day) ? random.nextInt(140, 241) : random.nextInt(45, 126);
    }

    public double pace(boolean raining) {
        return pace + random.nextDouble(-0.06, 0.06) + (raining ? 0.13 : 0);
    }

    /** Protect dialogue staging, e.g. the wait between handing over an item and speaking. */
    public boolean everyday(int index) {
        if (index < 0) return true;
        var tree = npc.tree();
        ScriptNode leaf = tree.get(index);
        if (!leaf.kind().equals("wait") && !leaf.kind().equals("walk") && !leaf.kind().equals("home")
                && !leaf.kind().equals("wander")) return false;
        int depth = leaf.depth();
        for (int i = index - 1; i >= 0; i--) {
            ScriptNode node = tree.get(i);
            if (node.depth() < depth) {
                if (!node.kind().equals("sequence")) break;
                depth = node.depth();
            } else if (node.depth() == depth) {
                switch (node.kind()) {
                    case "nearby", "heard", "player_item", "say", "listen", "reply", "drop", "mount" -> {
                        return false;
                    }
                    case "emote" -> {
                        if (node.text().equalsIgnoreCase("face") || node.text().equalsIgnoreCase("approach"))
                            return false;
                    }
                }
            }
        }
        return true;
    }

    /** Weighted choices have a short memory, so a busy street does not become a staring contest. */
    public Beat choose(long now, long day, boolean neighbour, boolean visitor, boolean work, boolean horse) {
        boolean quiet = resting(day);
        int[] weights = {
                neighbour && now >= socialAfter ? (trade == Trade.SERVICE || trade == Trade.TRAVELLER ? 55 : 34) : 0,
                visitor && now >= visitorAfter ? (trade == Trade.GUARD || trade == Trade.SERVICE ? 50 : 26) : 0,
                work ? (trade == Trade.CRAFT || trade == Trade.SERVICE ? 65 : 31) : 0,
                horse ? (trade == Trade.RANCH ? 80 : 16) : 0,
                trade == Trade.GUARD ? 55 : 20,
                quiet ? 140 : 7
        };
        if (previous != null && !quiet) weights[previous.ordinal()] /= 4;
        int total = 0;
        for (int weight : weights) total += weight;
        int pick = random.nextInt(total);
        int i = 0;
        while (pick >= weights[i]) pick -= weights[i++];
        previous = Interest.values()[i];
        if (previous == Interest.VISITOR) visitorAfter = now + random.nextInt(125, 245);
        if (previous == Interest.NEIGHBOUR) acknowledge(now);
        int duration = switch (previous) {
            case REST -> quiet ? random.nextInt(60, 121) : 28;
            case VISITOR -> random.nextInt(16, 36);
            case NEIGHBOUR, WORK, HORSE -> random.nextInt(28, 56);
            case WATCH -> random.nextInt(23, 48);
        };
        return new Beat(previous, duration);
    }

    public void acknowledge(long now) {
        socialAfter = now + random.nextInt(145, 281);
    }
}
