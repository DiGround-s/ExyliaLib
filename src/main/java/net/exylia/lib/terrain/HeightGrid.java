package net.exylia.lib.terrain;

import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import org.jetbrains.annotations.NotNull;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A coarse picture of a map's surface centred on 0, 0: one sample every {@link #CELL} blocks with the ground height,
 * the colour seen from above and whether a player can stand there. Filled once while the map is pregenerated
 * ({@link #record}), then flat spots, spawn spots and previews are read from memory without loading a chunk again.
 *
 * <pre>{@code
 * HeightGrid grid = new HeightGrid(1000);
 * // in the pregeneration's per-chunk step, on the chunk's thread:
 * grid.record(chunk.getChunkSnapshot(true, false, false), world.getMinHeight());
 * // afterwards, from any thread:
 * int y = grid.flat(x, z, 12, 3);                          // MIN_VALUE when not flat and safe
 * List<int[]> spawns = grid.spots(random, 40, 64, 100, 900);
 * }</pre>
 *
 * <p>Ground is what a player stands on: leaves, logs and plants are looked through, water counts (as {@link #WATER}).
 * Writes from several region threads touch distinct cells, so recording chunks in parallel is safe; read once every
 * chunk is recorded.
 *
 * @since 1.759.0
 */
public final class HeightGrid {

    /** Blocks between samples. */
    public static final int CELL = 4;
    public static final byte UNKNOWN = 0;
    public static final byte SAFE = 1;
    public static final byte WATER = 2;
    public static final byte UNSAFE = 3;

    private final int radius;
    private final int side;
    private final short[] ground;
    private final int[] colour;
    private final byte[] kind;

    /** An empty grid for the square from -radius to radius on both axes. */
    public HeightGrid(int radius) {
        this.radius = radius;
        this.side = radius * 2 / CELL + 1;
        this.ground = new short[side * side];
        this.colour = new int[side * side];
        this.kind = new byte[side * side];
    }

    public int radius() {
        return radius;
    }

    /** Index of the cell holding block x, z, or -1 outside the map. */
    public int index(int x, int z) {
        if (x < -radius || z < -radius || x > radius || z > radius) return -1;
        return Math.floorDiv(x + radius, CELL) * side + Math.floorDiv(z + radius, CELL);
    }

    /** Whether block x, z is the sample of its cell (cells are sampled at their corner). */
    public boolean isSample(int x, int z) {
        return Math.floorMod(x + radius, CELL) == 0 && Math.floorMod(z + radius, CELL) == 0 && index(x, z) >= 0;
    }

    /** Stores one sample; ignored outside the map. */
    public void set(int x, int z, int groundY, int rgb, byte what) {
        int i = index(x, z);
        if (i < 0) return;
        ground[i] = (short) groundY;
        colour[i] = rgb;
        kind[i] = what;
    }

    /**
     * Stores the samples of one chunk. Call it on the chunk's thread (or with any snapshot): it reads only the
     * snapshot.
     *
     * @param minY the world's minimum height
     */
    public void record(@NotNull ChunkSnapshot snap, int minY) {
        int baseX = snap.getX() << 4;
        int baseZ = snap.getZ() << 4;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = baseX + lx;
                int z = baseZ + lz;
                if (!isSample(x, z)) continue;
                int top = snap.getHighestBlockYAt(lx, lz);
                if (top < minY) continue; // an empty column (the End's void)
                while (top > minY && snap.getBlockType(lx, top, lz).isAir()) top--;
                int g = ground(snap, lx, lz, top, minY);
                set(x, z, g, colour(snap.getBlockData(lx, top, lz)), kindOf(snap.getBlockType(lx, g, lz)));
            }
        }
    }

    /** Marks a footprint unsafe (something was built there): spots and flat checks avoid it from now on. */
    public void block(int x0, int z0, int x1, int z1) {
        for (int x = x0 - Math.floorMod(x0 + radius, CELL); x <= x1; x += CELL) {
            for (int z = z0 - Math.floorMod(z0 + radius, CELL); z <= z1; z += CELL) {
                int i = index(x, z);
                if (i >= 0 && i < kind.length) kind[i] = UNSAFE;
            }
        }
    }

    /** Ground height of the cell holding x, z (0 when not recorded), or {@link Integer#MIN_VALUE} outside the map. */
    public int groundAt(int x, int z) {
        int i = index(x, z);
        return i < 0 ? Integer.MIN_VALUE : ground[i];
    }

    /** {@link #SAFE}, {@link #WATER}, {@link #UNSAFE}, or {@link #UNKNOWN} when not recorded or outside the map. */
    public byte kindAt(int x, int z) {
        int i = index(x, z);
        return i < 0 ? UNKNOWN : kind[i];
    }

    /**
     * The median ground under a square of {@code half} blocks around x, z when every sample there is standable and
     * the heights differ by at most {@code maxDiff}; otherwise {@link Integer#MIN_VALUE}.
     */
    public int flat(int x, int z, int half, int maxDiff) {
        List<Integer> heights = new ArrayList<>();
        for (int dx = -half; dx <= half; dx += CELL) {
            for (int dz = -half; dz <= half; dz += CELL) {
                int i = index(x + dx, z + dz);
                if (i < 0 || kind[i] != SAFE) return Integer.MIN_VALUE;
                heights.add((int) ground[i]);
            }
        }
        int min = heights.stream().mapToInt(h -> h).min().orElse(0);
        int max = heights.stream().mapToInt(h -> h).max().orElse(0);
        if (max - min > maxDiff) return Integer.MIN_VALUE;
        heights.sort(null);
        return heights.get(heights.size() / 2);
    }

    /**
     * The median recorded ground (water included) under a square of {@code half} blocks around x, z, whatever its
     * shape: the level to flatten a {@link Pad} to. {@link Integer#MIN_VALUE} when nothing there is recorded.
     */
    public int median(int x, int z, int half) {
        List<Integer> heights = new ArrayList<>();
        for (int dx = -half; dx <= half; dx += CELL) {
            for (int dz = -half; dz <= half; dz += CELL) {
                int i = index(x + dx, z + dz);
                if (i >= 0 && kind[i] != UNKNOWN) heights.add((int) ground[i]);
            }
        }
        if (heights.isEmpty()) return Integer.MIN_VALUE;
        heights.sort(null);
        return heights.get(heights.size() / 2);
    }

    /**
     * Standing spots spread over the map: random flat safe samples at least {@code minDistance} apart, inside
     * {@code maxFromCentre} and outside {@code minFromCentre} (round). Each is {x, feetY, z}; fewer than
     * {@code wanted} when the map has no more room.
     */
    public @NotNull List<int[]> spots(@NotNull Random random, int wanted, int minDistance, int minFromCentre, int maxFromCentre) {
        List<int[]> out = new ArrayList<>();
        long minSq = (long) minDistance * minDistance;
        for (int attempt = 0; attempt < wanted * 60 && out.size() < wanted; attempt++) {
            int x = random.nextInt(maxFromCentre * 2 + 1) - maxFromCentre;
            int z = random.nextInt(maxFromCentre * 2 + 1) - maxFromCentre;
            double d = Math.hypot(x, z);
            if (d < minFromCentre || d > maxFromCentre) continue;
            x -= Math.floorMod(x + radius, CELL);
            z -= Math.floorMod(z + radius, CELL);
            int y = flat(x, z, CELL, 2);
            if (y == Integer.MIN_VALUE) continue;
            boolean far = true;
            for (int[] s : out) {
                long dx = s[0] - x;
                long dz = s[2] - z;
                if (dx * dx + dz * dz < minSq) {
                    far = false;
                    break;
                }
            }
            if (far) out.add(new int[]{x, y + 1, z});
        }
        return out;
    }

    /** Stores heights and kinds (not colours), gzipped, so spots can be found later without the world. */
    public void write(@NotNull Path file) throws IOException {
        try (var out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file))))) {
            out.writeInt(radius);
            for (short g : ground) out.writeShort(g);
            out.write(kind);
            for (int c : colour) out.writeInt(c);
        }
    }

    /** Reads a grid {@link #write} stored. */
    public static @NotNull HeightGrid read(@NotNull Path file) throws IOException {
        try (var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            HeightGrid grid = new HeightGrid(in.readInt());
            for (int i = 0; i < grid.ground.length; i++) grid.ground[i] = in.readShort();
            in.readFully(grid.kind);
            // Colours follow the kinds; a file from before they were stored simply ends here.
            try {
                for (int i = 0; i < grid.colour.length; i++) grid.colour[i] = in.readInt();
            } catch (java.io.EOFException ignored) {
                // preview stays dark
            }
            return grid;
        }
    }

    /** How many samples were recorded, for a sanity check after pregeneration. */
    public int filled() {
        int count = 0;
        for (byte k : kind) if (k != UNKNOWN) count++;
        return count;
    }

    /** A {@code size}×{@code size} top-down PNG, shaded by slope like a vanilla map. */
    public void writePreview(@NotNull Path file, int size) throws IOException {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        double blocksPerPixel = radius * 2.0 / size;
        for (int px = 0; px < size; px++) {
            for (int pz = 0; pz < size; pz++) {
                int x = (int) Math.floor(-radius + (px + 0.5) * blocksPerPixel);
                int z = (int) Math.floor(-radius + (pz + 0.5) * blocksPerPixel);
                int i = index(x, z);
                if (i < 0 || kind[i] == UNKNOWN) continue;
                int north = index(x, z - (int) Math.ceil(blocksPerPixel));
                double shade = 1.0;
                if (kind[i] != WATER && north >= 0 && kind[north] != UNKNOWN) {
                    shade = ground[i] > ground[north] ? 1.12 : ground[i] < ground[north] ? 0.82 : 1.0;
                }
                image.setRGB(px, pz, scale(colour[i], shade));
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }

    /** The ground under {@code top} in a column: the first block down that {@link #isGround} accepts. */
    public static int ground(@NotNull ChunkSnapshot snap, int lx, int lz, int top, int minY) {
        int g = top;
        while (g > minY && !isGround(snap.getBlockType(lx, g, lz))) g--;
        return g;
    }

    /** What a player stands on: solid blocks other than leaves and logs, and liquids. */
    public static boolean isGround(@NotNull Material m) {
        if (m == Material.WATER || m == Material.LAVA) return true;
        return m.isSolid() && !Tag.LEAVES.isTagged(m) && !Tag.LOGS.isTagged(m);
    }

    /** The kind of a ground block. */
    public static byte kindOf(@NotNull Material ground) {
        if (ground == Material.WATER) return WATER;
        return ground == Material.LAVA || ground == Material.MAGMA_BLOCK || ground == Material.CACTUS
                || ground == Material.POWDER_SNOW || ground == Material.POINTED_DRIPSTONE || ground == Material.CAMPFIRE
                ? UNSAFE : SAFE;
    }

    /** The colour a vanilla map draws a block in, grey when the server cannot tell. */
    public static int colour(@NotNull BlockData data) {
        try {
            return data.getMapColor().asRGB();
        } catch (RuntimeException e) {
            return 0x7F7F7F;
        }
    }

    private static int scale(int rgb, double f) {
        int r = Math.min(255, (int) (((rgb >> 16) & 0xFF) * f));
        int g = Math.min(255, (int) (((rgb >> 8) & 0xFF) * f));
        int b = Math.min(255, (int) ((rgb & 0xFF) * f));
        return (r << 16) | (g << 8) | b;
    }

    @Override
    public String toString() {
        return "HeightGrid[" + side + "x" + side + ", filled " + filled() + "/" + kind.length + "]";
    }
}
