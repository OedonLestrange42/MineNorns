package dev.minenorns;

import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

/** Do not generate chunks or place characters inside solid blocks to satisfy an edit. */
final class Ground {
    private Ground() {}

    static boolean inside(ServerLevel level, Point p) {
        BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
        return level.isInsideBuildHeight(pos) && level.isInsideBuildHeight(pos.above())
                && level.getWorldBorder().isWithinBounds(pos)
                && Math.abs((long) p.x()) < 30_000_000 && Math.abs((long) p.z()) < 30_000_000;
    }

    static boolean safe(ServerLevel level, Point p) {
        BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
        if (!inside(level, p) || !level.getChunkSource().hasChunk(p.x() >> 4, p.z() >> 4)) return false;
        BlockPos floor = pos.below();
        return level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                && level.getFluidState(pos).isEmpty() && level.getFluidState(pos.above()).isEmpty()
                && level.noCollision(new AABB(p.x() + 0.2, p.y(), p.z() + 0.2,
                        p.x() + 0.8, p.y() + 1.8, p.z() + 0.8));
    }

    static Point landing(ServerLevel level, Point desired) {
        if (safe(level, desired)) return desired;
        for (Direction direction : Direction.values()) {
            Point nearby = new Point(desired.x() + direction.getStepX(), desired.y() + direction.getStepY(),
                    desired.z() + direction.getStepZ());
            if (safe(level, nearby)) return nearby;
        }
        return null;
    }
}
