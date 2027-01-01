package dev.minenorns;

import dev.minenorns.model.Destination;
import dev.minenorns.model.Landmark;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.UUID;

/** Public names travel freely. Directions require a visit or a conversation with someone who knows. */
final class Directions {
    private Directions() {}

    /** Check only loaded sites, spreading at most 48 queries across two seconds.
     * A villager who subsequently walks away can still give directions. */
    static void observe(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        var atlas = Roster.of(level).atlas;
        var pins = atlas.places();
        for (int i = Math.floorMod(level.getGameTime(), 40); i < pins.size(); i += 40) {
            var pin = pins.get(i);
            Point p = pin.point();
            if (!level.getChunkSource().hasChunk(p.x() >> 4, p.z() >> 4)) continue;
            var target = new BlockPos(p.x(), p.y(), p.z());
            var center = Vec3.atCenterOf(target);
            for (var guest : level.getEntitiesOfClass(LivingEntity.class, new AABB(target).inflate(3),
                    e -> e.isAlive() && !e.isSleeping() && (e instanceof Villager || e instanceof NornEntity))) {
                boolean villager = guest instanceof Villager;
                if (!villager && (((NornEntity)guest).norn() == null || ((NornEntity)guest).isFrozen())) continue;
                UUID id = villager ? guest.getUUID() : ((NornEntity)guest).profile();
                if (atlas.visited(id, pin.id()) || guest.position().distanceToSqr(center) > (villager ? 16 : 6.25)
                        || !Perception.loaded(level, guest.blockPosition(), target)) continue;
                var hit = level.clip(new ClipContext(guest.getEyePosition(), center, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, guest));
                if (hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(target))
                    atlas.discover(id, pin.id(), villager);
            }
        }
    }

    static boolean ask(ServerLevel level, NornEntity actor, Destination request) {
        if (request == null || request.point() != null || actor.restingAtNight() || actor.isFrozen()
                || actor.duplex().active() || actor.isTalking()) return false;
        var atlas = Roster.of(level).atlas;
        Landmark pin = atlas.places().stream().filter(p -> p.id().equals(request.id())).findFirst().orElse(null);
        if (pin == null || !pin.destination().equals(request) || atlas.source(actor.profile(), pin.id()) != null) return false;
        var guides = level.getEntitiesOfClass(LivingEntity.class, actor.getBoundingBox().inflate(7),
                e -> e != actor && (e instanceof Villager || e instanceof NornEntity) && e.isAlive()
                        && !e.isSleeping() && actor.distanceToSqr(e) <= 49);
        guides.sort(Comparator.comparingDouble(actor::distanceToSqr));
        for (var guide : guides) {
            if (guide instanceof NornEntity n && (n.norn() == null || n.isFrozen() || n.duplex().active()
                    || n.isTalking() || n.restingAtNight())) continue;
            if (guide instanceof Villager v && (v.isBaby() || v.isTrading())) continue;
            UUID other = guide instanceof NornEntity n ? n.profile() : guide.getUUID();
            if (!Perception.loaded(level, actor.blockPosition(), guide.blockPosition())
                    || !actor.hasLineOfSight(guide) || !guide.hasLineOfSight(actor)
                    || !atlas.ask(actor.profile(), other, pin.id())) continue;
            var now = level.getGameTime();
            actor.presence().facePeer(guide, now, 36, true);
            if (guide instanceof NornEntity n) n.presence().facePeer(actor, now, 36, false);
            if (guide instanceof Villager v) v.getLookControl().setLookAt(actor, 30, 30);
            actor.setTalkingFor(30);
            var name = actor.getName();
            var source = guide.getName();
            for (var player : level.players()) if (actor.distanceToSqr(player) <= 256) {
                player.sendSystemMessage(Component.translatable("minenorns.atlas.ask", name, source, pin.name()));
                player.sendSystemMessage(Component.translatable("minenorns.atlas.told", source, name, pin.name()));
                if (Editor.canEdit(player))
                    player.sendOverlayMessage(Component.translatable("minenorns.atlas.learned", name, source, pin.name()));
            }
            return true;
        }
        return false;
    }
}
