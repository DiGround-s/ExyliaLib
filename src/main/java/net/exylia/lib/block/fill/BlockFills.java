package net.exylia.lib.block.fill;

import net.exylia.lib.internal.PerPlugin;
import net.exylia.lib.schematic.BlockSource;
import net.exylia.lib.schematic.internal.TickBudget;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Writing many blocks without a stall: a mine refill, a collar around a mine, a floor.
 *
 * <pre>{@code
 * BlockFills fills = BlockFills.of(plugin);
 * FillBox box = FillBox.of(x1, y1, z1, x2, y2, z2);
 * fills.box(world, box).source(composition.roll(seed)).only(mined).start()
 *      .thenAccept(result -> debug.info("refilled " + result.written()));
 * }</pre>
 *
 * <p>The blocks are worked out off the server threads, grouped by chunk, and each chunk is written
 * on the thread that owns it (its region thread on Folia), without physics, under a budget of
 * {@value TickBudget#BUDGET_NANOS} nanoseconds every fifty milliseconds per thread, shared by
 * every fill running on that thread. On Folia mines in different regions fill in parallel. An
 * unloaded chunk is loaded asynchronously and held by a plugin ticket while it is written.
 *
 * <p>{@link FillJob#only(BitSet)} restricts a fill to some positions of the box, numbered as
 * {@link FillBox#index} numbers them: a mine refilled after 200 blocks were mined writes 200.
 *
 * @since 1.748.0
 */
public final class BlockFills {

    private static final PerPlugin<BlockFills> BY_PLUGIN = new PerPlugin<>(BlockFills::new);
    private static final Map<Thread, TickBudget> BUDGETS = new ConcurrentHashMap<>();
    private static final int BATCH = 64;

    private final Plugin plugin;
    private final TaskScheduler tasks;

    private BlockFills(Plugin plugin) {
        this.plugin = plugin;
        this.tasks = Tasks.of(plugin);
    }

    /** The fills of one plugin: its scheduler runs them and its chunk tickets hold their chunks. */
    public static @NotNull BlockFills of(@NotNull Plugin plugin) {
        return BY_PLUGIN.get(plugin);
    }

    /** Forgets a disabled plugin's instance. Called by the library. */
    public static void release(@NotNull Plugin plugin) {
        BY_PLUGIN.release(plugin);
    }

    /** A fill of a box of a world; nothing is written until {@link FillJob#start()}. */
    public @NotNull FillJob box(@NotNull World world, @NotNull FillBox box) {
        return new FillJob(world, box);
    }

    /** A fill being described. */
    public final class FillJob {

        private final World world;
        private final FillBox box;
        private @Nullable BlockSource source;
        private @Nullable BitSet only;

        private FillJob(World world, FillBox box) {
            this.world = world;
            this.box = box;
        }

        /** What goes where; {@code null} answers leave a position alone. */
        public @NotNull FillJob source(@NotNull BlockSource source) {
            this.source = source;
            return this;
        }

        /** One block everywhere in the box. */
        public @NotNull FillJob block(@NotNull BlockData block) {
            this.source = (x, y, z) -> block;
            return this;
        }

        /**
         * Only these positions of the box, numbered by {@link FillBox#index}; the set is copied
         * when the fill starts, so the caller may clear it right after.
         */
        public @NotNull FillJob only(@Nullable BitSet positions) {
            this.only = positions;
            return this;
        }

        /**
         * Works the blocks out off the server threads and writes them chunk by chunk.
         *
         * @return completes when every block is written, exceptionally when a chunk failed
         */
        public @NotNull CompletableFuture<FillResult> start() {
            BlockSource what = source;
            if (what == null) throw new IllegalStateException("a fill needs a source");
            BitSet positions = only == null ? null : (BitSet) only.clone();
            long started = System.nanoTime();
            CompletableFuture<FillResult> result = new CompletableFuture<>();
            tasks.runAsync(() -> {
                try {
                    Map<Long, ChunkWork> chunks = plan(what, positions);
                    if (chunks.isEmpty()) {
                        result.complete(new FillResult(0, 0, System.nanoTime() - started));
                        return;
                    }
                    AtomicInteger left = new AtomicInteger(chunks.size());
                    int[] written = new int[1];
                    for (ChunkWork work : chunks.values()) {
                        work.done.whenComplete((count, failure) -> {
                            if (failure != null) {
                                result.completeExceptionally(failure);
                                return;
                            }
                            synchronized (written) {
                                written[0] += count;
                            }
                            if (left.decrementAndGet() == 0) {
                                result.complete(new FillResult(written[0], chunks.size(), System.nanoTime() - started));
                            }
                        });
                        work.begin();
                    }
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        }

        private Map<Long, ChunkWork> plan(BlockSource what, @Nullable BitSet positions) {
            Map<Long, ChunkWork> chunks = new HashMap<>();
            Map<BlockData, Integer> ids = new IdentityHashMap<>();
            List<BlockData> palette = new ArrayList<>();
            int minY = world.getMinHeight();
            if (positions != null) {
                for (int i = positions.nextSetBit(0); i >= 0; i = positions.nextSetBit(i + 1)) {
                    if (i >= box.volume()) break;
                    add(chunks, ids, palette, what, box.x(i), box.y(i), box.z(i), minY);
                }
            } else {
                for (int y = box.minY(); y <= box.maxY(); y++) {
                    for (int z = box.minZ(); z <= box.maxZ(); z++) {
                        for (int x = box.minX(); x <= box.maxX(); x++) {
                            add(chunks, ids, palette, what, x, y, z, minY);
                        }
                    }
                }
            }
            BlockData[] shared = palette.toArray(BlockData[]::new);
            for (ChunkWork work : chunks.values()) work.palette = shared;
            return chunks;
        }

        private void add(Map<Long, ChunkWork> chunks, Map<BlockData, Integer> ids, List<BlockData> palette,
                         BlockSource what, int x, int y, int z, int minY) {
            BlockData data = what.at(x, y, z);
            if (data == null) return;
            Integer id = ids.get(data);
            if (id == null) {
                id = palette.size();
                ids.put(data, id);
                palette.add(data);
            }
            int chunkX = x >> 4;
            int chunkZ = z >> 4;
            long key = ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
            chunks.computeIfAbsent(key, ignored -> new ChunkWork(world, chunkX, chunkZ))
                    .add((x & 15) | ((z & 15) << 4) | ((y - minY) << 8), id);
        }
    }

    /** The writes that land in one chunk. */
    private final class ChunkWork {

        private final World world;
        private final int chunkX;
        private final int chunkZ;
        private final Location at;
        private final CompletableFuture<Integer> done = new CompletableFuture<>();
        private BlockData[] palette;
        private int[] entries = new int[64];
        private int size;
        private int next;
        private Chunk chunk;

        private ChunkWork(World world, int chunkX, int chunkZ) {
            this.world = world;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.at = new Location(world, (chunkX << 4) + 8, 64, (chunkZ << 4) + 8);
        }

        private void add(int packed, int paletteId) {
            if (size + 2 > entries.length) entries = Arrays.copyOf(entries, entries.length * 2);
            entries[size++] = packed;
            entries[size++] = paletteId;
        }

        private void begin() {
            tasks.runAtLocation(at, this::load);
        }

        private void load() {
            try {
                if (world.isChunkLoaded(chunkX, chunkZ)) {
                    hold(world.getChunkAt(chunkX, chunkZ));
                    return;
                }
                CompletableFuture<Chunk> loading;
                try {
                    loading = world.getChunkAtAsync(chunkX, chunkZ);
                } catch (LinkageError | UnsupportedOperationException noAsyncApi) {
                    hold(world.getChunkAt(chunkX, chunkZ));
                    return;
                }
                loading.whenComplete((loaded, failure) -> {
                    if (failure != null || loaded == null) {
                        done.completeExceptionally(failure != null ? failure
                                : new IllegalStateException("chunk " + chunkX + "," + chunkZ + " did not load"));
                        return;
                    }
                    tasks.runAtLocation(at, () -> hold(loaded));
                });
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        }

        private void hold(Chunk loaded) {
            chunk = loaded;
            loaded.addPluginChunkTicket(plugin);
            write();
        }

        private void write() {
            try {
                int count = size / 2;
                next = budget().run(next, count, BATCH, this::writeOne);
                if (next < count) {
                    tasks.runAtLocationLater(at, 1, this::write);
                    return;
                }
                release();
                done.complete(count);
            } catch (Throwable failure) {
                release();
                done.completeExceptionally(failure);
            }
        }

        private void writeOne(int entry) {
            int packed = entries[entry * 2];
            chunk.getBlock(packed & 15, (packed >>> 8) + world.getMinHeight(), (packed >>> 4) & 15)
                    .setBlockData(palette[entries[entry * 2 + 1]], false);
        }

        private void release() {
            Chunk held = chunk;
            chunk = null;
            entries = null;
            if (held != null) held.removePluginChunkTicket(plugin);
        }
    }

    private static TickBudget budget() {
        return BUDGETS.computeIfAbsent(Thread.currentThread(), ignored -> new TickBudget(System::nanoTime));
    }
}
