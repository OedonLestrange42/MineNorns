package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Surroundings;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.List;

/** Translate block states and sight lines into things the host can actually do.
 * Never inspect container contents, signs, inventories or unloaded terrain. */
final class Perception {
    private static final Direction[] VIEWS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    private Perception() {}

    private static Site site(BlockState state) {
        var b = state.getBlock();
        if (b instanceof CropBlock crop) return crop.isMaxAge(state) ? Site.CROPS : Site.FIELD;
        if (b == Blocks.FURNACE || b == Blocks.SMOKER) return Site.HEARTH;
        if (b == Blocks.BOOKSHELF || b == Blocks.LECTERN) return Site.STUDY;
        if (b == Blocks.BARREL) return Site.SHOP;
        if (b == Blocks.ANVIL || b == Blocks.CRAFTING_TABLE || b == Blocks.BLAST_FURNACE) return Site.WORKSHOP;
        if (b == Blocks.HAY_BLOCK) return Site.STABLE;
        if (b == Blocks.BELL) return Site.SQUARE;
        if (b == Blocks.WATER) return Site.WATER;
        if (b != Blocks.WITHER_ROSE && state.is(BlockTags.FLOWERS)) return Site.FLOWERS;
        if (state.is(BlockTags.OVERWORLD_NATURAL_LOGS)) return Site.TREES;
        return null;
    }

    private static Point at(BlockPos p) { return new Point(p.getX(), p.getY(), p.getZ()); }
    private static BlockPos block(Point p) { return new BlockPos(p.x(), p.y(), p.z()); }

    static boolean loaded(ServerLevel level, BlockPos a, BlockPos b) {
        for (int x = Math.min(a.getX(), b.getX()) >> 4; x <= Math.max(a.getX(), b.getX()) >> 4; x++)
            for (int z = Math.min(a.getZ(), b.getZ()) >> 4; z <= Math.max(a.getZ(), b.getZ()) >> 4; z++)
                if (!level.getChunkSource().hasChunk(x, z)) return false;
        return true;
    }

    private static boolean visible(ServerLevel level, NornEntity host, BlockPos spot, boolean water) {
        var hit = level.clip(new ClipContext(host.getEyePosition(), Vec3.atCenterOf(spot),
                ClipContext.Block.OUTLINE, water ? ClipContext.Fluid.WATER : ClipContext.Fluid.NONE, host));
        return hit.getBlockPos().equals(spot);
    }

    /** Prefer a safe bank or path next to the subject. A path through the
     * loaded area is checked again by the entity before it takes a step. */
    private static Place beside(ServerLevel level, NornEntity host, Site site, BlockPos source) {
        Point best = null;
        Point here = host.point();
        for (var dir : VIEWS) {
            BlockPos base = source.relative(dir);
            Point goal = at(base.atY(here.y()));
            if (!Ground.safe(level, goal)) {
                if (here.y() == source.getY()) continue;
                goal = at(base);
                if (!Ground.safe(level, goal)) continue;
            }
            if (!Agent.inside(host.norn(), level.getOverworldClockTime(), goal)) continue;
            if (best == null || goal.distance(here) < best.distance(here)) best = goal;
        }
        return best == null ? null : new Place(site, at(source), best, (int) Math.ceil(here.distance(at(source))));
    }

