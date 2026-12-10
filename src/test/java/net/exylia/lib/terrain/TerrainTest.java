package net.exylia.lib.terrain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainTest {

    @Test
    void surveyCountsSharesNearCentreAndDistinctBiomes() {
        // Ocean west of x = -50, a river strip at z = 0, plains elsewhere.
        BiomeSurvey survey = BiomeSurvey.of((x, z) -> x < -50 ? "deep_ocean" : z == 0 ? "river" : "plains", 0, 0, 100, 10);
        assertEquals(21 * 21, survey.samples());
        assertEquals(5 * 21 / (double) (21 * 21), survey.share(BiomeSurvey.OCEAN), 1e-9);
        assertTrue(survey.any("river"::equals, 10));
        assertFalse(survey.any(BiomeSurvey.OCEAN, 50));
        assertTrue(survey.any(BiomeSurvey.OCEAN, 60));
        assertEquals(List.of("plains", "river"), List.copyOf(survey.biomes(BiomeSurvey.OCEAN.negate())));
    }

    @Test
    void surveyIsCentredWhereAsked() {
        BiomeSurvey survey = BiomeSurvey.of((x, z) -> x >= 1000 ? "forest" : "plains", 1000, 0, 64, 16);
        assertTrue(survey.any("forest"::equals, 0));
        assertFalse(survey.any("plains"::equals, 15));
    }

    @Test
    void gridIndexesSamplesAndFindsFlatGround() {
        HeightGrid grid = new HeightGrid(64);
        assertEquals(-1, grid.index(65, 0));
        assertTrue(grid.isSample(-64, -64));
        assertFalse(grid.isSample(-63, -64));
        fill(grid, (x, z) -> 70, HeightGrid.SAFE);
        assertEquals(70, grid.flat(0, 0, 8, 0));
        grid.set(4, 4, 75, 0, HeightGrid.SAFE);
        assertEquals(Integer.MIN_VALUE, grid.flat(0, 0, 8, 3));
        assertEquals(70, grid.flat(0, 0, 8, 5));
        grid.set(-4, -4, 70, 0, HeightGrid.WATER);
        assertEquals(Integer.MIN_VALUE, grid.flat(0, 0, 8, 5));
        grid.block(20, 20, 30, 30);
        assertEquals(HeightGrid.UNSAFE, grid.kindAt(24, 24));
        assertEquals(Integer.MIN_VALUE, grid.flat(24, 24, 4, 50));
    }

    @Test
    void medianIgnoresUnrecordedCellsAndCountsWater() {
        HeightGrid grid = new HeightGrid(32);
        assertEquals(Integer.MIN_VALUE, grid.median(0, 0, 8));
        grid.set(0, 0, 60, 0, HeightGrid.WATER);
        grid.set(4, 0, 70, 0, HeightGrid.SAFE);
        grid.set(8, 0, 80, 0, HeightGrid.SAFE);
        assertEquals(70, grid.median(0, 0, 8));
    }

    @Test
    void spotsAreFlatSpacedAndInsideTheRing() {
        HeightGrid grid = new HeightGrid(256);
        fill(grid, (x, z) -> 64, HeightGrid.SAFE);
        List<int[]> spots = grid.spots(new Random(1), 30, 40, 50, 200);
        assertTrue(spots.size() >= 10, "found " + spots.size());
        for (int[] s : spots) {
            assertEquals(65, s[1]);
            double d = Math.hypot(s[0], s[2]);
            assertTrue(d >= 50 - HeightGrid.CELL * 2 && d <= 200 + HeightGrid.CELL * 2, "distance " + d);
            for (int[] o : spots) {
                if (o != s) assertTrue(Math.hypot(o[0] - s[0], o[2] - s[2]) >= 40);
            }
        }
    }

    @Test
    void gridSurvivesWriteAndRead(@TempDir Path dir) throws Exception {
        HeightGrid grid = new HeightGrid(40);
        fill(grid, (x, z) -> 60 + (x + z) / 8, HeightGrid.SAFE);
        grid.set(8, 8, 50, 0, HeightGrid.WATER);
        grid.write(dir.resolve("grid.bin"));
        HeightGrid back = HeightGrid.read(dir.resolve("grid.bin"));
        assertEquals(grid.filled(), back.filled());
        assertEquals(grid.groundAt(16, -12), back.groundAt(16, -12));
        assertEquals(HeightGrid.WATER, back.kindAt(8, 8));
    }

    @Test
    void padIsLevelInsideAndBlendsToTheLand() {
        Pad pad = Pad.round(0, 0, 20, 10, 64);
        assertEquals(64, pad.target(0, 0, 90));
        assertEquals(64, pad.target(20, 0, 90));
        assertEquals(90, pad.target(30, 0, 90));
        assertEquals(90, pad.target(40, 0, 90));
        int half = pad.target(25, 0, 90);
        assertEquals(77, half);
        assertEquals(67, pad.target(22, 0, 90)); // eased in, not a straight ramp
        // Monotonic from the pad to the land, cutting and filling alike.
        int last = 64;
        for (int x = 20; x <= 30; x++) {
            int t = pad.target(x, 0, 90);
            assertTrue(t >= last);
            last = t;
        }
        assertTrue(pad.target(22, 0, 40) < 64 && pad.target(22, 0, 40) > 40);
    }

    @Test
    void squarePadUsesTheLargerAxisAndHardEdgeWithoutBlend() {
        Pad pad = Pad.square(100, 100, 10, 0, 70);
        assertEquals(70, pad.target(110, 110, 50));
        assertEquals(50, pad.target(111, 100, 50));
        assertEquals(10, pad.reach());
        assertEquals(10.0, pad.distance(90, 105));
        assertEquals(Math.hypot(10, 5), Pad.round(100, 100, 10, 0, 70).distance(90, 105), 1e-9);
    }

    private interface Height {
        int at(int x, int z);
    }

    private static void fill(HeightGrid grid, Height height, byte kind) {
        int r = grid.radius();
        for (int x = -r; x <= r; x += HeightGrid.CELL) {
            for (int z = -r; z <= r; z += HeightGrid.CELL) grid.set(x, z, height.at(x, z), 0, kind);
        }
    }
}
