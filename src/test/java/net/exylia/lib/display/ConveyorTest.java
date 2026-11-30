package net.exylia.lib.display;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Conveyor items: whole-tick times, one shared timeline, even gaps, speed within a hair. */
class ConveyorTest {

    @Test
    void wholeTicksOneTimelineEvenGaps() {
        double length = 17.3, speed = 2.2;
        List<DisplayMotion> items = DisplayMotion.conveyor(length, speed, 1.25, 60_000,
                (t, along, size) -> new DisplayKeyframe(t, (float) along, 0, 0, Rotation.NONE, (float) size, 1, 1));
        int n = items.size();
        assertTrue(n >= 10 && n <= 19, "count near the spacing: " + n);
        long cycle = items.getFirst().cycleMillis() - items.getFirst().loopFromMillis();
        for (DisplayMotion m : items) {
            for (DisplayKeyframe k : m.poses()) assertEquals(0, k.atMillis() % 50, "whole ticks");
            assertEquals(cycle, m.cycleMillis() - m.loopFromMillis(), "same cycle");
        }
        // Every item starts one step further into the same timeline: item k at time 0 stands k gaps ahead of item 0.
        double gap = length / n;
        float first = items.getFirst().poses().getFirst().x();
        for (int k = 1; k < n; k++) {
            float at = items.get(k).poses().getFirst().x();
            assertEquals(first + k * gap, at, 0.2, "item " + k);
        }
        double real = (cycle - 50) / 1000.0;
        assertEquals(length / speed, real, length / speed * 0.1, "speed within 10%");
    }
}
