package net.exylia.lib.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudTimingTest {

    @Test
    void markerSweepsThereAndBack() {
        HudTiming timing = HudTiming.of("t").sweep(20);
        assertEquals(0, timing.position(0), 1e-9);
        assertEquals(0.5, timing.position(10), 1e-9);
        assertEquals(1, timing.position(19.999), 1e-3);
        assertEquals(0.75, timing.position(25), 1e-9);
        assertEquals(0, timing.position(40), 1e-9);
    }

    @Test
    void judgesTheZoneAndItsPerfectBand() {
        HudTiming timing = HudTiming.of("t").zone(0.6, 0.2).perfect(0.04);
        assertEquals(HudTiming.Outcome.PERFECT, timing.judge(0.61).outcome());
        assertEquals(HudTiming.Outcome.HIT, timing.judge(0.68).outcome());
        assertEquals(HudTiming.Outcome.MISS, timing.judge(0.71).outcome());
        assertTrue(timing.judge(0.6).accuracy() > timing.judge(0.65).accuracy());
    }
}
