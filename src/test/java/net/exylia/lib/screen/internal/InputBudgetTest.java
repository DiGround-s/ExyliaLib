package net.exylia.lib.screen.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputBudgetTest {

    private static final long MS = 1_000_000L;

    @Test
    void aFastHandIsNeverDropped() {
        InputBudget budget = new InputBudget();
        // 15 clicks a second for ten seconds: faster than a jitter clicker keeps up.
        for (int i = 0; i < 150; i++) assertTrue(budget.take(i * 66 * MS), "click " + i + " dropped");
    }

    @Test
    void aFloodIsCappedToTheBurstThenTheRate() {
        InputBudget budget = new InputBudget();
        int taken = 0;
        // 5000 swings in one second.
        for (int i = 0; i < 5000; i++) if (budget.take(i * 200_000L)) taken++;
        assertTrue(taken <= InputBudget.BURST + InputBudget.PER_SECOND, "took " + taken);
        assertTrue(taken >= InputBudget.BURST, "took " + taken);
    }

    @Test
    void theBucketRefillsAfterARest() {
        InputBudget budget = new InputBudget();
        int first = 0;
        for (int i = 0; i < 100; i++) if (budget.take(0)) first++;
        assertEquals(InputBudget.BURST, first);
        int again = 0;
        for (int i = 0; i < 100; i++) if (budget.take(2_000 * MS)) again++;
        assertEquals(InputBudget.BURST, again);
    }
}
