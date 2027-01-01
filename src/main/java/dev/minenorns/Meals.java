package dev.minenorns;

import dev.minenorns.agent.Appetite.Food;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Comparator;

/** The only transfer from the world is a player explicitly running /minenorns offer. */
final class Meals {
    private Meals() {}

    private static Item item(Food food) {
        return switch (food) {
            case BREAD -> Items.BREAD;
            case APPLE -> Items.APPLE;
            case CARROT -> Items.CARROT;
        };
    }

    static int offer(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive() || player.isRemoved()) return 0;
        var held = player.getMainHandItem();
        Food food = null;
        if (!held.isEmpty() && held.getComponentsPatch().isEmpty()) {
            for (var candidate : Food.values()) if (held.getItem() == item(candidate)) food = candidate;
        }
        boolean flower = !held.isEmpty() && held.is(Items.DANDELION) && held.getComponentsPatch().isEmpty();
        if (food == null && !flower) {
            player.sendSystemMessage(Component.translatable("minenorns.msg.offer.food"));
            return 0;
        }
        var level = player.level();
        var roster = Roster.of(level);
        var host = level.getEntitiesOfClass(NornEntity.class, player.getBoundingBox().inflate(5), e -> {
            if (!e.isAlive() || e.norn() == null || e.restingAtNight() || e.isFrozen() || e.isInvisibleTo(player)
                    || player.distanceToSqr(e) > 25 || !player.hasLineOfSight(e)) return false;
            var row = roster.get(e.profile());
            return row != null && row.norn().alive() && row.loaded(level) == e && !e.agent().mind().frozen();
        })
                .stream().min(Comparator.comparingDouble(player::distanceToSqr)).orElse(null);
        if (host == null) {
            player.sendSystemMessage(Component.translatable("minenorns.msg.offer.near"));
            return 0;
        }
        var agent = host.agent();
        if (!(flower ? agent.dolores().offerFlower(player.getUUID()) : agent.appetite().offer(food))) {
            player.sendSystemMessage(Component.translatable("minenorns.msg.offer.full", host.getName()));
            return 0;
        }
        var name = held.getHoverName();
        held.shrink(1);
        agent.observe(player.getUUID(), player.getScoreboardName(), dev.minenorns.agent.Memory.Event.GIFT,
                flower ? "dandelion" : food.name().toLowerCase(java.util.Locale.ROOT), level.getGameTime());
        player.sendSystemMessage(Component.translatable("minenorns.msg.offer.given", host.getName(), name));
        return 1;
    }

    /** Food crumbs and a short sound only. Never displace a prop, apply effects or spawn items. */
    static void show(ServerLevel level, NornEntity entity, String tool) {
        Food food = Food.forTool(tool);
        if (food == null) return;
        var mouth = entity.getEyePosition().add(entity.getLookAngle().scale(0.28)).add(0, -0.15, 0);
        level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, item(food)),
                mouth.x, mouth.y, mouth.z, 8, 0.08, 0.06, 0.08, 0.03);
        level.playSound(null, entity, SoundEvents.GENERIC_EAT, SoundSource.NEUTRAL, 0.6f, 1f);
    }
}
