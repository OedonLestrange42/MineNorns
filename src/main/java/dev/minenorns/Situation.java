package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.jev.Mind;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Builds a compact second-person state snapshot for Jev decisions. */
final class Situation {
    private static final int MAX_CHARS = 1500;

    private Situation() {}

    static String describe(ServerLevel level, NornEntity entity, Norn norn, Brain.State state, Mind mind) {
        StringBuilder sb = new StringBuilder(512);
        String backstory = norn.backstory().isBlank() ? "You live in this town." : norn.backstory();
        sb.append("You are ").append(norn.name()).append(" (").append(norn.gender()).append("). ")
                .append(backstory).append('\n');

        long dayTick = Math.floorMod(level.getOverworldClockTime(), Brain.DAY_TICKS);
        int hour24 = (int) ((dayTick / 1000L + 6L) % 24L);
        int minute = (int) ((dayTick % 1000L) * 60L / 1000L);
        int hour12 = hour24 % 12 == 0 ? 12 : hour24 % 12;
        String period = hour24 >= 5 && hour24 < 12 ? "morning"
                : hour24 >= 12 && hour24 < 17 ? "afternoon"
                : hour24 >= 17 && hour24 < 21 ? "evening" : "night";
        sb.append(String.format(Locale.ROOT, "It is about %d:%02d %s", hour12, minute, period));
        if (level.isRaining()) sb.append(", and it is raining");
        sb.append(".\n");

        long distHome = Math.round(entity.point().distance(norn.home()));
        sb.append(distHome <= 1 ? "You are at home." : "You are " + distHome + " blocks from home.");
        if (norn.determined()) {
            Point scheduled = Brain.scheduled(norn, level.getOverworldClockTime());
            String dest = scheduled.equals(norn.home()) ? "home"
                    : "the spot at " + scheduled.x() + ", " + scheduled.y() + ", " + scheduled.z();
            sb.append(" Your routine has you going to ").append(dest).append('.');
            Brain.Phase phase = state.phase();
            if (phase == Brain.Phase.OUTBOUND || phase == Brain.Phase.VISIT || phase == Brain.Phase.RETURN) {
                sb.append(" You are on your daily outing.");
            }
        }
        sb.append('\n');

        List<ServerPlayer> nearby = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (!player.isSpectator() && player.isAlive() && entity.distanceToSqr(player) <= 16.0 * 16.0) {
                nearby.add(player);
            }
        }
        nearby.sort(Comparator.comparingDouble(entity::distanceToSqr));
        if (nearby.isEmpty()) {
            sb.append("Nobody is nearby.");
        } else {
            sb.append("People nearby: ");
            int count = Math.min(4, nearby.size());
            for (int i = 0; i < count; i++) {
                if (i > 0) sb.append(", ");
                ServerPlayer p = nearby.get(i);
                long dist = Math.round(entity.distanceTo(p));
                sb.append(p.getScoreboardName()).append(" (").append(dist).append(" blocks away");
                ItemStack held = p.getMainHandItem();
                if (!held.isEmpty()) sb.append(", holding ").append(held.getHoverName().getString());
                sb.append(')');
            }
            sb.append('.');
        }

        List<NornEntity> otherNorns = level.getEntitiesOfClass(NornEntity.class, entity.getBoundingBox().inflate(12),
                e -> e != entity && e.isAlive() && e.norn() != null);
        if (!otherNorns.isEmpty()) {
            otherNorns.sort(Comparator.comparingDouble(entity::distanceToSqr));
            sb.append("\nOther people here: ");
            int count = Math.min(4, otherNorns.size());
            for (int i = 0; i < count; i++) {
                if (i > 0) sb.append(", ");
                NornEntity other = otherNorns.get(i);
                sb.append(other.norn().name()).append(" (").append(Math.round(entity.distanceTo(other))).append(" blocks away)");
            }
            sb.append('.');
        }

        ItemStack own = entity.getMainHandItem();
        if (!own.isEmpty()) sb.append("\nYou are holding ").append(own.getHoverName().getString()).append('.');
        if (entity.isPassenger()) sb.append("\nYou are riding a horse.");

        List<String> memories = mind.memories();
        if (!memories.isEmpty()) {
            sb.append("\nWhat you remember today:");
            for (String m : memories) sb.append("\n- ").append(m);
        }

        Mind.Heard heard = mind.heard(level.getGameTime());
        if (heard != null) {
            sb.append("\nJust now, ").append(heard.speakerName())
                    .append(" said to you: \"").append(heard.text()).append('"');
        }

        if (sb.length() <= MAX_CHARS) return sb.toString();
        return sb.substring(0, MAX_CHARS - 3) + "...";
    }
}
