package dev.minenorns.brain;

import java.util.List;

@FunctionalInterface
public interface Oracle {
    double[] UNAVAILABLE = new double[0];

    /** null = still thinking; UNAVAILABLE = use the rule fallback; otherwise one probability per option. */
    double[] ask(String key, String question, List<String> options);

    Oracle NONE = (k, q, o) -> UNAVAILABLE;
}
