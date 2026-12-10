package net.exylia.lib.terrain;

import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.util.world.Chunks;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

/**
 * A level pad cut into the land: everything within {@code radius} of the centre is brought to height {@code y}
 * (hills cut, trees on it cleared, holes and water filled), and the next {@code blend} blocks ease from {@code y}
 * back to the natural ground, so the pad reads as part of the land instead of a step. For a spawn, a koth, an arena.
 *
 * <pre>{@code
 * int y = grid.median(0, 0, 60);                       // or any level you choose
 * Pad.square(0, 0, 60, 24, y).apply(tasks, world)
 *         .thenRun(() -> pasteSpawn(world, y));
 * }</pre>
 *
 * <p>The surface keeps each column's own top block (grass stays grass, sand stays sand, dirt under grass); a column
 * whose ground was water, lava or a thin block gets grass. Blocks are set without physics. Trees standing in the blend
 * ring are kept unless the ring cuts under them.
 *
 * @param centreX block x of the centre
 * @param centreZ block z of the centre
 * @param radius  blocks from the centre that end exactly at {@code y}
 * @param blend   blocks past {@code radius} eased back to the natural ground (0 for a hard edge)
 * @param y       the pad's surface height
 * @param square  a square pad (distance is the larger of |dx| and |dz|) instead of a round one
 * @since 1.759.0
 */
public record Pad(int centreX, int centreZ, int radius, int blend, int y, boolean square) {

    public Pad {
        if (radius < 0 || blend < 0) throw new IllegalArgumentException("radius " + radius + ", blend " + blend);
    }

    public static @NotNull Pad round(int centreX, int centreZ, int radius, int blend, int y) {
        return new Pad(centreX, centreZ, radius, blend, y, false);
    }

    public static @NotNull Pad square(int centreX, int centreZ, int radius, int blend, int y) {
        return new Pad(centreX, centreZ, radius, blend, y, true);
    }

    /** How far from the centre the pad changes anything. */
    public int reach() {
        return radius + blend;
    }

    /** Distance of block x, z from the centre, in this pad's shape. */
    public double distance(int x, int z) {
        int dx = Math.abs(x - centreX);
        int dz = Math.abs(z - centreZ);
        return square ? Math.max(dx, dz) : Math.hypot(dx, dz);
    }

    /**
     * The surface height the pad wants at x, z, given the natural ground there: {@code y} on the pad, the natural
     * ground past the reach, and a smoothstep between them across the blend ring.
     */
    public int target(int x, int z, int natural) {
        double d = distance(x, z);
        if (d <= radius) return y;
        if (d >= reach()) return natural;
        double t = (d - radius) / blend;
        double w = t * t * (3 - 2 * t);
        return (int) Math.round(y + (natural - y) * w);
    }

    /**
     * Shapes the world, one chunk per tick, each on the thread that owns it (loaded with {@code getChunkAtAsync},
     * never synchronously). Safe to call from any thread. Cancelling the returned future stops it after the chunk in
     * hand; the chunks already shaped stay shaped.
     *
     * @return completes once every chunk in reach is shaped, or exceptionally with the first chunk that failed
     */
    public @NotNull CompletableFuture<Void> apply(@NotNull TaskScheduler tasks, @NotNull World world) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        int x0 = (centreX - reach()) >> 4;
        int z0 = (centreZ - reach()) >> 4;
        int x1 = (centreX + reach()) >> 4;
        int z1 = (centreZ + reach()) >> 4;
        // ponytail: one chunk a tick, no MSPT feedback; a pad is a few hundred chunks at most.
        step(tasks, world, x0, z0, x1, z0, z1, result);
        return result;
    }

    private void step(TaskScheduler tasks, World world, int cx, int cz, int x1, int z0, int z1, CompletableFuture<Void> result) {
        if (result.isDone()) return;
        if (cx > x1) {
            result.complete(null);
            return;
        }
        int nextX = cz < z1 ? cx : cx + 1;
        int nextZ = cz < z1 ? cz + 1 : z0;
        tasks.runAsyncLater(1, () -> Chunks.at(tasks, world, cx, cz, chunk -> {
            shape(chunk);
            return null;
        }).whenComplete((ignored, error) -> {
            if (error != null) result.completeExceptionally(error);
            else step(tasks, world, nextX, nextZ, x1, z0, z1, result);
        }));
    }

    /** On the chunk's thread. */
    private void shape(Chunk chunk) {
        int minY = chunk.getWorld().getMinHeight();
        int maxY = chunk.getWorld().getMaxHeight() - 1;
        ChunkSnapshot snap = chunk.getChunkSnapshot(true, false, false);
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = baseX + lx;
                int z = baseZ + lz;
                double d = distance(x, z);
                if (d >= reach() && d > radius) continue;
                int top = snap.getHighestBlockYAt(lx, lz);
                if (top < minY) continue; // an empty column (the End's void)
                while (top > minY && snap.getBlockType(lx, top, lz).isAir()) top--;
                int g = HeightGrid.ground(snap, lx, lz, top, minY);
                if (snap.getBlockType(lx, g, lz).isAir()) continue;
                int target = Math.min(Math.max(target(x, z, g), minY + 1), maxY);
                Material surface = surface(snap.getBlockType(lx, g, lz));
                Material filler = filler(surface);
                if (d <= radius || target < g) {
                    for (int y = target + 1; y <= top; y++) set(chunk, lx, y, lz, Material.AIR);
                }
                for (int y = g; y < target; y++) set(chunk, lx, y, lz, filler);
                set(chunk, lx, target, lz, surface);
            }
        }
    }

    private static void set(Chunk chunk, int lx, int y, int lz, Material material) {
        var block = chunk.getBlock(lx, y, lz);
        if (block.getType() != material) block.setType(material, false);
    }

    static Material surface(Material ground) {
        return ground.isOccluding() && !ground.hasGravity() || ground == Material.SAND || ground == Material.RED_SAND
                ? ground : Material.GRASS_BLOCK;
    }

    static Material filler(Material surface) {
        return switch (surface) {
            case GRASS_BLOCK, PODZOL, MYCELIUM, DIRT_PATH, MOSS_BLOCK -> Material.DIRT;
            case SAND -> Material.SANDSTONE;
            case RED_SAND -> Material.RED_SANDSTONE;
            default -> surface;
        };
    }
}
