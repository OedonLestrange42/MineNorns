package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Context;
import dev.minenorns.brain.Brain;
import dev.minenorns.model.Point;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Comparator;
import java.util.stream.Collectors;

/** Server-thread perception. No images, player inventory dumps or unloaded chunks. */
final class Situation {
    private Situation() {}

    static Agent.Scene scene(ServerLevel level, NornEntity entity, ServerPlayer player, boolean audience) {
        Agent.Person person = null;
        if (player != null && player.isAlive() && !player.isSpectator() && entity.distanceToSqr(player) <= 256) {
            var pos = player.blockPosition();
            person = new Agent.Person(player.getUUID(), player.getScoreboardName(),
                    new Point(pos.getX(), pos.getY(), pos.getZ()));
        }
        return new Agent.Scene(level.getOverworldClockTime(), level.getGameTime(), entity.point(),
                level.isRaining(), person, audience);
    }

    static String describe(Context.Task task, ServerLevel level, NornEntity entity, Agent agent, Brain.State state,
                           Agent.Scene scene, String query) {
        String surroundings = "", held = "", item = "";
        if (task == Context.Task.SENSE || task == Context.Task.CHOOSE || task == Context.Task.ACT) {
            surroundings = level.getEntitiesOfClass(NornEntity.class, entity.getBoundingBox().inflate(10),
                    e -> e != entity && e.isAlive() && e.norn() != null && entity.hasLineOfSight(e)).stream()
                    .sorted(Comparator.comparingDouble(entity::distanceToSqr)).limit(2)
                    .map(e -> e.norn().name()).collect(Collectors.joining(", "));
            if (entity.isPassenger()) surroundings = "Riding a horse. " + surroundings;
            held = name(entity.getMainHandItem());
        }
        if (task == Context.Task.ROLE) {
            held = name(entity.getMainHandItem());
            if (entity.isPassenger()) surroundings = "Riding a horse.";
        }
        if (task != Context.Task.MATCH && scene.person() != null
                && level.getPlayerByUUID(scene.person().id()) instanceof ServerPlayer person
                && entity.hasLineOfSight(person)) item = name(person.getMainHandItem());
        return Context.compose(task, entity.norn(), agent, state, scene,
                new Context.Facts(surroundings, held, item), query);
    }

    private static String name(ItemStack stack) {
        return stack.isEmpty() ? "" : stack.getHoverName().getString();
    }
}
