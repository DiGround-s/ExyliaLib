package net.exylia.lib.plot;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.database.wipe.Wipes;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.network.NetworkGroups;
import net.exylia.lib.plot.internal.PlotRow;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import net.exylia.lib.task.Tasks;
import net.exylia.lib.util.world.Worlds;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * A running plot world; made by {@link Plots#define}.
 *
 * <p>Thread-safe. Every plot of the world is one small row kept in memory (a few dozen bytes each,
 * so tens of thousands cost a few megabytes); the world's contents load only where somebody is.
 *
 * @since 1.748.0
 */
public final class PlotWorld {

    /** How far a plot's centre sits from its cell corner: the middle of a 512-block region file. */
    public static final int REGION_CENTRE = 256;

    private final Plots.Builder spec;
    private final Debug debug;
    private final TaskScheduler tasks;
    private final Repository<PlotRow> rows;
    private final Object lock = new Object();

    private final Map<Integer, Plot> plots = new HashMap<>();
    private final Map<UUID, Integer> byOwner = new HashMap<>();
    private final TreeSet<Integer> free = new TreeSet<>();
    private final Set<Integer> cleared = new HashSet<>();
    private int next;
    private int inFlight;

    private final Map<Integer, Set<UUID>> occupants = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> inside = new ConcurrentHashMap<>();
    private final Map<Integer, Long> emptySince = new ConcurrentHashMap<>();
    private final Set<Integer> active = ConcurrentHashMap.newKeySet();
    private final List<TaskHandle> timers = new ArrayList<>();
    private final Listener listener = new Presence();

    private volatile World world;
    private volatile double mspt;
    private volatile boolean running;

    PlotWorld(Plots.Builder spec) {
        this.spec = spec;
        this.debug = Debug.of(spec.plugin);
        this.tasks = Tasks.of(spec.plugin);
        String scope = spec.scope == null ? null : NetworkGroups.scope(spec.plugin, spec.scope);
        this.rows = Databases.of(spec.plugin).repository(PlotRow.class, scope);
    }

    // ------------------------------------------------------------------
    // Grid
    // ------------------------------------------------------------------

    /** The grid cell of a spiral index: 0 is (0, 0), then ring after ring around it. */
    public static int[] cell(int index) {
        if (index < 0) throw new IllegalArgumentException("negative plot index");
        if (index == 0) return new int[]{0, 0};
        int ring = (int) Math.ceil((Math.sqrt(index + 1.0) - 1) / 2);
        int side = 2 * ring;
        int maxIndex = (2 * ring + 1) * (2 * ring + 1) - 1;
        int offset = maxIndex - index;
        if (offset < side) return new int[]{ring - offset, -ring};
        offset -= side;
        if (offset < side) return new int[]{-ring, -ring + offset};
        offset -= side;
        if (offset < side) return new int[]{-ring + offset, ring};
        offset -= side;
        return new int[]{ring, ring - offset};
    }

    /** The spiral index of a grid cell; the inverse of {@link #cell(int)}. */
    public static int index(int cellX, int cellZ) {
        int ring = Math.max(Math.abs(cellX), Math.abs(cellZ));
        if (ring == 0) return 0;
        int side = 2 * ring;
        int maxIndex = (2 * ring + 1) * (2 * ring + 1) - 1;
        if (cellZ == -ring && cellX > -ring) return maxIndex - (ring - cellX);
        if (cellX == -ring && cellZ < ring) return maxIndex - side - (cellZ + ring);
        if (cellZ == ring && cellX < ring) return maxIndex - 2 * side - (cellX + ring);
        return maxIndex - 3 * side - (ring - cellZ);
    }

    /** The grid column a block x is in. */
    public int cellX(int blockX) {
        return Math.floorDiv(blockX - REGION_CENTRE + spec.pitch / 2, spec.pitch);
    }

    /** The grid row a block z is in. */
    public int cellZ(int blockZ) {
        return Math.floorDiv(blockZ - REGION_CENTRE + spec.pitch / 2, spec.pitch);
    }

    public int pitch() {
        return spec.pitch;
    }

    public @NotNull String id() {
        return spec.id;
    }

    /** The world; {@code null} only before {@link Plots.Builder#start()} completes. */
    public World world() {
        return world;
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    /** An owner's plot. */
    public @NotNull Optional<Plot> plot(@NotNull UUID owner) {
        synchronized (lock) {
            Integer index = byOwner.get(owner);
            return index == null ? Optional.empty() : Optional.ofNullable(plots.get(index));
        }
    }

    /** The plot with a spiral index, if it was ever prepared. */
    public @NotNull Optional<Plot> byIndex(int index) {
        synchronized (lock) {
            return Optional.ofNullable(plots.get(index));
        }
    }

    /** The plot a location is in, if it is in this world and on a plot that exists. */
    public @NotNull Optional<Plot> plotAt(@NotNull Location location) {
        World here = world;
        if (here == null || location.getWorld() == null || !location.getWorld().getUID().equals(here.getUID())) {
            return Optional.empty();
        }
        return byIndex(index(cellX(location.getBlockX()), cellZ(location.getBlockZ())));
    }

    /** Whether a plot was archived and has to be built again before its owner uses it. */
    public boolean needsRebuild(@NotNull Plot plot) {
        return byIndex(plot.index()).map(found -> found.state() == PlotState.ARCHIVED).orElse(false);
    }

    /** Who is inside a plot now. */
    public @NotNull Set<UUID> occupants(@NotNull Plot plot) {
        Set<UUID> here = occupants.get(plot.index());
        return here == null ? Set.of() : Set.copyOf(here);
    }

    /** Whether a plot is active: somebody is inside, or left less than {@code dormantAfter} ago. */
    public boolean isActive(@NotNull Plot plot) {
        return active.contains(plot.index());
    }

    /** Every owned plot, as of now. */
    public @NotNull List<Plot> owned() {
        synchronized (lock) {
            return plots.values().stream().filter(plot -> plot.owner() != null).toList();
        }
    }

    /** How many plots wait in the pool. */
    public int poolCount() {
        synchronized (lock) {
            return (int) plots.values().stream().filter(plot -> plot.state() == PlotState.POOL).count();
        }
    }

    /** Counts per state, for an admin screen. */
    public @NotNull Map<PlotState, Integer> counts() {
        Map<PlotState, Integer> counts = new HashMap<>();
        synchronized (lock) {
            for (Plot plot : plots.values()) counts.merge(plot.state(), 1, Integer::sum);
        }
        return counts;
    }

    /** Plots active now. */
    public int activeCount() {
        return active.size();
    }

    // ------------------------------------------------------------------
    // Ownership
    // ------------------------------------------------------------------

    /**
     * The owner's plot: theirs if they have one (archived included, see {@link #needsRebuild}),
     * else one from the pool, else a new one prepared on the spot.
     */
    public @NotNull CompletableFuture<Plot> claim(@NotNull UUID owner) {
        Plot taken;
        Plot fresh = null;
        synchronized (lock) {
            Integer mine = byOwner.get(owner);
            if (mine != null) return CompletableFuture.completedFuture(plots.get(mine));
            taken = plots.values().stream()
                    .filter(plot -> plot.state() == PlotState.POOL)
                    .min((a, b) -> Integer.compare(a.index(), b.index()))
                    .orElse(null);
            long now = System.currentTimeMillis();
            if (taken != null) {
                taken = put(taken.with(owner, PlotState.OWNED, now));
            } else {
                fresh = put(allocate().with(owner, PlotState.PREPARING, now));
            }
        }
        if (taken != null) return CompletableFuture.completedFuture(taken);
        Plot preparing = fresh;
        return prepare(preparing).thenApply(ignored -> {
            synchronized (lock) {
                Plot now = plots.get(preparing.index());
                if (now != null && now.state() == PlotState.PREPARING && owner.equals(now.owner())) {
                    return put(now.with(owner, PlotState.OWNED, now.lastActive()));
                }
                return now;
            }
        });
    }

    /** Records that the owner is around, which keeps their plot from being archived. */
    public void touch(@NotNull UUID owner) {
        synchronized (lock) {
            Integer index = byOwner.get(owner);
            if (index == null) return;
            Plot plot = plots.get(index);
            put(plot.with(owner, plot.state(), System.currentTimeMillis()));
        }
    }

    /** Marks an archived plot as built again; call when the rebuild is done. */
    public void markBuilt(@NotNull Plot plot) {
        synchronized (lock) {
            Plot now = plots.get(plot.index());
            if (now != null && now.state() == PlotState.ARCHIVED) put(now.with(now.owner(), PlotState.OWNED, System.currentTimeMillis()));
        }
    }

    /** Archives an owner's plot now, whatever their last visit. */
    public void archive(@NotNull UUID owner) {
        synchronized (lock) {
            Integer index = byOwner.get(owner);
            if (index == null) return;
            Plot plot = plots.get(index);
            if (plot.state() != PlotState.OWNED) return;
            cleared.remove(index);
            put(plot.with(owner, PlotState.ARCHIVED, plot.lastActive()));
        }
    }

    /**
     * Takes an owner's plot away: its index goes back to be prepared again for somebody else.
     *
     * @return whether they had one
     */
    public boolean release(@NotNull UUID owner) {
        Plot released;
        synchronized (lock) {
            Integer index = byOwner.get(owner);
            if (index == null) return false;
            released = plots.get(index);
            cleared.remove(index);
            put(released.with(null, PlotState.FREE, 0));
            free.add(index);
        }
        try {
            spec.onReleased.accept(released);
        } catch (RuntimeException failure) {
            debug.error("A plot release hook failed", failure);
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /** A plot with no owner at the lowest free index, or the next one on the spiral. */
    private Plot allocate() {
        Integer index = free.pollFirst();
        int chosen = index != null ? index : next++;
        int[] cell = cell(chosen);
        return new Plot(this, chosen, cell[0], cell[1], null, PlotState.FREE, 0);
    }

    /** Replaces a plot in memory and writes it; call holding the lock. */
    private Plot put(Plot plot) {
        Plot before = plots.put(plot.index(), plot);
        if (before != null && before.owner() != null && !before.owner().equals(plot.owner())) byOwner.remove(before.owner());
        if (plot.owner() != null) byOwner.put(plot.owner(), plot.index());
        if (plot.state() != PlotState.FREE) free.remove(plot.index());
        next = Math.max(next, plot.index() + 1);
        rows.save(new PlotRow(PlotRow.id(spec.id, plot.index()), spec.id, plot.index(), plot.owner(),
                plot.state().name(), plot.lastActive(), cleared.contains(plot.index())));
        return plot;
    }

    private CompletableFuture<Void> prepare(Plot plot) {
        PlotPreparer preparer = spec.preparer;
        if (preparer == null) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> done = new CompletableFuture<>();
        tasks.runAsync(() -> {
            try {
                preparer.prepare(plot).whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        debug.error("Plot " + plot.index() + " of " + spec.id + " could not be prepared", failure);
                        synchronized (lock) {
                            Plot now = plots.get(plot.index());
                            if (now != null && now.state() == PlotState.PREPARING && now.owner() == null) {
                                put(now.with(null, PlotState.FREE, 0));
                                free.add(plot.index());
                            }
                        }
                        done.completeExceptionally(failure);
                    } else {
                        done.complete(null);
                    }
                });
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        return done;
    }

    /** Prepares a pool plot when the pool is short and the server has time. */
    private void topUpPool() {
        if (!running || spec.preparer == null || mspt > spec.poolMspt) return;
        Plot plot;
        synchronized (lock) {
            if (inFlight >= spec.preparing) return;
            long waiting = plots.values().stream().filter(p -> p.state() == PlotState.POOL
                    || (p.state() == PlotState.PREPARING && p.owner() == null)).count();
            if (waiting >= spec.poolSize) return;
            plot = put(allocate().with(null, PlotState.PREPARING, 0));
            inFlight++;
        }
        prepare(plot).whenComplete((ignored, failure) -> {
            synchronized (lock) {
                inFlight--;
                if (failure != null) return;
                Plot now = plots.get(plot.index());
                if (now != null && now.state() == PlotState.PREPARING && now.owner() == null) {
                    put(now.with(null, PlotState.POOL, 0));
                }
            }
        });
    }

    /** Archives owners away longer than {@code archiveAfter}. */
    private void archiveIdle() {
        if (spec.archiveAfter.isZero() || spec.archiveAfter.isNegative()) return;
        long cutoff = System.currentTimeMillis() - spec.archiveAfter.toMillis();
        List<UUID> idle = new ArrayList<>();
        synchronized (lock) {
            for (Plot plot : plots.values()) {
                if (plot.state() == PlotState.OWNED && plot.owner() != null && plot.lastActive() > 0
                        && plot.lastActive() < cutoff && !active.contains(plot.index())) {
                    idle.add(plot.owner());
                }
            }
        }
        for (UUID owner : idle) {
            if (Bukkit.getPlayer(owner) == null) archive(owner);
        }
    }

    // ------------------------------------------------------------------
    // Presence
    // ------------------------------------------------------------------

    /** Marks a plot active ahead of somebody arriving, so it is ready before they land. */
    public void activate(@NotNull Plot plot) {
        emptySince.put(plot.index(), System.currentTimeMillis());
        if (active.add(plot.index())) fire(plot, spec.onActive);
    }

    private void moved(Player player, @Nullable Location to) {
        UUID id = player.getUniqueId();
        Integer now = null;
        if (to != null) now = plotAt(to).map(Plot::index).orElse(null);
        Integer before = now == null ? inside.remove(id) : inside.put(id, now);
        if (now != null && now.equals(before)) return;
        if (before != null) {
            Set<UUID> was = occupants.get(before);
            if (was != null) {
                was.remove(id);
                if (was.isEmpty()) emptySince.put(before, System.currentTimeMillis());
            }
        }
        if (now != null) {
            occupants.computeIfAbsent(now, ignored -> ConcurrentHashMap.newKeySet()).add(id);
            emptySince.remove(now);
            if (active.add(now)) byIndex(now).ifPresent(plot -> fire(plot, spec.onActive));
        }
    }

    private void checkDormant() {
        long cutoff = System.currentTimeMillis() - spec.dormantAfter.toMillis();
        for (Integer index : List.copyOf(active)) {
            Set<UUID> here = occupants.get(index);
            if (here != null && !here.isEmpty()) continue;
            Long since = emptySince.get(index);
            if (since != null && since > cutoff) continue;
            if (!active.remove(index)) continue;
            emptySince.remove(index);
            occupants.remove(index);
            byIndex(index).ifPresent(plot -> fire(plot, spec.onDormant));
        }
    }

    private void fire(Plot plot, Consumer<Plot> hook) {
        World here = world;
        if (here == null) return;
        tasks.runAtLocation(plot.center(64), () -> {
            try {
                hook.accept(plot);
            } catch (RuntimeException failure) {
                debug.error("A plot hook of " + spec.id + " failed on plot " + plot.index(), failure);
            }
        });
    }

    private final class Presence implements Listener {

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onMove(PlayerMoveEvent event) {
            Location to = event.getTo();
            Location from = event.getFrom();
            if ((from.getBlockX() >> 4) == (to.getBlockX() >> 4) && (from.getBlockZ() >> 4) == (to.getBlockZ() >> 4)
                    && from.getWorld() == to.getWorld()) {
                return;
            }
            moved(event.getPlayer(), to);
        }

        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void onTeleport(PlayerTeleportEvent event) {
            moved(event.getPlayer(), event.getTo());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onWorld(PlayerChangedWorldEvent event) {
            moved(event.getPlayer(), event.getPlayer().getLocation());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onJoin(PlayerJoinEvent event) {
            touch(event.getPlayer().getUniqueId());
            moved(event.getPlayer(), event.getPlayer().getLocation());
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onQuit(PlayerQuitEvent event) {
            touch(event.getPlayer().getUniqueId());
            moved(event.getPlayer(), null);
        }

        @EventHandler
        public void onDisable(PluginDisableEvent event) {
            if (event.getPlugin() == spec.plugin) stop();
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    CompletableFuture<PlotWorld> start() {
        return rows.where("plots", spec.id).find().thenCompose(found -> {
            List<int[]> toClear = new ArrayList<>();
            synchronized (lock) {
                for (PlotRow row : found) {
                    PlotState state = parse(row.state());
                    // Preparation did not survive the restart: the index is prepared again.
                    if (state == PlotState.PREPARING) state = row.owner() == null ? PlotState.FREE : PlotState.ARCHIVED;
                    int[] cell = cell(row.index());
                    plots.put(row.index(), new Plot(this, row.index(), cell[0], cell[1], row.owner(), state, row.lastActive()));
                    if (row.owner() != null) byOwner.put(row.owner(), row.index());
                    if (state == PlotState.FREE) free.add(row.index());
                    if (row.cleared()) cleared.add(row.index());
                    else if (state == PlotState.FREE || state == PlotState.ARCHIVED) toClear.add(cell);
                    next = Math.max(next, row.index() + 1);
                }
                // Indexes below the highest with no row lost it to a wipe: free again.
                for (int index = 0; index < next; index++) {
                    if (!plots.containsKey(index)) free.add(index);
                }
            }
            if (Bukkit.getWorld(spec.world) == null && !toClear.isEmpty()) clearFiles(toClear);
            return Worlds.persistentVoid(spec.plugin, Key.key(spec.plugin.getName().toLowerCase(Locale.ROOT), spec.id), spec.world);
        }).thenCompose(loaded -> {
            if (loaded == null) return CompletableFuture.failedFuture(new IllegalStateException("the world " + spec.world + " could not be loaded"));
            CompletableFuture<PlotWorld> ready = new CompletableFuture<>();
            tasks.run(() -> {
                try {
                    world = loaded;
                    configure(loaded);
                    begin();
                    ready.complete(this);
                } catch (Throwable failure) {
                    ready.completeExceptionally(failure);
                }
            });
            return ready;
        });
    }

    private void clearFiles(List<int[]> cells) {
        Path folder = Bukkit.getWorldContainer().toPath().resolve(spec.world);
        int deleted = 0;
        for (int[] cell : cells) {
            int regionX = Math.floorDiv(cell[0] * spec.pitch + REGION_CENTRE, 512);
            int regionZ = Math.floorDiv(cell[1] * spec.pitch + REGION_CENTRE, 512);
            String file = "r." + regionX + "." + regionZ + ".mca";
            for (String kind : new String[]{"region", "entities", "poi"}) {
                try {
                    if (Files.deleteIfExists(folder.resolve(kind).resolve(file))) deleted++;
                } catch (IOException failure) {
                    debug.warn("Could not delete " + kind + "/" + file + " of " + spec.world + ": " + failure.getMessage());
                }
            }
        }
        synchronized (lock) {
            for (int[] cell : cells) {
                int index = index(cell[0], cell[1]);
                cleared.add(index);
                Plot plot = plots.get(index);
                if (plot != null) put(plot);
            }
        }
        if (deleted > 0) debug.log("Dropped " + deleted + " region file(s) of archived or released plots in " + spec.world);
    }

    private void configure(World loaded) {
        try {
            loaded.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            loaded.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
            loaded.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
            loaded.setGameRule(GameRule.DO_FIRE_TICK, false);
            loaded.setGameRule(GameRule.MOB_GRIEFING, false);
            loaded.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
            loaded.setGameRule(GameRule.DO_INSOMNIA, false);
            net.exylia.lib.util.world.Worlds.noSpawnChunks(loaded);
            loaded.setTime(6000);
            loaded.setDifficulty(Difficulty.PEACEFUL);
            loaded.setSpawnLocation(new Location(loaded, REGION_CENTRE, 100, REGION_CENTRE));
        } catch (RuntimeException | LinkageError unsupported) {
            debug.warn("Some rules of " + spec.world + " could not be set: " + unsupported.getMessage());
        }
        try {
            loaded.setViewDistance(spec.viewDistance);
            loaded.setSimulationDistance(spec.simulationDistance);
        } catch (RuntimeException | LinkageError unsupported) {
            // Folia keeps distances server-wide.
        }
    }

    private void begin() {
        running = true;
        Bukkit.getPluginManager().registerEvents(listener, spec.plugin);
        Wipes.of(spec.plugin).onPlayerReset(this::release);
        timers.add(tasks.runTimer(20, 20, () -> {
            try {
                mspt = Bukkit.getAverageTickTime();
            } catch (RuntimeException unsupported) {
                mspt = 0;
            }
            checkDormant();
        }));
        timers.add(tasks.runAsyncTimer(40, 40, this::topUpPool));
        timers.add(tasks.runAsyncTimer(20 * 60, 20 * 60 * 10, this::archiveIdle));
        for (Player online : Bukkit.getOnlinePlayers()) {
            tasks.runAtEntity(online, () -> moved(online, online.getLocation()));
        }
    }

    /** Stops the timers and the presence listener; plots and rows stay as they are. */
    public void stop() {
        running = false;
        timers.forEach(TaskHandle::cancel);
        timers.clear();
        HandlerList.unregisterAll(listener);
    }

    private static PlotState parse(String state) {
        try {
            return PlotState.valueOf(state);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            return PlotState.FREE;
        }
    }

    /** For tests: every plot in memory. */
    @NotNull Collection<Plot> all() {
        synchronized (lock) {
            return List.copyOf(plots.values());
        }
    }
}
