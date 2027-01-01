package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;

/** Physical part of sleep. The agent owns the clock, interruptions and learning. */
final class Sleep {
    enum Phase { AWAKE, SEEKING, SLEEPING }

    private BlockPos bed;
    private long deadline, nextSearch;

    Phase tick(NornEntity actor, ServerLevel level, boolean wantsSleep) {
        if (!wantsSleep || actor.isPassenger() || actor.isOnFire() || actor.isInWater() || actor.isInLava()) {
            wake(actor);
            return Phase.AWAKE;
        }
        // Vanilla persists occupied beds across chunk unloads and wakes on damage or bed removal.
        if (actor.isSleeping()) return Phase.SLEEPING;
        if (actor.hasPose(Pose.SLEEPING)) {
            if (actor.onGround()) return Phase.SLEEPING;
            wake(actor);
        }

        long now = level.getGameTime();
        var navigation = actor.getNavigation();
        if (bed == null && !actor.onGround()) return Phase.SEEKING;
        if (bed == null) {
            navigation.stop();
            if (now >= nextSearch) {
                nextSearch = now + 100;
                bed = seek(actor, level);
                deadline = now + 240;
            }
        }
        if (bed != null) {
            if (now < deadline && available(actor, level, bed)) {
                if (inReach(actor, level, bed)) {
                    navigation.stop();
                    if (actor.startSleeping(bed)) {
                        bed = null;
                        return Phase.SLEEPING;
                    }
                } else if (safePath(actor, level, navigation.getPath())) return Phase.SEEKING;
            }
            navigation.stop();
            bed = null;
        }
        // No safe reachable bed. The pose syncs to clients, without claiming a block,
        // changing the world or asking vanilla to place her at a fictitious bed.
        if (!actor.onGround()) return Phase.SEEKING;
        actor.setDeltaMovement(Vec3.ZERO);
        actor.setPose(Pose.SLEEPING);
        return Phase.SLEEPING;
    }

    void wake(NornEntity actor) {
        if (bed != null) actor.getNavigation().stop();
        bed = null;
        if (actor.isSleeping()) actor.stopSleeping();
        else if (actor.hasPose(Pose.SLEEPING)) actor.setPose(Pose.STANDING);
    }

    /** One bounded multi-target search to dry standing positions beside bed heads. */
    private static BlockPos seek(NornEntity actor, ServerLevel level) {
        var approaches = new LinkedHashMap<BlockPos, BlockPos>();
        for (var pos : BlockPos.withinClippedManhattan(actor.blockPosition(), 10, 2, 10)) {
            if (!available(actor, level, pos)) continue;
            var head = pos.immutable();
            if (inReach(actor, level, head)) return head;
            for (var direction : Direction.Plane.HORIZONTAL) {
                var tile = head.relative(direction);
                if (inside(actor, level, tile) && Ground.safe(level, at(tile))) approaches.putIfAbsent(tile, head);
            }
            if (approaches.size() >= 12) break;
        }
        if (approaches.isEmpty()) return null;
        var navigation = actor.getNavigation();
        var path = navigation.createPath(approaches.keySet(), 0);
        if (!safePath(actor, level, path) || !navigation.moveTo(path, .88)) return null;
        return approaches.get(path.getTarget());
    }

    private static boolean inReach(NornEntity actor, ServerLevel level, BlockPos head) {
        if (!head.closerToCenterThan(actor.position(), 1.65) || !actor.onGround()) return false;
        var hit = level.clip(new ClipContext(actor.getEyePosition(), Vec3.atCenterOf(head),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
        return hit.getBlockPos().equals(head);
    }

    private static boolean available(NornEntity actor, ServerLevel level, BlockPos head) {
        if (!level.getChunkSource().hasChunk(head.getX() >> 4, head.getZ() >> 4)) return false;
        var state = level.getBlockState(head);
        if (!(state.getBlock() instanceof BedBlock block) || state.getValue(BedBlock.PART) != BedPart.HEAD
                || state.getValue(BedBlock.OCCUPIED) || !inside(actor, level, head)) return false;
        // The normal wake routine also checks the surrounding blocks for a safe exit.
        if (!Perception.loaded(level, head.offset(-2, 0, -2), head.offset(2, 0, 2))) return false;
        var rule = block.getBedRule(level, head);
        if (rule.destroyOnUse() || rule.destroyOnLeave() || !rule.canSleep(level)) return false;
        var facing = state.getValue(BedBlock.FACING);
        var foot = head.relative(facing.getOpposite());
        var other = level.getBlockState(foot);
        return other.is(block) && other.getValue(BedBlock.PART) == BedPart.FOOT
                && other.getValue(BedBlock.FACING) == facing && !other.getValue(BedBlock.OCCUPIED)
                && level.isEmptyBlock(head.above()) && level.isEmptyBlock(foot.above())
                && BedBlock.findStandUpPosition(actor.getType(), level, head, facing, actor.getYRot()).isPresent();
    }

    private static boolean safePath(NornEntity actor, ServerLevel level, Path path) {
        if (path == null || path.isDone() || !path.canReach()) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++)
            if (!inside(actor, level, path.getNodePos(i))) return false;
        return true;
    }

    private static boolean inside(NornEntity actor, ServerLevel level, BlockPos pos) {
        Point point = at(pos);
        return level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)
                && Ground.inside(level, point) && Agent.inside(actor.norn(), level.getOverworldClockTime(), point);
    }

    private static Point at(BlockPos pos) {
        return new Point(pos.getX(), pos.getY(), pos.getZ());
    }
}
