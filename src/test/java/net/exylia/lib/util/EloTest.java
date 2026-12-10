package net.exylia.lib.util;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EloTest {

    @Test
    void equalPlayersSplitK() {
        assertEquals(0.5, Elo.expected(1000, 1000), 1e-9);
        assertEquals(16, Elo.delta(1000, 1000, 1, 32), 1e-9);
        assertEquals(-16, Elo.delta(1000, 1000, 0, 32), 1e-9);
    }

    @Test
    void placementMatchIsZeroSumForEqualRatings() {
        List<Elo.Team> field = List.of(new Elo.Team(1, 1000, 1), new Elo.Team(2, 1000, 2),
                new Elo.Team(3, 1000, 3));
        double first = Elo.delta(field.get(0), field, 30);
        double second = Elo.delta(field.get(1), field, 30);
        double third = Elo.delta(field.get(2), field, 30);
        assertEquals(15, first, 1e-9);
        assertEquals(0, second, 1e-9);
        assertEquals(0, first + second + third, 1e-9);
        assertEquals(0, Elo.delta(field.get(0), List.of(field.get(0)), 30));
    }

    @Test
    void tableWinnersAreNotScoredAgainstEachOther() {
        int[] deltas = Elo.deltas(new int[]{1000, 1000, 1000, 1000}, Set.of(0, 1), new double[]{30, 30, 30, 30});
        assertArrayEquals(new int[]{10, 10, -10, -10}, deltas);
        assertArrayEquals(new int[]{0, 0}, Elo.deltas(new int[]{1000, 1000}, Set.of(), new double[]{30, 30}));
        assertEquals(40, Elo.k(3, 10, 40, 20));
        assertEquals(20, Elo.k(10, 10, 40, 20));
    }

    @Test
    void applyResetAndTier() {
        assertEquals(0, Elo.apply(5, -20));
        assertEquals(100, Elo.apply(110, -20, 100));
        assertEquals(1100, Elo.softReset(1200, 1000, 0.5));
        assertEquals(1000, Elo.softReset(1200, 1000, -3));
        assertEquals(2, Elo.tier(1250, 1000, 1200, 1500));
        assertTrue(Elo.tier(10, 1000) == 0);
    }
}
