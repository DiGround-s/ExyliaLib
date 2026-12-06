package net.exylia.lib.packet.internal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HiddenSoundTest {

    @Test
    @DisplayName("a sound rounded to an eighth of a block, or one step behind, is the player's")
    void matchesOwnSound() {
        assertTrue(PacketHooks.standsAt(10.37, 64.0, -5.91, 10.375, 64.0, -5.875));
        assertTrue(PacketHooks.standsAt(10.0, 64.0, 0.0, 10.6, 64.0, 0.6));
    }

    @Test
    @DisplayName("a sound two blocks away belongs to somebody else")
    void leavesOthers() {
        assertFalse(PacketHooks.standsAt(10.0, 64.0, 0.0, 12.0, 64.0, 0.0));
        assertFalse(PacketHooks.standsAt(10.0, 64.0, 0.0, 10.0, 65.5, 0.0));
    }
}
