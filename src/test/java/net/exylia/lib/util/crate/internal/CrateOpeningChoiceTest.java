package net.exylia.lib.util.crate.internal;

import net.exylia.lib.util.crate.CrateOpening;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CrateOpeningChoiceTest {

    @Test
    void onlyTheScreenSettingOpensOnAScreen() {
        assertTrue(CrateScreens.onScreen(CrateOpening.SCREEN, true));
        assertFalse(CrateScreens.onScreen(CrateOpening.INVENTORY, true));
    }

    @Test
    @SuppressWarnings("deprecation")
    void theRetiredSpatialSettingOpensTheReels() {
        assertFalse(CrateScreens.onScreen(CrateOpening.SPATIAL, true));
    }

    @Test
    void aPlayerWhoCannotSeeAScreenGetsTheReels() {
        assertFalse(CrateScreens.onScreen(CrateOpening.SCREEN, false));
    }
}
