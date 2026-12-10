package net.exylia.lib.plot;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlotGridTest {

    @Test
    void spiralIsABijectionThatGrowsRingByRing() {
        Set<Long> seen = new HashSet<>();
        for (int index = 0; index < 40_000; index++) {
            int[] cell = PlotWorld.cell(index);
            assertEquals(index, PlotWorld.index(cell[0], cell[1]), "index " + index);
            assertTrue(seen.add(((long) cell[0] << 32) ^ (cell[1] & 0xFFFFFFFFL)));
            int ring = Math.max(Math.abs(cell[0]), Math.abs(cell[1]));
            assertTrue((2L * ring - 1) * (2L * ring - 1) <= index || ring == 0);
        }
        assertArrayEquals(new int[]{0, 0}, PlotWorld.cell(0));
        // 10,000 plots stay within 50 cells of the origin.
        int[] far = PlotWorld.cell(9_999);
        assertTrue(Math.max(Math.abs(far[0]), Math.abs(far[1])) <= 50);
    }
}
