package net.exylia.lib.screen;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Top-down maps: rectangles cover every coloured pixel exactly once, and the budget is kept. */
class TopDownMapTest {

    private static final int GRASS = 0xFF7FB238, STONE = 0xFF707070, WATER = 0xFF4040FF;

    @Test
    void meshCoversEveryPixelOnceWithItsColour() {
        int w = 10, h = 6;
        int[] argb = new int[w * h];
        for (int i = 0; i < argb.length; i++) argb[i] = GRASS;
        for (int y = 1; y < 4; y++) for (int x = 2; x < 7; x++) argb[y * w + x] = STONE;
        argb[5 * w + 9] = 0; // nothing there
        List<TopDownMap.Rect> rects = TopDownMap.mesh(argb, w, h);
        int[] drawn = new int[w * h];
        for (TopDownMap.Rect r : rects) {
            for (int y = r.y(); y < r.y() + r.height(); y++) {
                for (int x = r.x(); x < r.x() + r.width(); x++) {
                    assertEquals(0, drawn[y * w + x], "covered twice at " + x + "," + y);
                    drawn[y * w + x] = r.argb();
                }
            }
        }
        assertArrayEquals(argb, drawn);
        assertTrue(rects.size() <= 6, "a stone block on grass is a handful of rectangles: " + rects.size());
    }

    @Test
    void noisyMapIsRoundedThenHalvedIntoTheBudget() {
        int w = 96, h = 96;
        int[] argb = new int[w * h];
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < argb.length; i++) argb[i] = 0xFF000000 | random.nextInt(0x1000000);
        TopDownMap map = TopDownMap.of(w, h, argb, 1, 100, 200, 150);
        assertTrue(map.rects().size() <= 150, "budget kept: " + map.rects().size());
        assertTrue(map.width() < 96, "noise this fine forces a coarser map");
        double[] p = map.toPixel(100 + 48, 200 + 48);
        assertEquals(48 / map.blocksPerPixel(), p[0], 1e-9, "world to map follows the coarser scale");
    }

    @Test
    void simpleMapKeepsFullResolution() {
        int w = 64, h = 64;
        int[] argb = new int[w * h];
        for (int i = 0; i < argb.length; i++) argb[i] = (i % w) < 32 ? GRASS : WATER;
        TopDownMap map = TopDownMap.of(w, h, argb, 1, 0, 0, 150);
        assertEquals(64, map.width());
        assertEquals(2, map.rects().size());
        assertArrayEquals(new double[]{10, 20}, map.toPixel(10, 20), 1e-9);
    }
}
