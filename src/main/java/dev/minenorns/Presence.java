package dev.minenorns;

import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.NornEntity.Gesture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Executes gaze and reach requests without choosing an activity. */
final class Presence {
    private record Nearby(long tick, Horse horse, Vec3 work) {}

    private final NornEntity actor;
    private Nearby nearby;
    private LivingEntity person;
    private Vec3 spot;
    private Place observing;
    private long start, until, reachAt;
    private boolean directed, nod;

    Presence(NornEntity actor) {
        this.actor = actor;
    }

    Gesture gesture(long now) {
        if (observing == null || now < start || now >= until || !available()) return Gesture.NONE;
        return switch (observing.site()) {
            case OUTLOOK -> Gesture.SHADE;
            case FLOWERS, WATER, TREES, CROPS, FIELD -> Gesture.INSPECT;
            case STUDY, WORKSHOP, SHOP, HEARTH, STABLE -> Gesture.REACH;
            case HORSE, SQUARE -> Gesture.WATCH;
            case SHELTER -> Gesture.NONE;
        };
    }

    private void focus(LivingEntity person, Vec3 spot, long start, int ticks, boolean nod) {
        this.observing = null;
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
    }

    void acknowledge(ServerPlayer speaker, long now) {
        listen(speaker, now, 55);
        if (directed && person == speaker) nod = true;
    }

    void facePeer(LivingEntity other, long now, int ticks, boolean listening) {
        focus(other, null, now, ticks, listening);
        directed = true;
    }

    /** Refresh an observation every policy step. It expires quickly if interrupted.
     * A remembered place alone is not evidence that the subject still exists. */
    boolean observe(ServerLevel level, Place place) {
        long now = level.getGameTime();
        // The last look towards a departing visitor can outlive the conversation.
        if (!available() || place.point() == null || actor.point().distance(place.point()) > 1) return false;
        Horse horse = null;
        if (place.site() == Site.HORSE) {
            horse = Perception.trackedHorse(level, actor, place);
            if (horse == null) return false;
        } else if (!Perception.valid(level, actor, place)) return false;
        if (!place.equals(observing) || person != horse || now >= until) {
            var source = place.source();
            Vec3 target = horse == null ? Vec3.atCenterOf(new BlockPos(source.x(), source.y(), source.z())) : null;
            focus(horse, target, now, 8, false);
            observing = place;
            if (place.site() == Site.WORKSHOP || place.site() == Site.SHOP || place.site() == Site.HEARTH)
                reachAt = now + 15;
        } else until = now + 8;
        return true;
    }

    /** Follow an arc across the view, or let the eyes move over a nearby subject.
     * No blocks, items or inventories change during an inspection. */
    static Vec3 gaze(Place place, Vec3 eyes, Vec3 target, long age) {
        double sweep = Math.sin(age * Math.PI / 66);
        if (place.site() == Site.OUTLOOK) {
            double dx = place.source().x() - place.point().x();
            double dz = place.source().z() - place.point().z();
            return eyes.add(5 * dx - 3 * sweep * dz, .4 + .55 * Math.sin(age * Math.PI / 43),
                    5 * dz + 3 * sweep * dx);
        }
        double length = Math.max(.1, Math.hypot(target.x - eyes.x, target.z - eyes.z));
        return target.add((target.z - eyes.z) * .26 * sweep / length, .21 * Math.sin(age * Math.PI / 31),
                (eyes.x - target.x) * .26 * sweep / length);
    }

    /** Vanilla LookControl forgets the target after two ticks. Refresh it every tick, not every decision. */
    void track(long now) {
        if (nearby != null && nearby.tick() != now) nearby = null;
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
        if (aim != null && person == null && observing != null)
            aim = gaze(observing, actor.getEyePosition(), aim, now - start);
        if (aim != null) actor.getLookControl().setLookAt(aim.x, aim.y, aim.z, directed ? 18f : 10f, 12f);
        if (now == reachAt && inReach(spot) && actor.level() instanceof ServerLevel level
                && visibleWorkstation(level, BlockPos.containing(spot))) {
            actor.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        }
    }

    private boolean inReach(Vec3 point) {
        return point != null && actor.getEyePosition().distanceToSqr(point) < 5.0;
    }

    private boolean available() {
        return actor.isAlive() && !actor.isFrozen() && !actor.isTalking() && !actor.isPassenger()
                && !actor.duplex().active();
    }

    /** The network can consider both actions with one local observation. */
    private Nearby nearby(ServerLevel level, long now) {
        if (nearby != null && nearby.tick() == now) return nearby;
        Horse horse = Perception.horse(level, actor, actor.blockPosition(), 6);
        nearby = new Nearby(now, horse, workstation(level));
        return nearby;
    }

    boolean canAttend(ServerLevel level, String key) {
        long now = level.getGameTime();
        if (!available() || directed && now < until) return false;
        var targets = nearby(level, now);
        return switch (key) {
            case "work_nearby" -> inReach(targets.work());
            case "watch_horse" -> targets.horse() != null;
            default -> false;
        };
    }

    boolean attend(ServerLevel level, String key) {
        if (!canAttend(level, key)) return false;
        long now = level.getGameTime();
        var targets = nearby(level, now);
        if (key.equals("work_nearby")) {
            focus(null, targets.work(), now, 45, false);
            reachAt = now + 15;
        } else focus(targets.horse(), null, now, 45, false);
        return true;
    }

    /** Only inspect nearby loaded blocks. Looking and reaching never modify a workstation or an item. */
    private Vec3 workstation(ServerLevel level) {
        BlockPos feet = actor.blockPosition();
        for (BlockPos pos : BlockPos.withinBoxByManhattanDistance(feet, 2, 1, 2)) {
            if (pos.getY() >= feet.getY() && visibleWorkstation(level, pos)) return Vec3.atCenterOf(pos);
        }
        return null;
    }

    private boolean visibleWorkstation(ServerLevel level, BlockPos pos) {
        if (!Perception.loaded(level, actor.blockPosition(), pos)) return false;
        var block = level.getBlockState(pos).getBlock();
        if (block != Blocks.BARREL && block != Blocks.BREWING_STAND && block != Blocks.HAY_BLOCK
                && block != Blocks.CRAFTING_TABLE && block != Blocks.LECTERN && block != Blocks.ANVIL
                && block != Blocks.BOOKSHELF && block != Blocks.CHEST && block != Blocks.FURNACE
                && block != Blocks.CAULDRON && block != Blocks.SMOKER && block != Blocks.BLAST_FURNACE) return false;
        var hit = level.clip(new ClipContext(actor.getEyePosition(), Vec3.atCenterOf(pos),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
        return hit.getBlockPos().equals(pos);
    }
}
