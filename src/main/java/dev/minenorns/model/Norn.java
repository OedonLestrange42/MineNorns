package dev.minenorns.model;

import java.util.List;
import java.util.UUID;

/** Immutable authored data. Runtime movement and event progress live in Brain. */
public record Norn(UUID id, String name, String skin, String gender, Point home,
                   boolean determined, int tolerance, List<Stop> route, List<String> dialogue,
                   boolean alive, Excursion event, List<ScriptNode> tree, String backstory, Life life) {
    public Norn {
        route = List.copyOf(route);
        dialogue = List.copyOf(dialogue);
        tree = tree == null ? List.of() : List.copyOf(tree);
        backstory = backstory == null ? "" : backstory;
        life = life == null ? Life.EMPTY : life;
    }

    public Norn(UUID id, String name, String skin, String gender, Point home,
                boolean determined, int tolerance, List<Stop> route, List<String> dialogue,
                boolean alive, Excursion event, List<ScriptNode> tree, String backstory) {
        this(id, name, skin, gender, home, determined, tolerance, route, dialogue, alive, event, tree, backstory, Life.EMPTY);
    }

    public Norn(UUID id, String name, String skin, String gender, Point home,
                boolean determined, int tolerance, List<Stop> route, List<String> dialogue,
                boolean alive, Excursion event, List<ScriptNode> tree) {
        this(id, name, skin, gender, home, determined, tolerance, route, dialogue, alive, event, tree, "");
    }

    public Norn(UUID id, String name, String skin, String gender, Point home,
                boolean determined, int tolerance, List<Stop> route, List<String> dialogue,
                boolean alive, Excursion event) {
        this(id, name, skin, gender, home, determined, tolerance, route, dialogue, alive, event, List.of(), "");
    }

    public Norn withLife(boolean living) {
        return new Norn(id, name, skin, gender, home, determined, tolerance, route, dialogue, living, event, tree, backstory, life);
    }
}
