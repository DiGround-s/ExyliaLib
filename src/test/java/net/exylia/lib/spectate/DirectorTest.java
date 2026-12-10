package net.exylia.lib.spectate;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The auto-director: best live moment wins, after the hold unless it doubles the current score, ties keep. */
class DirectorTest {

    private static final long HOLD = 6_000;
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
    private final List<UUID> all = List.of(a, b, c);

    @Test
    void nothingHappeningKeepsTheCurrentOrTakesTheFirst() {
        Director director = new Director();
        assertEquals(b, director.choose(b, 0, all, HOLD, 0));
        assertEquals(a, director.choose(null, 0, all, HOLD, 0));
        assertNull(director.choose(a, 0, List.of(), HOLD, 0));
        assertEquals(a, director.choose(UUID.randomUUID(), 0, all, HOLD, 0), "a subject no longer listed is dropped");
    }

    @Test
    void cutsToTheBestAfterTheHold() {
        Director director = new Director();
        director.report(a, 30, 100_000, 0);
        director.report(b, 50, 100_000, 0);
        assertEquals(b, director.choose(null, 0, all, HOLD, 0));
        assertEquals(a, director.choose(a, 2_000, all, HOLD, 0), "50 is not double 30: held");
        assertEquals(b, director.choose(a, 6_000, all, HOLD, 0), "held long enough: cut");
    }

    @Test
    void aDoubleScoreCutsBeforeTheHold() {
        Director director = new Director();
        director.report(a, 30, 100_000, 0);
        director.report(c, 60, 100_000, 0);
        assertEquals(c, director.choose(a, 1_000, all, HOLD, 0));
    }

    @Test
    void tiesKeepTheCurrent() {
        Director director = new Director();
        director.report(a, 40, 100_000, 0);
        director.report(b, 40, 100_000, 0);
        assertEquals(b, director.choose(b, 60_000, all, HOLD, 0));
        assertEquals(a, director.choose(null, 0, all, HOLD, 0), "first in the game's order on a tie");
    }

    @Test
    void momentsExpire() {
        Director director = new Director();
        director.report(a, 80, 5_000, 0);
        director.report(b, 30, 20_000, 0);
        assertEquals(a, director.choose(b, 0, all, HOLD, 1_000));
        assertEquals(0, director.score(a, 5_000));
        assertEquals(b, director.choose(a, 10_000, all, HOLD, 6_000), "a's moment ended: b's live one wins");
        director.purge(30_000);
        assertEquals(b, director.choose(b, 0, all, HOLD, 30_000), "nothing live: keep");
    }

    @Test
    void aWeakerMomentDoesNotReplaceALiveStrongerOne() {
        Director director = new Director();
        director.report(a, 80, 10_000, 0);
        director.report(a, 30, 20_000, 1_000);
        assertEquals(80, director.score(a, 2_000));
        director.report(a, 30, 20_000, 11_000);
        assertEquals(30, director.score(a, 12_000));
    }
}
