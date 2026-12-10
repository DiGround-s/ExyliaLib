package net.exylia.lib.display.internal;

import net.exylia.lib.display.DisplayKeyframe;
import net.exylia.lib.display.Rotation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Display hazard geometry: box overlap, a fast blade swept between ticks, and looking back in time. */
class HazardMathTest {

    /** A bar 7 long, 0.3 thick, turned {@code degrees} about the vertical, centred on the origin. */
    private static DisplayKeyframe bar(long at, double degrees) {
        return new DisplayKeyframe(at, 0, 0.35f, 0, Rotation.around(Rotation.Axis.Y, Math.toRadians(degrees)), 7f, 0.3f, 0.3f);
    }

    /** A standing player's box with its feet at (x, 0, z). */
    private static HazardMath.Box player(double x, double z) {
        return HazardMath.Box.aligned(x - 0.3, 0, z - 0.3, x + 0.3, 1.8, z + 0.3);
    }

    @Test
    void barTouchesWhatItLiesOnAndNotBeside() {
        HazardMath.Box along = HazardMath.Box.of(bar(0, 0), 0, 0, 0, 1, 1, 1);
        assertTrue(HazardMath.intersects(along, player(2, 0)), "on the bar's length");
        assertTrue(HazardMath.intersects(along, player(-3.3, 0)), "at its far end");
        assertFalse(HazardMath.intersects(along, player(3.9, 0)), "past its end");
        assertFalse(HazardMath.intersects(along, player(2, 0.6)), "beside it");
        HazardMath.Box turned = HazardMath.Box.of(bar(0, 90), 0, 0, 0, 1, 1, 1);
        assertTrue(HazardMath.intersects(turned, player(0, 2)), "turned a quarter, it lies along z");
        assertFalse(HazardMath.intersects(turned, player(2, 0)), "and no longer along x");
        HazardMath.Box high = HazardMath.Box.of(new DisplayKeyframe(0, 0, 2.5f, 0, Rotation.NONE, 7f, 0.3f, 0.3f), 0, 0, 0, 1, 1, 1);
        assertFalse(HazardMath.intersects(high, player(2, 0)), "above the head");
    }

    @Test
    void sweptBladeCannotSkipAPlayerBetweenTicks() {
        // 0 to 80 degrees in one tick: the player at 45 degrees is never under the bar at either end.
        double r = 2.5, a = Math.toRadians(45);
        HazardMath.Box body = player(r * Math.cos(a), -r * Math.sin(a));
        assertFalse(HazardMath.intersects(HazardMath.Box.of(bar(0, 0), 0, 0, 0, 1, 1, 1), body));
        assertFalse(HazardMath.intersects(HazardMath.Box.of(bar(50, 80), 0, 0, 0, 1, 1, 1), body));
        boolean hit = HazardMath.sweeps(bar(0, 0), bar(50, 80), 0, 0, 0, 1, 1, 1, body);
        boolean other = HazardMath.sweeps(bar(0, 0), bar(50, 80), 0, 0, 0, 1, 1, 1, player(r * Math.cos(a), r * Math.sin(a)));
        assertTrue(hit != other, "one of the two diagonals lies in the swept arc, the other does not");
        assertTrue(HazardMath.sweeps(bar(0, 0), bar(50, 80), 0, 0, 0, 1, 1, 1, body)
                || HazardMath.sweeps(bar(0, 0), bar(50, -80), 0, 0, 0, 1, 1, 1, body), "swept either way, it is hit");
    }

    @Test
    void sizeShrinksTheHitBox() {
        HazardMath.Box half = HazardMath.Box.of(bar(0, 0), 0, 0, 0, 0.5, 1, 1);
        assertTrue(HazardMath.intersects(half, player(1.5, 0)));
        assertFalse(HazardMath.intersects(half, player(2.6, 0)), "the outer quarters do not hurt");
    }

    @Test
    void historyInterpolatesBetweenTicks() {
        HazardMath.History history = new HazardMath.History(1000);
        history.add(1000, bar(0, 0));
        history.add(1050, bar(50, 10));
        history.add(1100, bar(100, 20));
        DisplayKeyframe mid = history.at(1075);
        assertNotNull(mid);
        assertEquals(15.0, Math.toDegrees(HazardMath.angle(Rotation.NONE, mid.rotation())), 0.01);
        assertEquals(0.0, Math.toDegrees(HazardMath.angle(Rotation.NONE, history.at(500).rotation())), 0.01, "before: oldest");
        assertEquals(20.0, Math.toDegrees(HazardMath.angle(Rotation.NONE, history.at(5000).rotation())), 0.01, "after: newest");
    }
}
