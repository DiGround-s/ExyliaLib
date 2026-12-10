package net.exylia.lib.util.world.match;

import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Generates every chunk of a square around 0,0 without freezing the server: {@code getChunkAtAsync}, nearest chunks
 * first, with a number of loads in flight that halves while the slowest recent tick is over {@code msptHigh} and grows
 * while the server is idle. Each generated chunk may be handed to a shaping step. No ticket is held on the chunks
 * (dropping one cancels neighbours mid-generation, and Moonrise never reschedules them). Folia keeps no tick times on
 * the global thread, so there the pace stays at {@code startInFlight}.
 *
 * <pre>{@code
 * Pregeneration.start(plugin, tasks, world, 384, Pregeneration.Settings.DEFAULTS, null)
 *         .future().thenRun(() -> log("done"));
 * }</pre>
 *
 * @since 1.757.0
 */
public final class Pregeneration {

    /**
     * How hard to push.
     *
     * @param startInFlight chunk loads in flight at the start (and always, on Folia)
     * @param minInFlight   the floor while the server is busy
     * @param maxInFlight   the ceiling while it is idle
     * @param msptHigh      a recent tick slower than this halves the loads in flight
     * @param msptLow       an average tick faster than this adds four
     */
    public record Settings(int startInFlight, int minInFlight, int maxInFlight, double msptHigh, double msptLow) {
        /** 24 in flight to start, 2 to 64, halving over 25 ms ticks and growing under 12 ms (ExyliaUhcCore's tuning). */
        public static final Settings DEFAULTS = new Settings(24, 2, 64, 25.0, 12.0);
    }

    private static final int MAX_SHAPING = 192;

    private final Plugin plugin;
    private final TaskScheduler tasks;
    private final World world;
    private final Settings settings;
    private final @Nullable Function<Chunk, CompletableFuture<Void>> shape;
    private final Deque<int[]> queue = new ArrayDeque<>();
    private final CompletableFuture<Void> result = new CompletableFuture<>();
    private final int total;
    private volatile int done;
    private volatile int limit;
    private volatile int failed;
    private int inFlight;
    private int shaping;
    private volatile double msptMax;
    private double msptAvgSum;
    private int msptSamples;
    private TaskHandle timer;
    /** Chunks asked for and not finished yet (x, z packed), to name them if they never come back. */
    private final Set<Long> open = new HashSet<>();
    private int lastDone = -1;
    private int stalledSeconds;

