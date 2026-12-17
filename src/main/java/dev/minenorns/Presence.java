package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Habits;
import dev.minenorns.jev.Mind;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;

/** Holds eye contact between decisions. Only idle actors may accept another host's greeting. */
final class Presence {
    private final NornEntity actor;
    final Habits habits;
    private LivingEntity person;
    private Vec3 spot;
    private long start, until, nextGreeting, reachAt;
    private boolean available, directed, nod;

    Presence(NornEntity actor) {
        this.actor = actor;
        habits = new Habits(actor.norn());
    }

    private void focus(LivingEntity person, Vec3 spot, long start, int ticks, boolean nod) {
        this.person = person;
        this.spot = spot;
        this.start = start;
        until = start + ticks;
        this.nod = nod;
        reachAt = 0;
        directed = false;
    }

    void listen(ServerPlayer speaker, long now, int ticks) {
        if (speaker == null || actor.isFrozen() || speaker.isSpectator() || !actor.hasLineOfSight(speaker)) return;
        focus(speaker, null, now, ticks, false);
        directed = true;
        available = false;
    }

    /** Vanilla LookControl forgets the target after two ticks. Refresh it every tick, not every decision. */
    void track(long now) {
        if (now >= until || actor.isFrozen()) {
            person = null;
            spot = null;
            return;
        }
        if (now < start) return;
        Vec3 aim = spot;
        if (person != null) {
            if (!person.isAlive() || person.level() != actor.level() || person.isSpectator()
                    || actor.distanceToSqr(person) > (directed ? 32 * 32 : 9 * 9)
                    || (now % 5 == 0 && !actor.hasLineOfSight(person))) {
                person = null;
                until = now;
                return;
            }
            aim = person.getEyePosition();
            long age = now - start;
            if (nod && age >= 8 && age <= 18) {
                double dip = Math.sin((age - 8) * Math.PI / 10.0);
                aim = aim.add(0, -0.19 * actor.distanceTo(person) * dip, 0);
            }
        }
        if (aim != null) actor.getLookControl().setLookAt(aim.x, aim.y, aim.z, directed ? 18f : 10f, 12f);
        if (now == reachAt && spot != null && actor.getEyePosition().distanceToSqr(spot) < 5.0) {
            actor.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        }
    }

    void decide(ServerLevel level, long now, ServerPlayer player, boolean idle) {
        available = idle && !actor.isFrozen() && !actor.isTalking() && !actor.isPassenger();
        if (directed && now < until) return;
        if (!available) {
            until = now;
            return;
        }
        if (now < until) return;
        var range = actor.getBoundingBox().inflate(6);
        NornEntity peer = now < nextGreeting ? null : level.getEntitiesOfClass(NornEntity.class, range,
                        e -> e != actor && e.isAlive() && e.presence() != null && e.presence().available
                                && now >= e.presence().nextGreeting && actor.distanceToSqr(e) < 36
                                && actor.hasLineOfSight(e))
                .stream().min(Comparator.comparingDouble(actor::distanceToSqr)).orElse(null);
        AbstractHorse horse = level.getEntitiesOfClass(AbstractHorse.class, range,
                        h -> h.isAlive() && actor.distanceToSqr(h) < 36 && actor.hasLineOfSight(h))
                .stream().min(Comparator.comparingDouble(actor::distanceToSqr)).orElse(null);
        Vec3 work = workstation(level);
        boolean visitor = player != null && actor.distanceToSqr(player) < 36 && actor.hasLineOfSight(player);
        var beat = habits.choose(now, level.getOverworldClockTime(), peer != null, visitor, work != null, horse != null);
        switch (beat.interest()) {
            case NEIGHBOUR -> {
                focus(peer, null, now, beat.ticks(), true);
                // The other host looks up a fraction later, then returns the nod.
                Presence other = peer.presence();
                other.focus(actor, null, now + 7, beat.ticks() - 5, true);
                other.habits.acknowledge(now);
                nextGreeting = other.nextGreeting = now + 180;
                remember(actor, peer, now);
                remember(peer, actor, now);
            }
            case VISITOR -> focus(player, null, now, beat.ticks(), true);
            case HORSE -> focus(horse, null, now, beat.ticks(), false);
            case WORK -> {
                focus(null, work, now, beat.ticks(), false);
                if (habits.trade() == Habits.Trade.SERVICE || habits.trade() == Habits.Trade.CRAFT)
                    reachAt = now + 15;
            }
            case REST, WATCH -> {
                boolean rest = beat.interest() == Habits.Interest.REST;
                double yaw = Math.toRadians(actor.yBodyRot + (actor.getRandom().nextDouble() - 0.5) * (rest ? 25 : 135));
                double y = rest ? -1.5 : actor.getRandom().nextDouble() - 0.35;
                focus(null, actor.getEyePosition().add(-Math.sin(yaw) * 3, y, Math.cos(yaw) * 3), now, beat.ticks(), false);
            }
        }
    }

    private static void remember(NornEntity me, NornEntity other, long now) {
        Mind mind = Jev.mind(me.profile());
        String memory = "You exchanged a nod with " + other.norn().name() + ".";
        if (!mind.memories().contains(memory)) mind.remember(now, memory);
    }

    /** Only inspect nearby loaded blocks. Looking and reaching never modify a workstation or an item. */
    private Vec3 workstation(ServerLevel level) {
        BlockPos feet = actor.blockPosition();
        Vec3 eye = actor.getEyePosition();
        for (BlockPos pos : BlockPos.withinBoxByManhattanDistance(feet, 2, 1, 2)) {
            if (pos.getY() < feet.getY() || !level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4))
                continue;
            var block = level.getBlockState(pos).getBlock();
            if (block != Blocks.BARREL && block != Blocks.BREWING_STAND && block != Blocks.HAY_BLOCK
                    && block != Blocks.CRAFTING_TABLE && block != Blocks.LECTERN && block != Blocks.ANVIL
                    && block != Blocks.BOOKSHELF && block != Blocks.CHEST && block != Blocks.FURNACE
                    && block != Blocks.CAULDRON) continue;
            Vec3 centre = Vec3.atCenterOf(pos);
            var hit = level.clip(new ClipContext(eye, centre, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
            if (hit.getBlockPos().equals(pos)) return centre;
        }
        return null;
    }
}
