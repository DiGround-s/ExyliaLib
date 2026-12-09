package net.exylia.lib.model.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/** Per viewer: their own first, the nearest few in full, a few more as heads, nothing for the rest. */
class BudgetTest {

    private static final int F = Budget.FULL;
    private static final int H = Budget.HEAD;
    private static final int N = Budget.NONE;

    @Test
    void nearestInFullThenHeadsThenNothing() {
        double[] distance = {5, 1, 9, 3, 7};
        int[] levels = Budget.levels(distance, new boolean[5], new int[]{-1, -1, -1, -1, -1}, 2, 2);
        assertArrayEquals(new int[]{H, F, N, F, H}, levels);
    }

    @Test
    void theirOwnIsAlwaysFullAndFirst() {
        double[] distance = {40, 1, 2};
        boolean[] own = {true, false, false};
        assertArrayEquals(new int[]{F, F, H}, Budget.levels(distance, own, new int[]{-1, -1, -1}, 2, 1));
        // Even with no full slots at all.
        assertArrayEquals(new int[]{F, H, N}, Budget.levels(distance, own, new int[]{-1, -1, -1}, 0, 1));
    }

    @Test
    void aModelKeepsItsLevelAgainstOneBarelyNearer() {
        // Drawn in full at 5 blocks; a newcomer at 4 does not take its place.
        int[] levels = Budget.levels(new double[]{5, 4}, new boolean[2], new int[]{F, -1}, 1, 1);
        assertArrayEquals(new int[]{F, H}, levels);
        // A newcomer much nearer does.
        levels = Budget.levels(new double[]{8, 1}, new boolean[2], new int[]{F, -1}, 1, 1);
        assertArrayEquals(new int[]{H, F}, levels);
    }
}
