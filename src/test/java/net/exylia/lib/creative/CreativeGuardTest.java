package net.exylia.lib.creative;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreativeGuardTest {

    private static final CreativeGuard.Limits LIMITS = CreativeGuard.Limits.DEFAULT;

    @Test
    void enchantLevelsStopAtTheEnchantmentsOwnMaximum() {
        assertTrue(LIMITS.enchantFits(5, 5));
        assertFalse(LIMITS.enchantFits(255, 5));
        assertTrue(LIMITS.withMaxEnchantLevel(10).enchantFits(10, 5));
        assertFalse(LIMITS.withMaxEnchantLevel(10).enchantFits(11, 5));
    }

    @Test
    void effectsStopAtLevelTwoForEightMinutes() {
        assertTrue(LIMITS.effectFits(1, 9600));
        assertFalse(LIMITS.effectFits(255, 200));
        assertFalse(LIMITS.effectFits(0, Integer.MAX_VALUE));
        assertFalse(LIMITS.effectFits(0, -1));
    }

    @Test
    void clickEventsAreFoundAnywhereInTheText() {
        assertFalse(CreativeGuard.hasClick(Component.text("Plain").append(Component.text(" page"))));
        assertFalse(CreativeGuard.hasClick(null));
        Component hidden = Component.text("Read ").append(Component.text("me")
                .append(Component.text("!").clickEvent(ClickEvent.runCommand("/op someone"))));
        assertTrue(CreativeGuard.hasClick(hidden));
    }

    @Test
    void withersChangeOnlyTheirOwnValue() {
        CreativeGuard.Limits changed = LIMITS.withMaxDepth(9).withClickEvents(true);
        assertEquals(9, changed.maxDepth());
        assertTrue(changed.clickEvents());
        assertEquals(LIMITS.maxSize(), changed.maxSize());
        assertEquals(LIMITS.maxExplosions(), changed.maxExplosions());
    }
}
