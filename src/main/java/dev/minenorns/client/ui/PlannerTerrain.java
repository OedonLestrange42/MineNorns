package dev.minenorns.client.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * North-up, one texel per world column. A tile covers 4x4 chunks, so dragging
 * the map only samples newly visible chunks, even at fractional zoom levels.
 * All world reads and texture updates stay on the client thread.
 */
final class PlannerTerrain implements AutoCloseable {
    private static final int UNKNOWN = Integer.MIN_VALUE;
    private static final int SIDE = 64, BUDGET = 12;
    private static final int BACKGROUND = 0xff111f2c;
    private static long nextTexture;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private final int[] heights = new int[17 * 17]; // plus one northern/western neighbour for shadows
    private final Map<Long, Tile> tiles = new HashMap<>();
    private final List<Chunk> visible = new ArrayList<>();
    private ClientLevel world;
    private Bounds bounds;
    private int slice, cursor;

    private record Chunk(int x, int z, Tile tile) {
        int index() { return (z & 3) * 4 + (x & 3); }
        int ox() { return (x & 3) * 16; }
        int oz() { return (z & 3) * 16; }
    }

    /** A replacement at the same coordinates must invalidate the old pixels
     * immediately, even when an unload and reload both occurred between draws. */
    static final class Stamp extends WeakReference<Object> {
        private final int slice;
        private long sampled;

        Stamp(Object chunk, int slice, long sampled) {
            super(chunk);
            this.slice = slice;
            this.sampled = sampled;
        }

        boolean matches(Object chunk, int cut) { return chunk != null && cut == slice && refersTo(chunk); }
        boolean due(long now) { return now < sampled || now - sampled >= 40; }
    }

    /** Half-open bounds converted to inclusive chunk indices, including negative coordinates. */
    record Bounds(int west, int north, int east, int south) {
        static Bounds of(double cx, double cz, double halfWidth, double halfHeight) {
            // The client cannot have more than a few dozen chunks in each direction.
            double w = Math.min(halfWidth, 1024), h = Math.min(halfHeight, 1024);
            return new Bounds((int) Math.floor((cx - w) / 16), (int) Math.floor((cz - h) / 16),
                    (int) Math.ceil((cx + w) / 16) - 1, (int) Math.ceil((cz + h) / 16) - 1);
        }

        boolean overlaps(int x, int z) {
            return (x >> 4) <= east && ((x + SIDE - 1) >> 4) >= west
                    && (z >> 4) <= south && ((z + SIDE - 1) >> 4) >= north;
        }
    }

