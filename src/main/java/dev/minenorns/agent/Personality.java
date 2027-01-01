package dev.minenorns.agent;

import dev.minenorns.model.Norn;

import java.util.Locale;
import java.util.SplittableRandom;

/** Stable across revival and reload. Explicit character cues override the seeded variation. */
public record Personality(int curiosity, int sociability, int confidence) {
    public static Personality of(Norn npc) {
        var rng = new SplittableRandom(npc.id().getMostSignificantBits() ^ npc.id().getLeastSignificantBits());
        String role = npc.backstory().toLowerCase(Locale.ROOT);
        return new Personality(
                trait(role, rng, "curious|inquisitive|好奇", "cautious|谨慎"),
                trait(role, rng, "outgoing|friendly|sociable|热情|外向", "shy|loner|reserved|害羞|内向"),
                trait(role, rng, "brave|bold|fearless|勇敢", "timid|nervous|胆小"));
    }

    private static int trait(String role, SplittableRandom rng, String high, String low) {
        int base = rng.nextInt(25, 76);
        if (role.matches(".*(" + low + ").*")) return 15;
        if (role.matches(".*(" + high + ").*")) return 85;
        return base;
    }

    public String describe() {
        return (curiosity >= 60 ? "curious" : "careful") + ", "
                + (sociability >= 50 ? "sociable" : "reserved") + ", "
                + (confidence >= 50 ? "confident" : "hesitant");
    }
}
