package dev.minenorns;

import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Habits;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Path;

/** Local free movement. Never intercept an authored walk, a mount sequence or a determined schedule. */
final class Roaming {
    private long nextMove, lastProgress, nextHomeAttempt;
    private double best = Double.POSITIVE_INFINITY;

    void reset() {
        nextMove = nextHomeAttempt = 0;
        best = Double.POSITIVE_INFINITY;
    }

    void tick(ServerLevel level, NornEntity actor, Mob mover, Habits habits) {
        long now = level.getGameTime(), day = level.getOverworldClockTime();
        boolean rain = level.isRaining();
        int radius = habits.radius(day, rain);
        Point home = actor.norn().home();
        double distance = actor.point().distance(home);
        var nav = mover.getNavigation();
        if (distance > radius) {
            if (distance < best) {
                best = distance;
                lastProgress = now;
            }
            if (now >= nextHomeAttempt) {
                nextHomeAttempt = now + 25;
                if (now - lastProgress >= Brain.STALL_TICKS) {
                    Point landing = Ground.landing(level, home);
                    if (landing != null) {
                        nav.stop();
                        actor.relocate(landing);
                        reset();
                        return;
                    }
                }
                nav.stop();
                if (level.getChunkSource().hasChunk(home.x() >> 4, home.z() >> 4))
                    nav.moveTo(home.x() + 0.5, home.y(), home.z() + 0.5, 0.95);
            }
            return;
        }
        best = Double.POSITIVE_INFINITY;
        nextHomeAttempt = 0;
        if (!nav.isDone()) {
            if (!inside(nav.getPath(), habits, radius)) nav.stop();
            else return;
        }
        if (now < nextMove) return;
        nextMove = now + habits.pause(day);
        // Leave a one-block margin for momentum, check the entire path, and avoid rain when possible.
        for (int attempt = 0; attempt < 6; attempt++) {
            int range = Math.min(6, radius - 1);
            int x = actor.blockPosition().getX() + actor.getRandom().nextIntBetweenInclusive(-range, range);
            int z = actor.blockPosition().getZ() + actor.getRandom().nextIntBetweenInclusive(-range, range);
            Point point = new Point(x, actor.blockPosition().getY(), z);
            if (point.equals(actor.point()) || !habits.inside(point, radius - 1)) continue;
            Point safe = Ground.landing(level, point);
            if (safe == null || !habits.inside(safe, radius - 1)) continue;
            BlockPos dest = new BlockPos(safe.x(), safe.y(), safe.z());
            if (rain && level.isRainingAt(dest)) continue;
            Path path = nav.createPath(dest, 0);
            if (path != null && path.canReach() && inside(path, habits, radius)
                    && nav.moveTo(path, habits.pace(rain))) return;
        }
    }

    private static boolean inside(Path path, Habits habits, int radius) {
        if (path == null) return false;
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var p = path.getNodePos(i);
            if (!habits.inside(new Point(p.getX(), p.getY(), p.getZ()), radius)) return false;
        }
        return true;
    }
}
