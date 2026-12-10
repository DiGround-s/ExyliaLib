package net.exylia.lib.util.mob;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MobRoutesTest {

    @Test
    void patrolLoopsBackToTheFirstNode() {
        assertEquals(1, MobRoutes.nextIndex(0, 3, true));
        assertEquals(2, MobRoutes.nextIndex(1, 3, true));
        assertEquals(0, MobRoutes.nextIndex(2, 3, true));
        assertEquals(1, MobRoutes.nextIndex(1, 3, false));
        assertEquals(0, MobRoutes.nextIndex(5, 0, true));
    }
}
