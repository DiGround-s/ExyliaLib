package net.exylia.lib.task.internal;

import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.TaskScheduler;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Shared behaviour for every platform implementation: task tracking, tick
 * normalisation, exception isolation, and the convenience overloads that are
 * defined purely in terms of the primitive ones.
 *
 * <p>Subclasses only implement the small set of methods that genuinely differ
 * between Bukkit and Folia.
 */
public abstract class AbstractTaskScheduler implements TaskScheduler {

    /** Ticks per second, used to convert tick delays for the async scheduler. */
    protected static final long TICKS_PER_SECOND = 20L;

    /** Milliseconds in one tick. */
    protected static final long MILLIS_PER_TICK = 1000L / TICKS_PER_SECOND;

    /** The plugin that owns every task scheduled here. */
    protected final Plugin plugin;

    /**
     * Live tasks, kept so they can all be cancelled on disable.
     *
     * <p>Backed by a {@link WeakHashMap} so a handle the consumer dropped and
     * that finished without notifying us can still be collected, and wrapped in
     * a synchronized view because tasks are scheduled and completed from many
     * threads at once.
     */
    private final Set<TrackedHandle> tracked =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    protected AbstractTaskScheduler(Plugin plugin) {
        this.plugin = plugin;
    }

    /** The plugin load this scheduler belongs to. */
    public final @NotNull Plugin owner() {
        return plugin;
    }

    // ------------------------------------------------------------------
    // Helpers for subclasses
    // ------------------------------------------------------------------

    /**
     * Raises a delay or period to the minimum the platform accepts.
     *
     * <p>Folia throws on non-positive delays, and Bukkit silently treats them as
     * "next tick". Normalising here makes both behave the same.
     *
     * @param ticks the requested tick count
     * @return {@code ticks}, or {@code 1} if it was lower
     */
    protected static long normalizeTicks(long ticks) {
        return Math.max(1L, ticks);
    }

    /** Converts ticks to milliseconds for the async scheduler. */
    protected static long ticksToMillis(long ticks) {
        return normalizeTicks(ticks) * MILLIS_PER_TICK;
    }

    /**
     * Creates and registers a handle.
     *
     * @param repeating whether the task backing it repeats
     * @return a fresh tracked handle
     */
    protected final TrackedHandle newHandle(boolean repeating) {
        TrackedHandle handle = new TrackedHandle(tracked, repeating);
        tracked.add(handle);
        return handle;
    }

    /**
     * Attaches the platform task to a handle. See {@link TrackedHandle#bind}.
     *
     * @param handle    the handle returned to the caller
     * @param canceller cancels the platform task
     */
    protected final void bind(TrackedHandle handle, Runnable canceller) {
        handle.bind(canceller);
    }

