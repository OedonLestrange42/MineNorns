package dev.minenorns;

import dev.minenorns.agent.Agent;
import dev.minenorns.agent.Deeds;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Single-block actions after an observation. Deeds owns the inventory and cooldowns. */
final class Husbandry {
    private Husbandry() {}

    private record Crop(Item produce, Item seed) {}

    private static Crop crop(Block block) {
        if (block == Blocks.WHEAT) return new Crop(Items.WHEAT, Items.WHEAT_SEEDS);
        if (block == Blocks.CARROTS) return new Crop(Items.CARROT, Items.CARROT);
        if (block == Blocks.POTATOES) return new Crop(Items.POTATO, Items.POTATO);
        if (block == Blocks.BEETROOTS) return new Crop(Items.BEETROOT, Items.BEETROOT_SEEDS);
        return null;
    }

    static Optional<Deeds.Result> reap(ServerLevel level, NornEntity host, Place place, boolean keepSeed) {
        if (!ready(level, host, place) || place.site() != Site.CROPS
                || !level.getGameRules().get(GameRules.BLOCK_DROPS)) return Optional.empty();
        var pos = block(place.source());
        var state = level.getBlockState(pos);
        var crop = crop(state.getBlock());
        if (crop == null || !(state.getBlock() instanceof CropBlock growing) || !growing.isMaxAge(state)
                || !level.getBlockState(pos.below()).is(Blocks.FARMLAND) || !vacant(level, pos)) return Optional.empty();

        // Roll vanilla loot exactly once. Do not remove a crop if a custom loot table
        // supplies no food. In particular a carrot or potato can itself be a seed.
        var drops = Block.getDrops(state, level, pos, null, host, ItemStack.EMPTY);
        var seed = seed(drops, crop.seed());
        int produce = drops.stream().filter(s -> s.getItem() == crop.produce()).mapToInt(ItemStack::getCount).sum();
        int reserved = seed != null && crop.produce() == crop.seed() ? 1 : 0;
        if (produce <= reserved || produce > 64 || level.getBlockState(pos) != state
                || !level.destroyBlock(pos, false, host)) return Optional.empty();

        boolean replanted = seed != null && place(level, host, pos, growing.getStateForAge(0));
        if (replanted) {
            seed.shrink(1);
            if (crop.produce() == crop.seed()) produce--;
        }
        // The next unit can be in a different stack. Never bank the seed just planted.
        ItemStack spare = replanted && keepSeed && state.is(Blocks.WHEAT) ? seed(drops, Items.WHEAT_SEEDS) : null;
        if (spare != null) spare.shrink(1);
        for (var stack : drops) if (!stack.isEmpty()) Block.popResource(level, pos, stack);
        state.spawnAfterBreak(level, pos, ItemStack.EMPTY, true);
        return result(host, Deeds.Kind.REAP, place.source(), state.getBlock(), produce, replanted, spare != null);
    }

    private static ItemStack seed(List<ItemStack> drops, Item item) {
        for (var stack : drops)
            if (!stack.isEmpty() && stack.getItem() == item && stack.getComponentsPatch().isEmpty()) return stack;
        return null;
    }

    static Optional<Deeds.Result> clear(ServerLevel level, NornEntity host, Place place) {
        if (!ready(level, host, place) || place.site() == Site.FLOWERS) return Optional.empty();
        for (Point target : nearby(place.source(), host.point())) {
            BlockPos pos = block(target);
            if (!allowed(level, host, target)) continue;
            var state = level.getBlockState(pos);
            if (!state.is(Blocks.SHORT_GRASS) || !soil(level, pos) || !byField(level, pos)
                    || !vacant(level, pos) || !visible(level, host, pos)) continue;
            if (!level.destroyBlock(pos, true, host)) return Optional.empty();
            return result(host, Deeds.Kind.CLEAR, target, Blocks.SHORT_GRASS, 1, false, false);
        }
        return Optional.empty();
    }

    /** The caller must own a flower or saved wheat seed and debit it only on success. */
    static Optional<Deeds.Result> plant(ServerLevel level, NornEntity host, Place place) {
        return tend(level, host, place, false);
    }

    static Optional<Deeds.Result> sow(ServerLevel level, NornEntity host, Place place) {
        return tend(level, host, place, true);
    }

