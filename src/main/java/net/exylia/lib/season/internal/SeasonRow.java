package net.exylia.lib.season.internal;

import net.exylia.lib.database.Column;
import net.exylia.lib.database.DataKind;
import net.exylia.lib.database.Id;
import net.exylia.lib.database.Table;

/**
 * The live season of one plugin clock, shared by every server of its scope.
 *
 * <p>Public only because the database module compiles records by reflection.
 *
 * @param key     {@code plugin:id:scope}
 * @param number  the season number; every rollover is an {@code updateIf} on it, so one server wins
 * @param startMs when it started, epoch milliseconds
 * @param endMs   when it ends, epoch milliseconds; {@code 0} for a season with no end
 * @since 1.742.0
 */
@Table(value = "exylia_seasons", data = DataKind.WORLD)
public record SeasonRow(
        @Id @Column(value = "season_key", length = 160) String key,
        @Column("number") int number,
        @Column("start_ms") long startMs,
        @Column("end_ms") long endMs) {

    /** What the clock should do with this row at {@code now}. */
    public enum Step { NONE, CREATE, ROLL }

    /**
     * Pure decision, so the clock is tested without a server.
     *
     * @param row the stored row, {@code null} when there is none yet
     * @param now epoch milliseconds
     */
    public static Step decide(SeasonRow row, long now) {
        if (row == null) return Step.CREATE;
        return row.endMs > 0 && now >= row.endMs ? Step.ROLL : Step.NONE;
    }

    /** The row of the season after this one, starting at {@code now}. */
    public SeasonRow next(long now, long lengthMs) {
        return new SeasonRow(key, number + 1, now, lengthMs > 0 ? now + lengthMs : 0);
    }

    public SeasonRow withEnd(long endMs) {
        return new SeasonRow(key, number, startMs, endMs);
    }
}
