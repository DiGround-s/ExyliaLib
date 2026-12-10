package net.exylia.lib.season;

import net.exylia.lib.database.Databases;
import net.exylia.lib.database.Repository;
import net.exylia.lib.debug.Debug;
import net.exylia.lib.season.internal.SeasonRow;
import net.exylia.lib.task.TaskHandle;
import net.exylia.lib.task.Tasks;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A running season clock, made by {@link Seasons#of(Plugin, String)}.
 *
 * <p>Every server of the clock's scope reads the same row; a rollover is a
 * compare-and-set on the season number, so exactly one server runs
 * {@code onRollover} for each season that ends, even when several notice the end
 * in the same second. Every server then sees the new season through
 * {@code onChange} on its next read (at most one period later).
 *
 * @since 1.742.0
 */
public final class PluginSeason {

    /** How often the row is read; also the longest a server lags behind a rollover another server ran. */
    static final long PERIOD_TICKS = 20L * 10;

    private final Plugin plugin;
    private final String key;
    private final Supplier<Duration> length;
    private final Supplier<Duration> finalStretch;
    private final Consumer<Season> onFinalStretch;
    private final BiFunction<Season, Season, CompletableFuture<?>> onRollover;
    private final Consumer<Season> onChange;
    private final Repository<SeasonRow> rows;
    private volatile @Nullable Season current;
    private volatile int finalFiredFor;
    private volatile boolean busy;
    private TaskHandle timer;

    PluginSeason(Plugin plugin, String key, Supplier<Duration> length, Supplier<Duration> finalStretch,
                 Consumer<Season> onFinalStretch, BiFunction<Season, Season, CompletableFuture<?>> onRollover,
                 Consumer<Season> onChange) {
        this.plugin = plugin;
        this.key = key;
        this.length = length;
        this.finalStretch = finalStretch;
        this.onFinalStretch = onFinalStretch;
        this.onRollover = onRollover;
        this.onChange = onChange;
        this.rows = Databases.of(plugin).repository(SeasonRow.class);
    }

    void start() {
        timer = Tasks.of(plugin).runAsyncTimer(20L, PERIOD_TICKS, this::tick);
    }

    /** Stops the clock; from {@code onDisable}. */
    public void stop() {
        if (timer != null) timer.cancel();
    }

    /** The season as last read; empty until the first read finished. Safe from any thread. */
    public @NotNull Optional<Season> current() {
        return Optional.ofNullable(current);
    }

    /** The row key, {@code plugin:id:scope}. */
    public @NotNull String key() {
        return key;
    }

    /**
     * Ends the current season now: the next tick (on whichever server reads it first) rolls it over.
     * Completes with the season that was ended, or empty when there was none yet.
     */
    public @NotNull CompletableFuture<Optional<Season>> endNow() {
        return setEnd(Instant.now());
    }

    /** Moves the current season's end; {@code null} makes it run until ended by hand. */
    public @NotNull CompletableFuture<Optional<Season>> setEnd(@Nullable Instant end) {
        return rows.findFresh(key).thenCompose(found -> {
            if (found.isEmpty()) return CompletableFuture.completedFuture(Optional.<Season>empty());
            SeasonRow row = found.get();
            SeasonRow changed = row.withEnd(end == null ? 0 : Math.max(row.startMs() + 1, end.toEpochMilli()));
            return rows.updateIf(changed, "number", row.number()).thenApply(won -> {
                if (won) adopt(changed);
                return Optional.of(toSeason(row));
            });
        });
    }

    private void tick() {
        if (busy) return;
        busy = true;
        long now = System.currentTimeMillis();
        rows.findFresh(key).thenCompose(found -> {
            SeasonRow row = found.orElse(null);
            return switch (SeasonRow.decide(row, now)) {
                case CREATE -> {
                    SeasonRow first = new SeasonRow(key, 1, now, endFor(now));
                    yield rows.insertIfAbsent(first).thenCompose(won -> won
                            ? CompletableFuture.completedFuture(first)
                            : rows.findFresh(key).thenApply(again -> again.orElse(null)));
                }
                case ROLL -> {
                    SeasonRow next = row.next(now, lengthMs());
                    yield rows.updateIf(next, "number", row.number()).thenCompose(won -> {
                        if (!won) return rows.findFresh(key).thenApply(again -> again.orElse(null));
                        Debug.of(plugin).log("Season " + row.number() + " of " + key + " ended; season "
                                + next.number() + " starts.");
                        return safely(() -> onRollover.apply(toSeason(row), toSeason(next))).thenApply(done -> next);
                    });
                }
                case NONE -> CompletableFuture.completedFuture(row);
            };
        }).whenComplete((row, failure) -> {
            busy = false;
            if (failure != null) {
                Debug.of(plugin).error("The season clock " + key + " could not be read.", failure);
                return;
            }
            if (row != null) adopt(row);
        });
    }

    private void adopt(SeasonRow row) {
        Season before = current;
        Season season = toSeason(row);
        current = season;
        if (before == null || !before.equals(season)) {
            try {
                onChange.accept(season);
            } catch (RuntimeException failure) {
                Debug.of(plugin).error("A season change listener of " + key + " failed.", failure);
            }
        }
        if (season.inFinalStretch(Instant.now()) && finalFiredFor != season.number()) {
            finalFiredFor = season.number();
            try {
                onFinalStretch.accept(season);
            } catch (RuntimeException failure) {
                Debug.of(plugin).error("A final stretch listener of " + key + " failed.", failure);
            }
        }
    }

    private Season toSeason(SeasonRow row) {
        Instant start = Instant.ofEpochMilli(row.startMs());
        Instant end = row.endMs() > 0 ? Instant.ofEpochMilli(row.endMs()) : null;
        Duration stretch = finalStretch.get();
        Instant finalStart = end != null && stretch != null && !stretch.isZero() && !stretch.isNegative()
                ? end.minus(stretch) : null;
        if (finalStart != null && finalStart.isBefore(start)) finalStart = start;
        return new Season(row.number(), start, end, finalStart);
    }

    private long lengthMs() {
        Duration d = length.get();
        return d == null || d.isNegative() ? 0 : d.toMillis();
    }

    private long endFor(long now) {
        long len = lengthMs();
        return len > 0 ? now + len : 0;
    }

    private static CompletableFuture<?> safely(Supplier<CompletableFuture<?>> work) {
        try {
            CompletableFuture<?> f = work.get();
            return (f == null ? CompletableFuture.completedFuture(null) : f).exceptionally(failure -> null);
        } catch (RuntimeException failure) {
            return CompletableFuture.completedFuture(null);
        }
    }
}