    /** A viewpoint is an actual open patch with a short, clear sight line.
     * Its source is one step along that bearing at eye height. */
    private static boolean clearView(ServerLevel level, BlockPos stand, BlockPos source) {
        int dx = source.getX() - stand.getX(), dz = source.getZ() - stand.getZ();
        if (Math.abs(dx) + Math.abs(dz) != 1 || source.getY() != stand.getY() + 1
                || !level.canSeeSky(stand.above())) return false;
        BlockPos end = stand.offset(4 * dx, 1, 4 * dz);
        return loaded(level, stand, end) && level.clip(new ClipContext(Vec3.atCenterOf(stand.above()),
                Vec3.atCenterOf(end), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    private static void viewpoints(ServerLevel level, NornEntity host, List<Place> out) {
        var feet = host.blockPosition();
        int offset = Math.floorMod(level.getGameTime() / 80, VIEWS.length);
        int count = 0;
        for (int i = 0; i < VIEWS.length && count < 2; i++) {
            var dir = VIEWS[(i + offset) % VIEWS.length];
            // First look a few steps away. Even a fenced yard can have a view from here.
            for (int distance = 4; distance >= 0; distance -= 4) {
                var stand = feet.relative(dir, distance);
                var source = stand.relative(dir).above();
                if (!Agent.inside(host.norn(), level.getOverworldClockTime(), at(stand))
                        || !Ground.safe(level, at(stand)) || !loaded(level, feet, stand)
                        || !clearView(level, stand, source) || !visible(level, host, stand.above(), false)) continue;
                out.add(new Place(Site.OUTLOOK, at(source), at(stand), distance));
                count++;
                break;
            }
        }
    }

    /** Small moving subjects can change position while the host walks. Do not
     * redirect an old observation to an animal elsewhere in the pasture. */
    private static List<Horse> horses(ServerLevel level, BlockPos origin, int range) {
        var nearby = new ArrayList<Horse>();
        level.getEntities(EntityTypeTest.forClass(Horse.class), new AABB(origin).inflate(range),
                h -> h.isAlive() && !h.isInvisible() && h.blockPosition().closerThan(origin, range + .5),
                nearby, 8);
        return nearby;
    }

    static Horse horse(ServerLevel level, NornEntity host, BlockPos origin, int range) {
        Horse closest = null;
        for (var horse : horses(level, origin, range)) {
            if (host.distanceToSqr(horse) > 81 || !loaded(level, host.blockPosition(), horse.blockPosition())
                    || !host.hasLineOfSight(horse)) continue;
            if (closest == null || host.distanceToSqr(horse) < host.distanceToSqr(closest)) closest = horse;
        }
        return closest;
    }

    static Surroundings sense(ServerLevel level, NornEntity host) {
        var feet = host.blockPosition();
        boolean covered = !level.canSeeSky(feet.above());
        boolean danger = false;
        int animals = 0;
        var others = new ArrayList<LivingEntity>();
        level.getEntities(EntityTypeTest.forClass(LivingEntity.class), host.getBoundingBox().inflate(9),
                e -> (e instanceof Enemy || e instanceof Animal) && e.isAlive() && !e.isInvisible(),
                others, 16);
        Horse nearest = null;
        for (var other : others) {
            if (!loaded(level, feet, other.blockPosition()) || !host.hasLineOfSight(other)) continue;
            if (other instanceof Enemy) danger = true;
            else animals++;
            if (other instanceof Horse horse && host.distanceToSqr(horse) <= 81
                    && (nearest == null || host.distanceToSqr(horse) < host.distanceToSqr(nearest))) nearest = horse;
        }
        var places = new ArrayList<Place>();
        if (nearest != null) {
            Place horse = beside(level, host, Site.HORSE, nearest.blockPosition());
            if (horse != null && horse.source().distance(horse.point()) <= 2) places.add(horse);
        }
        int[] attempts = new int[Site.values().length];
        int rays = 0;
        // Nearest examples first, one per use. A dense wheat field must not
        // turn a single observation into hundreds of visibility tests.
        for (var pos : BlockPos.withinClippedManhattan(feet, 6, 1, 6)) {
            if (places.size() == 7 || rays >= 18) break;
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            var state = level.getBlockState(pos);
            Site use = site(state);
            boolean shelter = use == null && level.isRaining() && !covered && attempts[Site.SHELTER.ordinal()] < 3
                    && pos.getY() == feet.getY() && state.isAir() && !level.canSeeSky(pos.above());
            if (shelter) use = Site.SHELTER;
            if (use == null || attempts[use.ordinal()] >= 3 || !loaded(level, feet, pos)) continue;
            attempts[use.ordinal()]++;
            rays++;
            if (!visible(level, host, pos, use == Site.WATER)) continue;
            Place place;
            if (shelter) {
                if (!Agent.inside(host.norn(), level.getOverworldClockTime(), at(pos))
                        || !Ground.safe(level, at(pos))) continue;
                place = new Place(use, at(pos), at(pos), (int) Math.ceil(host.point().distance(at(pos))));
            } else {
                place = beside(level, host, use, pos);
                if (place == null) continue;
            }
            places.add(place);
            attempts[use.ordinal()] = 3;
        }
        if (!danger) viewpoints(level, host, places);
        return new Surroundings(covered, danger, animals, places);
    }

    static boolean valid(ServerLevel level, NornEntity host, Place place) {
        if (place.site() == Site.HORSE) return trackedHorse(level, host, place) != null;
        if (!stillThere(level, place) || host.point().distance(place.source()) > 10) return false;
        var pos = place.site() == Site.OUTLOOK ? block(place.point()).above() : block(place.source());
        return loaded(level, host.blockPosition(), pos) && visible(level, host, pos, place.site() == Site.WATER);
    }

    static Horse trackedHorse(ServerLevel level, NornEntity host, Place place) {
        return safe(level, place) && host.point().distance(place.source()) <= 10
                ? horse(level, host, block(place.source()), 2) : null;
    }

    private static boolean safe(ServerLevel level, Place place) {
        var p = place.source();
        return p != null && place.point() != null && p.distance(place.point()) <= 2
                && level.getChunkSource().hasChunk(p.x() >> 4, p.z() >> 4)
                && Ground.safe(level, place.point());
    }

    static boolean stillThere(ServerLevel level, Place place) {
        if (!safe(level, place)) return false;
        var pos = block(place.source());
        if (place.site() == Site.OUTLOOK) return clearView(level, block(place.point()), pos);
        if (place.site() == Site.HORSE) return !horses(level, pos, 2).isEmpty();
        if (place.site() == Site.SHELTER) return !level.canSeeSky(pos.above());
        return place.site() != null && site(level.getBlockState(pos)) == place.site();
    }
}