    private void plan(Bounds next) {
        if (next.equals(bounds)) return;
        bounds = next;
        cursor = 0;
        visible.clear();
        tiles.values().removeIf(tile -> {
            if (next.overlaps(tile.x, tile.z)) return false;
            tile.close();
            return true;
        });
        for (int z = next.north; z <= next.south; z++) for (int x = next.west; x <= next.east; x++) {
            long key = ((long) (x >> 2) << 32) | Integer.toUnsignedLong(z >> 2);
            var tile = tiles.get(key);
            if (tile == null) {
                tile = new Tile((x >> 2) * SIDE, (z >> 2) * SIDE);
                tiles.put(key, tile);
            }
            visible.add(new Chunk(x, z, tile));
        }
        visible.sort(Comparator.comparingInt(c -> Math.abs(c.x * 2 - next.west - next.east)
                + Math.abs(c.z * 2 - next.north - next.south)));
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int width, int height,
              double centerX, double centerZ, double pixelsPerBlock, int sliceY) {
        ClientLevel level = Minecraft.getInstance().level;
        if (world != level || slice != sliceY) {
            close();
            world = level;
            slice = sliceY;
        }
        g.fill(x, y, x + width, y + height, BACKGROUND);
        if (level == null || width < 1 || height < 1 || !(pixelsPerBlock > 0)) return;
        plan(Bounds.of(centerX, centerZ, width * .5 / pixelsPerBlock, height * .5 / pixelsPerBlock));
        update(level);
        g.enableScissor(x, y, x + width, y + height);
        try {
            double midX = x + width * .5, midY = y + height * .5;
            for (var tile : tiles.values()) {
                if (tile.texture == null) continue;
                if (tile.dirty) {
                    tile.texture.upload();
                    tile.dirty = false;
                }
                double left = midX + (tile.x - centerX) * pixelsPerBlock;
                double top = midY + (tile.z - centerZ) * pixelsPerBlock;
                double size = SIDE * pixelsPerBlock;
                g.blit(tile.id, (int) Math.round(left), (int) Math.round(top),
                        (int) Math.round(left + size), (int) Math.round(top + size), 0, 1, 0, 1);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void update(ClientLevel level) {
        long deadline = System.nanoTime() + 2_000_000;
        long now = level.getGameTime();
        int sampled = 0;
        for (var c : visible) {
            // getChunkNow uses create=false. A missing chunk stays blank, and we
            // never hold a reference to a chunk after it leaves the client cache.
            var chunk = level.getChunkSource().getChunkNow(c.x, c.z);
            Stamp stamp = c.tile.stamps[c.index()];
            if (stamp != null) {
                if (stamp.matches(chunk, slice)) continue;
                c.tile.texture.getPixels().fillRect(c.ox(), c.oz(), 16, 16, 0);
                c.tile.stamps[c.index()] = null;
                c.tile.dirty = true;
            }
            if (chunk == null || sampled >= BUDGET || sampled > 0 && System.nanoTime() >= deadline) continue;
            c.tile.allocate();
            sample(level, chunk, c.x * 16, c.z * 16, c.tile, c.ox(), c.oz());
            c.tile.stamps[c.index()] = new Stamp(chunk, slice, now);
            sampled++;
        }
        // New cells get priority. Rotate through existing ones with any spare
        // budget so a slow machine can still finish a fully zoomed-out map.
        for (int i = 0; i < visible.size() && sampled < BUDGET; i++) {
            if (sampled > 0 && System.nanoTime() >= deadline) break;
            Chunk c = visible.get(cursor);
            cursor = (cursor + 1) % visible.size();
            Stamp stamp = c.tile.stamps[c.index()];
            if (stamp == null || !stamp.due(now)) continue;
            var chunk = level.getChunkSource().getChunkNow(c.x, c.z);
            if (!stamp.matches(chunk, slice)) continue;
            sample(level, chunk, c.x * 16, c.z * 16, c.tile, c.ox(), c.oz());
            stamp.sampled = now;
            sampled++;
        }
    }

    private void sample(ClientLevel level, LevelChunk chunk, int x, int z, Tile tile, int ox, int oz) {
        var north = level.getChunkSource().getChunkNow(x >> 4, (z >> 4) - 1);
        var west = level.getChunkSource().getChunkNow((x >> 4) - 1, z >> 4);
        for (int i = 0; i < 16; i++) {
            heights[i + 1] = top(north, x + i, z - 1, slice);
            heights[(i + 1) * 17] = top(west, x - 1, z + i, slice);
        }
        var image = tile.texture.getPixels();
        for (int j = 0; j < 16; j++) for (int i = 0; i < 16; i++) {
            int p = (j + 1) * 17 + i + 1;
            int y = heights[p] = top(chunk, x + i, z + j, slice);
            int pixel = 0;
            if (y != UNKNOWN) {
                var state = chunk.getBlockState(pos.set(x + i, y, z + j));
                var color = state.getMapColor(chunk, pos);
                int rgb = color == MapColor.NONE ? 0x98b4bf : color.col;
                if (state.getFluidState().is(FluidTags.WATER)) {
                    int depth = 1;
                    while (depth < 5 && y - depth >= level.getMinY()
                            && chunk.getFluidState(x + i, y - depth, z + j).is(FluidTags.WATER)) depth++;
                    rgb = 0x499dcc - depth * 0x070b08;
                }
                pixel = shade(rgb, y, heights[p - 17], heights[p - 1], slice);
            }
            if (image.getPixel(ox + i, oz + j) != pixel) {
                image.setPixel(ox + i, oz + j, pixel);
                tile.dirty = true;
            }
        }
    }

    static int shade(int rgb, int y, int north, int west, int sliceY) {
        int slope = (north == UNKNOWN ? 0 : 18 * (y - north)) + (west == UNKNOWN ? 0 : 10 * (y - west));
        int light = 91 + Math.clamp(slope, -32, 20);
        if (y >= sliceY) light -= 24; // solid cut walls stand out from the room floor
        int r = Math.min(255, (rgb >> 16 & 255) * light / 100);
        int g = Math.min(255, (rgb >> 8 & 255) * light / 100);
        int b = Math.min(255, (rgb & 255) * light / 100);
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    /** Include the head space on a cut floor, so walls and doors stay visible.
     * Use a received heightmap but never ask a chunk to prime a missing one. */
    private int top(LevelChunk chunk, int x, int z, int sliceY) {
        if (chunk == null) return UNKNOWN;
        var type = Heightmap.Types.MOTION_BLOCKING;
        int top = chunk.hasPrimedHeightmap(type) ? chunk.getHeight(type, x, z)
                : chunk.getMinY() + (chunk.getHighestFilledSectionIndex() + 1) * 16 - 1;
        for (int y = ceiling(top, sliceY); y >= chunk.getMinY(); y--) {
            if (chunk.getSections()[chunk.getSectionIndex(y)].hasOnlyAir()) {
                y &= ~15;
                continue;
            }
            var state = chunk.getBlockState(pos.set(x, y, z));
            if (!state.isAir() && (!state.getFluidState().isEmpty()
                    || !state.getCollisionShape(chunk, pos).isEmpty())) return y;
        }
        return UNKNOWN;
    }

    static int ceiling(int top, int sliceY) { return sliceY < top ? sliceY + 1 : top; }

    /** Picking is a fresh read, independent of the texture's refresh interval.
     * The server remains authoritative when the user saves a location. */
    int surfaceY(int blockX, int blockZ, int sliceY) {
        var level = Minecraft.getInstance().level;
        if (level == null) return UNKNOWN;
        var chunk = level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
        int y = top(chunk, blockX, blockZ, sliceY);
        if (y == UNKNOWN || y >= sliceY || y + 2 > level.getMaxY()) return UNKNOWN;
        var floor = pos.set(blockX, y, blockZ);
        if (!level.getWorldBorder().isWithinBounds(floor)
                || !chunk.getBlockState(floor).isFaceSturdy(chunk, floor, Direction.UP)
                || !chunk.getFluidState(blockX, y + 1, blockZ).isEmpty()
                || !chunk.getFluidState(blockX, y + 2, blockZ).isEmpty()) return UNKNOWN;
        return level.noCollision(new AABB(blockX + .2, y + 1, blockZ + .2,
                blockX + .8, y + 2.8, blockZ + .8)) ? y + 1 : UNKNOWN;
    }

    @Override public void close() {
        tiles.values().forEach(Tile::close);
        tiles.clear();
        visible.clear();
        bounds = null;
        world = null;
    }

    private static final class Tile {
        private final int x, z;
        private final Stamp[] stamps = new Stamp[16];
        private DynamicTexture texture;
        private Identifier id;
        private boolean dirty;

        Tile(int x, int z) { this.x = x; this.z = z; }

        void allocate() {
            if (texture != null) return;
            id = Identifier.fromNamespaceAndPath("minenorns", "terrain/" + Long.toHexString(++nextTexture));
            texture = new DynamicTexture("MineNorns terrain", SIDE, SIDE, true);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            dirty = true;
        }

        void close() {
            if (texture != null) Minecraft.getInstance().getTextureManager().release(id);
        }
    }
}