    private static Optional<Deeds.Result> tend(ServerLevel level, NornEntity host, Place source, boolean wheat) {
        if (!ready(level, host, source)) return Optional.empty();
        Block plant = wheat ? Blocks.WHEAT : Blocks.DANDELION;
        for (Point target : nearby(source.source(), host.point())) {
            var pos = block(target);
            if (!allowed(level, host, target) || !level.isEmptyBlock(pos)) continue;
            if (wheat ? !level.getBlockState(pos.below()).is(Blocks.FARMLAND) : !soil(level, pos)) continue;
            var hit = level.clip(new ClipContext(host.getEyePosition(), Vec3.atBottomCenterOf(pos).add(0, -.1, 0),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, host));
            if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos.below())
                    || hit.getDirection() != Direction.UP) continue;
            if (place(level, host, pos, plant.defaultBlockState()))
                return result(host, wheat ? Deeds.Kind.SOW : Deeds.Kind.PLANT, target, plant, 1, false, false);
        }
        return Optional.empty();
    }

    private static boolean place(ServerLevel level, NornEntity host, BlockPos pos, BlockState plant) {
        if (!level.isEmptyBlock(pos) || !level.getFluidState(pos).isEmpty() || !vacant(level, pos)
                || !plant.canSurvive(level, pos) || !level.setBlockAndUpdate(pos, plant)) return false;
        level.gameEvent(GameEvent.BLOCK_PLACE, pos, GameEvent.Context.of(host, plant));
        var sound = plant.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1) * .5f, sound.getPitch() * .8f);
        return true;
    }

    private static boolean ready(ServerLevel level, NornEntity host, Place place) {
        return place != null && (place.site() == Site.FIELD || place.site() == Site.CROPS || place.site() == Site.FLOWERS)
                && place.source() != null && place.point() != null && host.norn() != null
                && host.level() == level && host.isAlive() && host.canInteractWithLevel()
                && !host.isFrozen() && !host.restingAtNight() && !host.isPassenger()
                && level.getGameRules().get(GameRules.MOB_GRIEFING)
                && host.point().distance(place.point()) <= 1 && allowed(level, host, place.source())
                && Perception.valid(level, host, place) && visible(level, host, block(place.source()));
    }

    private static boolean allowed(ServerLevel level, NornEntity host, Point point) {
        var pos = block(point);
        return host.point().distance(point) <= 3 && Ground.inside(level, point)
                && Agent.inside(host.norn(), level.getOverworldClockTime(), point)
                && level.isInsideBuildHeight(pos.below())
                && Perception.loaded(level, host.blockPosition(), pos)
                && Perception.loaded(level, pos.offset(-1, 0, -1), pos.offset(1, 0, 1))
                && host.mayInteract(level, pos) && level.mayInteract(host, pos)
                && !level.getBlockState(pos).hasBlockEntity() && level.getFluidState(pos).isEmpty();
    }

    private static boolean visible(ServerLevel level, NornEntity host, BlockPos pos) {
        var shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return false;
        var aim = Vec3.atLowerCornerOf(pos).add(shape.bounds().getCenter());
        var hit = level.clip(new ClipContext(host.getEyePosition(), aim, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.ANY, host));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos);
    }

    private static boolean vacant(ServerLevel level, BlockPos pos) {
        // Plants have no collision shape, so check the actual cell, including the actor.
        return level.getEntities((Entity) null, new AABB(pos).deflate(.001),
                e -> e.isAlive() && !e.isSpectator()).isEmpty();
    }

    private static boolean soil(ServerLevel level, BlockPos pos) {
        var floor = level.getBlockState(pos.below());
        return floor.is(Blocks.GRASS_BLOCK) || floor.is(Blocks.DIRT);
    }

    private static boolean byField(ServerLevel level, BlockPos pos) {
        for (var dir : Direction.Plane.HORIZONTAL)
            if (level.getBlockState(pos.below().relative(dir)).is(Blocks.FARMLAND)) return true;
        return false;
    }

    /** Same row height, at most two blocks from the subject. Try the closest tiles first. */
    static List<Point> nearby(Point source, Point here) {
        var targets = new ArrayList<Point>();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            if (dx * dx + dz * dz > 4 || dx == 0 && dz == 0) continue;
            var target = new Point(source.x() + dx, source.y(), source.z() + dz);
            if (!target.equals(here) && here.distance(target) <= 3) targets.add(target);
        }
        targets.sort(Comparator.comparingDouble(here::distance));
        return targets;
    }

    private static BlockPos block(Point p) { return new BlockPos(p.x(), p.y(), p.z()); }

    private static Optional<Deeds.Result> result(NornEntity host, Deeds.Kind action, Point at, Block block,
                                                 int count, boolean replanted, boolean savedSeed) {
        host.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
        return Optional.of(new Deeds.Result(action, at, id, count, replanted, savedSeed));
    }
}
