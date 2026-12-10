package net.exylia.lib.schedule;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.time.Instant;

/**
 * Told that a schedule is about to start.
 *
 * <pre>{@code
 * schedules.warn(List.of(Duration.ofMinutes(10), Duration.ofMinutes(5), Duration.ofMinutes(1)),
 *         (schedule, before, startsAt) -> broadcast(schedule.target(), before));
 * }</pre>
 *
 * @see PluginSchedules#warn(java.util.List, ScheduleWarning)
 * @since 1.772.0
 */
@FunctionalInterface
public interface ScheduleWarning {

    /**
     * @param schedule the schedule about to start
     * @param before   which configured offset this is: how long before the start
     * @param startsAt when it starts
     */
    void warn(@NotNull Schedule schedule, @NotNull Duration before, @NotNull Instant startsAt);
}
