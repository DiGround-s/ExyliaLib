package net.exylia.lib.season;

import net.exylia.lib.season.internal.SeasonRow;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class SeasonsTest {

    @Test
    void rowIsAValidTable() {
        assertDoesNotThrow(() -> net.exylia.lib.database.internal.EntityModel.of(SeasonRow.class));
    }

    @Test
    void decidesCreateRollAndNothing() {
        assertEquals(SeasonRow.Step.CREATE, SeasonRow.decide(null, 1000));
        SeasonRow row = new SeasonRow("p:city:server", 3, 0, 5000);
        assertEquals(SeasonRow.Step.NONE, SeasonRow.decide(row, 4999));
        assertEquals(SeasonRow.Step.ROLL, SeasonRow.decide(row, 5000));
        assertEquals(SeasonRow.Step.NONE, SeasonRow.decide(row.withEnd(0), Long.MAX_VALUE));
    }

    @Test
    void nextSeasonCountsOnAndTimesFromNow() {
        SeasonRow next = new SeasonRow("k", 3, 0, 5000).next(7000, 1000);
        assertEquals(4, next.number());
        assertEquals(7000, next.startMs());
        assertEquals(8000, next.endMs());
        assertEquals(0, new SeasonRow("k", 1, 0, 5).next(10, 0).endMs());
    }

    @Test
    void seasonReadsItsStretch() {
        Instant start = Instant.ofEpochSecond(0), end = Instant.ofEpochSecond(100), fin = Instant.ofEpochSecond(80);
        Season season = new Season(1, start, end, fin);
        assertFalse(season.inFinalStretch(Instant.ofEpochSecond(79)));
        assertTrue(season.inFinalStretch(Instant.ofEpochSecond(80)));
        assertFalse(season.inFinalStretch(Instant.ofEpochSecond(100)));
        assertTrue(season.ended(end));
        assertEquals(Duration.ofSeconds(30), season.remaining(Instant.ofEpochSecond(70)));
        assertEquals(Duration.ZERO, season.remaining(Instant.ofEpochSecond(200)));
        assertNull(new Season(1, start, null, null).remaining(end));
    }
}
