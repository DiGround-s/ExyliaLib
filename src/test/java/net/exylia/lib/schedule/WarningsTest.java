package net.exylia.lib.schedule;

import net.exylia.lib.schedule.internal.Warnings;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The offset arithmetic behind {@link PluginSchedules#warn}. */
class WarningsTest {

    private static final long MIN = 60_000L;
    /** 10m, 5m, 1m: largest first, as the timetable keeps them. */
    private static final long[] OFFSETS = {10 * MIN, 5 * MIN, MIN};
    private static final long START = 100 * MIN;

    @Test
    void eachOffsetIsDueOnceInOrder() {
        long settled = 0;
        assertEquals(START - 10 * MIN, Warnings.next(START, settled, OFFSETS));
        assertEquals(-1, Warnings.due(START, settled, START - 10 * MIN - 1, OFFSETS));
        long now = START - 10 * MIN;
        assertEquals(0, Warnings.due(START, settled, now, OFFSETS));
        settled = now;
        assertEquals(-1, Warnings.due(START, settled, now + 1000, OFFSETS), "not twice");
        assertEquals(START - 5 * MIN, Warnings.next(START, settled, OFFSETS));
        now = START - 5 * MIN;
        assertEquals(1, Warnings.due(START, settled, now, OFFSETS));
        settled = now;
        now = START - MIN;
        assertEquals(2, Warnings.due(START, settled, now, OFFSETS));
        settled = now;
        assertEquals(Long.MAX_VALUE, Warnings.next(START, settled, OFFSETS));
        assertEquals(-1, Warnings.due(START, settled, START, OFFSETS));
    }

    @Test
    void offsetsAlreadyPastAtRegistrationAreSkipped() {
        // Set four minutes before the start: only the one-minute warning is left.
        long registered = START - 4 * MIN;
        assertEquals(START - MIN, Warnings.next(START, registered, OFFSETS));
        assertEquals(-1, Warnings.due(START, registered, registered + 1000, OFFSETS));
        assertEquals(2, Warnings.due(START, registered, START - MIN, OFFSETS));
    }

    @Test
    void afterAStallOnlyTheNearestIsDue() {
        long settled = START - 11 * MIN;
        assertEquals(1, Warnings.due(START, settled, START - 2 * MIN, OFFSETS));
    }

    @Test
    void neverStartingNeverWarns() {
        assertEquals(Long.MAX_VALUE, Warnings.next(Long.MAX_VALUE, 0, OFFSETS));
        assertEquals(-1, Warnings.due(Long.MAX_VALUE, 0, Long.MAX_VALUE - 1, OFFSETS));
        assertEquals(Long.MAX_VALUE, Warnings.next(START, 0, new long[0]));
    }
}
