package net.exylia.lib.season;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;

/**
 * One season of a {@link PluginSeason}: its number and the stretch it runs.
 *
 * @param number     1 for the first season, one more on every rollover
 * @param start      when it started
 * @param end        when it ends; {@code null} for a season that runs until an admin ends it
 * @param finalStart when its final stretch starts (the plugin's "last night"); {@code null} without one
 * @since 1.742.0
 */
public record Season(int number, @NotNull Instant start, @Nullable Instant end, @Nullable Instant finalStart) {

    /** Whether it has an end at all. */
    public boolean timed() {
        return end != null;
    }

    /** Time left at {@code now}; zero once it ended, {@code null} for an untimed season. */
    public @Nullable Duration remaining(@NotNull Instant now) {
        if (end == null) return null;
        Duration left = Duration.between(now, end);
        return left.isNegative() ? Duration.ZERO : left;
    }

    /** Whether {@code now} falls in its final stretch (and before its end). */
    public boolean inFinalStretch(@NotNull Instant now) {
        return finalStart != null && !now.isBefore(finalStart) && (end == null || now.isBefore(end));
    }

    /** Whether it has ended at {@code now}. */
    public boolean ended(@NotNull Instant now) {
        return end != null && !now.isBefore(end);
    }
}
