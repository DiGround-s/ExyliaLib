package net.exylia.lib.model.internal;

import net.exylia.lib.model.ModelReactions;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A look ray hits the box it points at, misses beside and above it, and reactions keep sane values. */
class AimTest {

    @Test
    void lookingStraightAtTheBoxHitsItsFrontFace() {
        // Eye 5 blocks south of a 1x2 box at the origin, looking north.
        double hit = Aim.distance(0, 1.5, 5, 0, 0, -1, 0, 0, 0, 1, 2);
        assertEquals(4.5, hit, 1e-9);
    }

    @Test
    void lookingBesideOrOverItMisses() {
        assertEquals(Aim.MISS, Aim.distance(2, 1.5, 5, 0, 0, -1, 0, 0, 0, 1, 2));
        assertEquals(Aim.MISS, Aim.distance(0, 2.5, 5, 0, 0, -1, 0, 0, 0, 1, 2));
        // Looking away from it.
        assertEquals(Aim.MISS, Aim.distance(0, 1.5, 5, 0, 0, 1, 0, 0, 0, 1, 2));
    }

    @Test
    void anEyeInsideTheBoxIsAtZero() {
        assertEquals(0.0, Aim.distance(0, 1, 0, 0, 0, -1, 0, 0, 0, 1, 2), 1e-9);
    }

    @Test
    void reactionsClampWhatTheyAreGiven() {
        ModelReactions odd = new ModelReactions(-3, 99, -7, null, null, 200, Duration.ofSeconds(-1), null, null, null);
        assertFalse(odd.hovers());
        assertEquals(4.0, odd.hoverScale());
        assertEquals(-1, odd.hoverGlow());
        assertEquals("", odd.hoverSound());
        assertEquals(64.0, odd.greetRange());
        assertEquals(Duration.ZERO, odd.greetCooldown());
        assertTrue(ModelReactions.DEFAULT.hovers());
        assertFalse(ModelReactions.NONE.hovers());
    }
}
