package dev.minenorns.api;

import dev.minenorns.NornEntity;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Norn;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerLevel;

/** Register listeners from a Fabric common initializer. Both callbacks execute on the server thread. */
public final class NornEvents {
    private NornEvents() {}

    @FunctionalInterface
    public interface AllowExcursion {
        /** Called only after built-in checks pass. A veto leaves today's excursion available. */
        boolean allow(ServerLevel level, NornEntity actor, Norn norn);
    }

    @FunctionalInterface
    public interface PhaseChanged {
        /** Observes transitions made by the running behavior tree after its new state has been stored. */
        void changed(ServerLevel level, NornEntity actor, Norn norn, Brain.Phase previous, Brain.Phase current);
    }

    public static final Event<AllowExcursion> ALLOW_EXCURSION =
            EventFactory.createArrayBacked(AllowExcursion.class, listeners -> (level, actor, norn) -> {
                for (var listener : listeners) {
                    if (!listener.allow(level, actor, norn)) return false;
                }
                return true;
            });

    public static final Event<PhaseChanged> PHASE_CHANGED =
            EventFactory.createArrayBacked(PhaseChanged.class, listeners -> (level, actor, norn, before, after) -> {
                for (var listener : listeners) listener.changed(level, actor, norn, before, after);
            });
}