    private Pregeneration(Plugin plugin, TaskScheduler tasks, World world, int blockRadius, Settings settings,
                          @Nullable Function<Chunk, CompletableFuture<Void>> shape) {
        this.plugin = plugin;
        this.tasks = tasks;
        this.world = world;
        this.settings = settings;
        this.shape = shape;
        int r = Math.floorDiv(blockRadius, 16);
        List<int[]> all = new ArrayList<>();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) all.add(new int[]{x, z});
        all.sort(Comparator.comparingInt(c -> Math.max(Math.abs(c[0]), Math.abs(c[1]))));
        queue.addAll(all);
        this.total = all.size();
        this.limit = Math.max(1, settings.startInFlight());
    }

    /**
     * Starts generating the square of chunks that covers {@code blockRadius} blocks around 0,0.
     *
     * @param plugin      the plugin asking
     * @param tasks       its scheduler; the bookkeeping runs on the global thread
     * @param world       the world to generate
     * @param blockRadius half the side of the square, in blocks
     * @param settings    how hard to push
     * @param shape       called with each generated chunk, on whichever thread loaded it, completing once it is
     *                    done with it; {@code null} for none. A failure is logged and counted, not fatal.
     * @return the running generation; its {@link #future()} completes when every chunk was handled
     */
    public static @NotNull Pregeneration start(@NotNull Plugin plugin, @NotNull TaskScheduler tasks, @NotNull World world,
                                               int blockRadius, @NotNull Settings settings,
                                               @Nullable Function<Chunk, CompletableFuture<Void>> shape) {
        Pregeneration generation = new Pregeneration(plugin, tasks, world, blockRadius, settings, shape);
        tasks.run(() -> {
            generation.timer = tasks.runTimer(20, 20, generation::adjust);
            generation.pump();
        });
        return generation;
    }

    /** Completes when every chunk was generated (or given up on after a minute without progress). */
    public @NotNull CompletableFuture<Void> future() {
        return result;
    }

    public int total() {
        return total;
    }

    public int done() {
        return done;
    }

    public int failed() {
        return failed;
    }

    /** The slowest tick seen while generating, in ms; 0 on Folia. */
    public double msptMax() {
        return msptMax;
    }

    /** The average tick while generating, in ms, or -1 when not measured (Folia). */
    public double msptAverage() {
        return msptSamples == 0 ? -1 : msptAvgSum / msptSamples;
    }

    /** {@code "1200/2401 chunks, 64 in flight"}. */
    public @NotNull String progress() {
        return done + "/" + total + " chunks, " + limit + " in flight";
    }

    private void pump() {
        while (inFlight < limit && shaping < MAX_SHAPING && !queue.isEmpty()) {
            int[] c = queue.poll();
            long key = ((long) c[0] << 32) | (c[1] & 0xFFFFFFFFL);
            inFlight++;
            open.add(key);
            request(c[0], c[1], key);
        }
    }

    private void request(int x, int z, long key) {
        world.getChunkAtAsync(x, z, true).whenComplete((chunk, error) -> tasks.execute(() -> {
            if (!open.remove(key)) return;
            inFlight--;
            if (error != null || chunk == null) {
                failed++;
                finished();
            } else if (shape == null) {
                finished();
            } else {
                shaping++;
                CompletableFuture<Void> shaped;
                try {
                    shaped = shape.apply(chunk);
                } catch (RuntimeException e) {
                    shaped = CompletableFuture.failedFuture(e);
                }
                shaped.whenComplete((ignored, shapeError) -> tasks.run(() -> {
                    if (shapeError != null) {
                        failed++;
                        plugin.getLogger().warning("[worlds] Shaping chunk " + chunk.getX() + "," + chunk.getZ() + " failed: " + shapeError);
                    }
                    shaping--;
                    finished();
                }));
            }
        }));
    }

    private void finished() {
        done++;
        if (done >= total && !result.isDone()) {
            if (timer != null) timer.cancel();
            if (failed > 0) plugin.getLogger().warning("[worlds] " + failed + " chunks failed in " + world.getName());
            result.complete(null);
        } else {
            pump();
        }
    }

    private void adjust() {
        if (done == lastDone) {
            // Safety net: a chunk future that never completes (seen only when tickets were dropped mid-generation).
            if (++stalledSeconds >= 60 && !result.isDone()) {
                plugin.getLogger().warning("[worlds] " + world.getName() + ": " + (total - done) + " chunks never came back "
                        + open.stream().map(k -> (int) (k >> 32) + "," + (int) (long) k).toList() + "; going on without them");
                failed += total - done;
                done = total - 1;
                open.clear();
                finished();
                return;
            }
        } else {
            lastDone = done;
            stalledSeconds = 0;
        }
        double[] mspt = recentTicks();
        if (mspt != null) {
            msptMax = Math.max(msptMax, mspt[1]);
            msptAvgSum += mspt[0];
            msptSamples++;
            if (mspt[1] > settings.msptHigh()) {
                limit = Math.max(settings.minInFlight(), limit / 2);
            } else if (mspt[0] < settings.msptLow()) {
                limit = Math.min(settings.maxInFlight(), limit + 4);
            }
        }
        pump();
    }

    /** Mean and max of the last 20 ticks in ms, or null where the server does not keep them (Folia). */
    private static double @Nullable [] recentTicks() {
        try {
            long[] times = Bukkit.getServer().getTickTimes();
            int current = Bukkit.getCurrentTick();
            double sum = 0;
            double max = 0;
            for (int k = 1; k <= 20; k++) {
                double ms = times[Math.floorMod(current - k, times.length)] / 1e6;
                sum += ms;
                max = Math.max(max, ms);
            }
            return new double[]{sum / 20, max};
        } catch (RuntimeException e) {
            return null;
        }
    }
}