    /**
     * Wraps a one-shot task so that it stops being tracked once it has run and
     * so that a thrown exception is logged instead of escaping into the
     * scheduler.
     *
     * @param handle the handle for this task
     * @param task   the user supplied work
     * @return the runnable to hand to the platform
     */
    protected final Runnable once(TrackedHandle handle, Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (Throwable throwable) {
                report(throwable);
            } finally {
                handle.complete();
            }
        };
    }

    /** How long a timer that keeps throwing stays quiet after reporting. */
    static final long REPEAT_REPORT_INTERVAL_MS = 60_000L;

    /**
     * Wraps a repeating task so that a thrown exception is logged and the timer
     * keeps running.
     *
     * <p>One failed run (a database failover, a closed repository, a bug hit
     * by one player) must not end a flush or heartbeat timer for the rest of
     * the uptime. A timer that throws on every run is reported at most once a
     * minute, with how many failures were left out in between.
     *
     * @param handle the handle for this task
     * @param task   the user supplied work
     * @return the runnable to hand to the platform
     */
    protected final Runnable repeating(TrackedHandle handle, Runnable task) {
        return new Runnable() {
            private long lastReport = Long.MIN_VALUE;
            private int suppressed;

            @Override
            public void run() {
                try {
                    task.run();
                } catch (Throwable throwable) {
                    long now = System.currentTimeMillis();
                    // A timer never runs on two threads at once, so no lock is needed.
                    if (lastReport != Long.MIN_VALUE && now - lastReport < REPEAT_REPORT_INTERVAL_MS) {
                        suppressed++;
                        return;
                    }
                    if (suppressed > 0) {
                        plugin.getLogger().warning("A repeating task from " + plugin.getName()
                                + " failed " + suppressed + " more time(s) since the last report");
                        suppressed = 0;
                    }
                    lastReport = now;
                    report(throwable);
                }
            }
        };
    }

    /**
     * What a stopped plugin gets instead of an exception, for one-shot work.
     *
     * <p>A plugin's scheduler refuses work from the moment the plugin is
     * disabled, and refuses it by throwing. That is the wrong answer for the
     * only situation where it happens in practice: shutdown, where a plugin is
     * flushing player data, releasing its regions or sending everybody home.
     * The work was asked for, the server is still standing, and the caller has
     * no other thread to put it on, so it runs here and now on the thread that
     * asked.
     *
     * @param task the work
     * @return a finished handle, or {@code null} while the plugin is enabled
     *         and the caller should schedule the normal way
     */
    protected final @Nullable TaskHandle runIfStopped(@NotNull Runnable task) {
        if (plugin.isEnabled()) {
            return null;
        }
        TrackedHandle handle = newHandle(false);
        once(handle, task).run();
        return handle;
    }

    /**
     * What a stopped plugin gets instead of an exception, for repeating work.
     *
     * <p>A timer cannot be honoured inline the way a one-shot can: there is no
     * later left for it to run in. It is dropped, and the caller is handed a
     * handle that already reports itself cancelled rather than an exception
     * thrown out of a shutdown path.
     *
     * @return a cancelled handle, or {@code null} while the plugin is enabled
     */
    protected final @Nullable TaskHandle dropIfStopped() {
        if (plugin.isEnabled()) {
            return null;
        }
        TrackedHandle handle = newHandle(true);
        handle.cancel();
        return handle;
    }

    private void report(Throwable throwable) {
        if (net.exylia.lib.database.internal.Outages.is(throwable)) {
            // Not the task's bug: a line for the operator, said once per outage.
            net.exylia.lib.debug.Debug.of(plugin).error("A task could not reach the database", throwable);
            return;
        }
        plugin.getLogger().log(Level.SEVERE,
                "Task from " + plugin.getName() + " threw an exception", throwable);
        // Caught here, so Paper never sees it: this is its only count.
        net.exylia.lib.metrics.internal.MetricsRuntime.error(plugin, "runtime", throwable);
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Override
    public final void cancelAll() {
        TrackedHandle[] snapshot;
        synchronized (tracked) {
            snapshot = tracked.toArray(new TrackedHandle[0]);
            tracked.clear();
        }
        for (TrackedHandle handle : snapshot) {
            try {
                handle.cancelSilently();
            } catch (Throwable failure) {
                plugin.getLogger().log(Level.WARNING, "A task of " + plugin.getName() + " could not be cancelled", failure);
            }
        }
    }

    @Override
    public final int activeTasks() {
        return tracked.size();
    }

    // ------------------------------------------------------------------
    // Overloads shared by every platform
    // ------------------------------------------------------------------

    @Override
    public final @NotNull TaskHandle runTimer(long delayTicks, long periodTicks, @NotNull Consumer<TaskHandle> task) {
        return selfCancelling(handle -> runTimer(delayTicks, periodTicks, handle), task);
    }

    @Override
    public final @NotNull TaskHandle runAsyncTimer(long delayTicks, long periodTicks, @NotNull Consumer<TaskHandle> task) {
        return selfCancelling(handle -> runAsyncTimer(delayTicks, periodTicks, handle), task);
    }

    /**
     * Whether an entity task should still run for {@code entity}.
     *
     * <p>Mirrors Folia's entity scheduler: a player keeps its tasks until it
     * disconnects, through death and respawn, while any other entity loses
     * them once it is no longer valid. {@link Entity#isValid()} alone is false
     * for a dead player and would silently end every per-player timer.
     *
     * @param entity the entity the task acts on
     * @return {@code true} if the task should run
     */
    protected static boolean exists(@NotNull Entity entity) {
        return entity instanceof Player player ? player.isOnline() : entity.isValid();
    }

    @Override
    public final @NotNull TaskHandle runAtEntityTimer(@NotNull Entity entity, long delayTicks, long periodTicks,
                                                      @NotNull Consumer<TaskHandle> task) {
        return selfCancelling(handle -> runAtEntityTimer(entity, delayTicks, periodTicks, handle), task);
    }

    @Override
    public final @NotNull TaskHandle runAtLocationTimer(@NotNull Location location, long delayTicks, long periodTicks,
                                                        @NotNull Consumer<TaskHandle> task) {
        return selfCancelling(handle -> runAtLocationTimer(location, delayTicks, periodTicks, handle), task);
    }

    @Override
    public final @NotNull TaskHandle runAtEntity(@NotNull Entity entity, @NotNull Runnable task) {
        return runAtEntity(entity, task, null);
    }

    /**
     * Builds a timer whose body can cancel the timer itself.
     *
     * <p>The body needs the handle, but the handle only exists once the timer is
     * scheduled, and the very first run can happen before {@code schedule}
     * returns. The body is therefore handed a stand-in that forwards to the real
     * handle as soon as there is one, and remembers a cancel that arrived before
     * it. Waiting for the handle instead would put a synchronizer acquire on
     * every tick of every timer, forever, to cover a race that can only happen
     * on the first one.
     */
    private TaskHandle selfCancelling(java.util.function.Function<Runnable, TaskHandle> schedule,
                                      Consumer<TaskHandle> task) {
        Deferred deferred = new Deferred();
        TaskHandle handle = schedule.apply(() -> task.accept(deferred));
        deferred.bind(handle);
        return handle;
    }

    /**
     * The handle a self-cancelling body sees.
     *
     * <p>Every call forwards to the scheduled handle. Before that handle exists
     * — only ever during the first run — a cancel is recorded and applied the
     * moment it does.
     */
    private static final class Deferred implements TaskHandle {

        private volatile TaskHandle target;
        private volatile boolean cancelledEarly;

        void bind(TaskHandle handle) {
            target = handle;
            if (cancelledEarly) {
                handle.cancel();
            }
        }

        @Override
        public void cancel() {
            TaskHandle bound = target;
            if (bound != null) {
                bound.cancel();
            } else {
                cancelledEarly = true;
            }
        }

        @Override
        public boolean isCancelled() {
            TaskHandle bound = target;
            return bound != null ? bound.isCancelled() : cancelledEarly;
        }

        @Override
        public boolean isRepeating() {
            TaskHandle bound = target;
            return bound == null || bound.isRepeating();
        }
    }
}
