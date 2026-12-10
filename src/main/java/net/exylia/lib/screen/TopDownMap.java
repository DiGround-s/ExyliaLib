package net.exylia.lib.screen;

import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * A box of the world seen from above, as coloured rectangles a screen draws cheaply: a minimap, a trapper's view of
 * a course, a plot overview.
 *
 * <pre>{@code
 * TopDownMap.area(world, minX, minZ, maxX, maxZ).heights(60, 120).render(plugin).thenAccept(map ->
 *         map.draw(session.scene("map"), "map", 2.0));            // 2 screen pixels a map pixel; any thread
 * double[] dot = map.toPixel(runner.getX(), runner.getZ());       // where a player stands, in map pixels
 * }</pre>
 *
 * <p><b>Why rectangles.</b> A pixel picture is one glyph per pixel four times over, so a 96 × 96 map is about 37,000
 * glyphs and takes most of a client's graphics card (measured: 85-95 % GPU against 5 % for the world). The same map
 * merged into same-colour rectangles is a few dozen boxes and costs 2-6 %. Colours are rounded so that neighbours
 * that look alike merge; past the rectangle budget they are rounded harder, then the map is drawn at half the
 * resolution, until it fits.
 *
 * <p><b>Threads.</b> {@link Builder#render} reads each chunk on the thread that owns it (a Folia region) as a snapshot
 * and builds the map off the main threads; the future completes on an async thread. Render once (a round, a
 * visit), not per frame: the map is a still picture, the moving parts are sprites on top of it.
 *
 * @since 1.790.0
 */
public final class TopDownMap {

    /** One rectangle of the map, in map pixels from its top left (north-west), {@code argb} its colour. */
    public record Rect(int x, int y, int width, int height, int argb) {
    }

    private final int width;
    private final int height;
    private final int[] pixels;
    private final double blocksPerPixel;
    private final double minX;
    private final double minZ;
    private final List<Rect> rects;

    private TopDownMap(int width, int height, int[] pixels, double blocksPerPixel, double minX, double minZ, List<Rect> rects) {
        this.width = width;
        this.height = height;
        this.pixels = pixels;
        this.blocksPerPixel = blocksPerPixel;
        this.minX = minX;
        this.minZ = minZ;
        this.rects = List.copyOf(rects);
    }

    /** A map of the blocks from {@code (minX, minZ)} to {@code (maxX, maxZ)}, both included. */
    public static @NotNull Builder area(@NotNull World world, int minX, int minZ, int maxX, int maxZ) {
        return new Builder(world, Math.min(minX, maxX), Math.min(minZ, maxZ), Math.max(minX, maxX), Math.max(minZ, maxZ));
    }

    /**
     * A map from colours already known (row by row, {@code 0} for nothing), fitted to {@code budget} rectangles.
     * What {@link Builder#render} ends with; public for maps that do not come from the world.
     */
    public static @NotNull TopDownMap of(int width, int height, int @NotNull [] argb, double blocksPerPixel,
                                         double minX, double minZ, int budget) {
        int[] grid = argb.clone();
        int w = width, h = height;
        double scale = blocksPerPixel;
        while (true) {
            for (int shift = 3; shift <= 6; shift++) {
                int[] rounded = round(grid, shift);
                List<Rect> rects = mesh(rounded, w, h);
                if (rects.size() <= budget) return new TopDownMap(w, h, rounded, scale, minX, minZ, rects);
            }
            if (w <= 8 || h <= 8) {
                int[] rounded = round(grid, 6);
                return new TopDownMap(w, h, rounded, scale, minX, minZ, mesh(rounded, w, h));
            }
            int nw = (w + 1) / 2, nh = (h + 1) / 2;
            int[] half = new int[nw * nh];
            for (int y = 0; y < nh; y++) for (int x = 0; x < nw; x++) half[y * nw + x] = grid[(2 * y) * w + 2 * x];
            grid = half;
            w = nw;
            h = nh;
            scale *= 2;
        }
    }

    /** Width in map pixels. */
    public int width() {
        return width;
    }

    /** Height in map pixels (north to south). */
    public int height() {
        return height;
    }

    /** World blocks one map pixel covers along each side. */
    public double blocksPerPixel() {
        return blocksPerPixel;
    }

    /** The colour of one map pixel, {@code 0} where there is nothing. */
    public int argb(int x, int y) {
        return pixels[y * width + x];
    }

    /** The rectangles, largest regions merged; draw them in this order. */
    public @NotNull List<Rect> rects() {
        return rects;
    }

    /** Where a world position falls on the map, in map pixels (may be outside {@code 0..width}). */
    public double @NotNull [] toPixel(double worldX, double worldZ) {
        return new double[]{(worldX - minX) / blocksPerPixel, (worldZ - minZ) / blocksPerPixel};
    }

    /**
     * Puts the map on a scene as one {@code rect} sprite per rectangle, named {@code prefix + index}, at layer -1 so
     * sprites added later stand on it. Anything named with the prefix from an earlier draw is replaced.
     *
     * @param pixelSize screen pixels per map pixel
     */
    public void draw(@NotNull ScreenScene scene, @NotNull String prefix, double pixelSize) {
        for (int i = 0; scene.has(prefix + i); i++) scene.remove(prefix + i);
        int i = 0;
        for (Rect r : rects) {
            scene.sprite(prefix + i++).rect(r.width * pixelSize, r.height * pixelSize, String.format("#%06x", r.argb & 0xFFFFFF))
                    .at(r.x * pixelSize, r.y * pixelSize).layer(-1);
        }
    }

    static int[] round(int[] argb, int shift) {
        int[] out = new int[argb.length];
        int mask = (0xFF >> shift) << shift, half = shift == 0 ? 0 : 1 << (shift - 1);
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            if ((c >>> 24) == 0) continue;
            int r = Math.min(255, (((c >> 16) & 255) + half) & mask), g = Math.min(255, (((c >> 8) & 255) + half) & mask),
                    b = Math.min(255, ((c & 255) + half) & mask);
            out[i] = 0xFF000000 | r << 16 | g << 8 | b;
        }
        return out;
    }

    /** Greedy meshing: from the top left, each unclaimed pixel grows right, then down, as far as its colour goes. */
    static List<Rect> mesh(int[] argb, int w, int h) {
        boolean[] used = new boolean[argb.length];
        List<Rect> out = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int at = y * w + x;
                if (used[at] || argb[at] == 0) continue;
                int c = argb[at], rw = 1, rh = 1;
                while (x + rw < w && !used[at + rw] && argb[at + rw] == c) rw++;
                grow:
                while (y + rh < h) {
                    for (int i = 0; i < rw; i++) {
                        int p = (y + rh) * w + x + i;
                        if (used[p] || argb[p] != c) break grow;
                    }
                    rh++;
                }
                for (int j = 0; j < rh; j++) for (int i = 0; i < rw; i++) used[(y + j) * w + x + i] = true;
                out.add(new Rect(x, y, rw, rh, c));
            }
        }
        return out;
    }

    /** Settings for one render. */
    public static final class Builder {

        private final World world;
        private final int minX, minZ, maxX, maxZ;
        private int minY;
        private int maxY;
        private int maxPixels = 96;
        private int budget = 150;
        private boolean shading = true;
        private Function<BlockData, Integer> colours = Builder::mapColour;

        private Builder(World world, int minX, int minZ, int maxX, int maxZ) {
            this.world = world;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.minY = world.getMinHeight();
            this.maxY = world.getMaxHeight() - 1;
        }

        /** Only blocks from {@code minY} to {@code maxY} are seen: leave out a roof, a booth above the area. */
        public @NotNull Builder heights(int minY, int maxY) {
            this.minY = Math.min(minY, maxY);
            this.maxY = Math.max(minY, maxY);
            return this;
        }

        /** The longest side in map pixels before blocks are grouped (96 by default, at most 256). */
        public @NotNull Builder resolution(int maxPixels) {
            this.maxPixels = Math.clamp(maxPixels, 8, 256);
            return this;
        }

        /** The most rectangles the map may become (150 by default; a screen holds 400 displays in all). */
        public @NotNull Builder budget(int rects) {
            this.budget = Math.max(1, rects);
            return this;
        }

        /** Whether a block higher than the one north of it is drawn lighter and a lower one darker (on by default). */
        public @NotNull Builder shading(boolean shading) {
            this.shading = shading;
            return this;
        }

        /**
         * What colour a block is seen as from above: an ARGB, {@code 0} for nothing (the column is left empty), or
         * {@code null} to look through it at what is below. By default the block's map colour, glass and air
         * looked through. A game's own palette (floor, wall, hazard) reads better and merges into fewer rectangles.
         */
        public @NotNull Builder colours(@NotNull Function<BlockData, Integer> colours) {
            this.colours = colours;
            return this;
        }

        /** Reads the area chunk by chunk on each owner's thread, then builds the map asynchronously. */
        public @NotNull CompletableFuture<TopDownMap> render(@NotNull Plugin plugin) {
            TaskScheduler tasks = Tasks.of(plugin);
            Map<Long, CompletableFuture<ChunkSnapshot>> chunks = new HashMap<>();
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                    int x = cx, z = cz;
                    CompletableFuture<ChunkSnapshot> snap = new CompletableFuture<>();
                    tasks.runAtLocation(new Location(world, x << 4, 0, z << 4), () -> {
                        try {
                            snap.complete(world.getChunkAt(x, z).getChunkSnapshot(true, false, false));
                        } catch (RuntimeException e) {
                            snap.completeExceptionally(e);
                        }
                    });
                    chunks.put(key(x, z), snap);
                }
            }
            CompletableFuture<TopDownMap> result = new CompletableFuture<>();
            CompletableFuture.allOf(chunks.values().toArray(CompletableFuture[]::new)).whenComplete((ok, error) -> {
                if (error != null) {
                    result.completeExceptionally(error);
                    return;
                }
                tasks.runAsync(() -> {
                    try {
                        Map<Long, ChunkSnapshot> read = new HashMap<>();
                        chunks.forEach((k, f) -> read.put(k, f.join()));
                        result.complete(build(read::get));
                    } catch (RuntimeException e) {
                        result.completeExceptionally(e);
                    }
                });
            });
            return result;
        }

        /** The map from snapshots already taken (the caller's thread). */
        @NotNull TopDownMap build(@NotNull Function<Long, @Nullable ChunkSnapshot> chunks) {
            int spanX = maxX - minX + 1, spanZ = maxZ - minZ + 1;
            int group = (int) Math.ceil(Math.max(spanX, spanZ) / (double) maxPixels);
            int w = (spanX + group - 1) / group, h = (spanZ + group - 1) / group;
            int[] argb = new int[w * h];
            int[] tops = new int[w * h];
            for (int py = 0; py < h; py++) {
                for (int px = 0; px < w; px++) {
                    int x = minX + px * group, z = minZ + py * group;
                    ChunkSnapshot snap = chunks.apply(key(x >> 4, z >> 4));
                    if (snap == null) continue;
                    int lx = x & 15, lz = z & 15;
                    int top = Math.min(maxY, snap.getHighestBlockYAt(lx, lz));
                    for (int y = top; y >= minY; y--) {
                        BlockData data = snap.getBlockData(lx, y, lz);
                        if (data.getMaterial().isAir()) continue;
                        Integer colour = colours.apply(data);
                        if (colour == null) continue;
                        argb[py * w + px] = colour;
                        tops[py * w + px] = y;
                        break;
                    }
                }
            }
            if (shading) {
                for (int py = h - 1; py >= 1; py--) {
                    for (int px = 0; px < w; px++) {
                        int i = py * w + px, n = i - w;
                        if (argb[i] == 0 || argb[n] == 0) continue;
                        int d = Integer.compare(tops[i], tops[n]);
                        if (d != 0) argb[i] = shade(argb[i], d > 0 ? 1.12 : 0.82);
                    }
                }
            }
            return TopDownMap.of(w, h, argb, group, minX, minZ, budget);
        }

        private static @Nullable Integer mapColour(BlockData data) {
            Material m = data.getMaterial();
            if (m.isAir()) return null;
            int rgb = data.getMapColor().asRGB();
            return rgb == 0 ? null : 0xFF000000 | rgb;
        }

        private static int shade(int argb, double f) {
            int r = (int) Math.min(255, ((argb >> 16) & 255) * f), g = (int) Math.min(255, ((argb >> 8) & 255) * f),
                    b = (int) Math.min(255, (argb & 255) * f);
            return 0xFF000000 | r << 16 | g << 8 | b;
        }

        private static long key(int cx, int cz) {
            return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
        }
    }
}
