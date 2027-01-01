package dev.minenorns;

import dev.minenorns.model.Excursion;
import dev.minenorns.model.Life;
import dev.minenorns.model.Norn;

import java.util.List;

/** Shared by the save migration and the server-side editor, including older clients. */
final class DoloresProfile {
    private DoloresProfile() {}

    static boolean matches(String name) {
        return dev.minenorns.agent.Dolores.matches(name);
    }

    /** Named stops are spatial memories. No departure times, scripts or appointments control her. */
    static Norn profile(Norn source) {
        var places = source.route().stream().filter(stop -> !stop.place().isEmpty()).toList();
        var life = new Life(source.life().goal(), source.life().boundary(), List.of());
        return new Norn(source.id(), source.name(), source.skin(), source.gender(), source.home(),
                false, source.tolerance(), places, source.dialogue(), source.alive(),
                new Excursion(false, 0, 0, false, source.home(), 0), List.of(), source.backstory(), life);
    }
}
