package net.exylia.lib.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Stretched blocks, floating parts and overlaps are found; plates, stacks and neighbours pass. */
class ShapeCheckTest {

    @Test
    void longBeamsAreStretchedPlatesAreNot() {
        assertTrue(ShapeCheck.stretched(new ShapeCheck.Box(0, 0, 0, 3, 0.5, 0.5), 2.4));
        assertFalse(ShapeCheck.stretched(new ShapeCheck.Box(0, 0, 0, 3, 0.05, 3), 2.4));
        assertFalse(ShapeCheck.stretched(new ShapeCheck.Box(0, 0, 0, 1, 1, 1), 2.4));
    }

    @Test
    void aStackHoldsALoosePartFloats() {
        ShapeCheck.Box base = new ShapeCheck.Box(0, 0, 0, 1, 1, 1);
        ShapeCheck.Box top = new ShapeCheck.Box(0.2, 1, 0.2, 0.8, 1.5, 0.8);
        ShapeCheck.Box loose = new ShapeCheck.Box(3, 2, 3, 4, 3, 4);
        assertEquals(List.of(2), ShapeCheck.floating(List.of(base, top, loose), 0));
        // At the top of a bob the top lifts off its base.
        assertEquals(List.of(1), ShapeCheck.floating(List.of(base, top.shifted(0, 0.2, 0)), 0));
    }

    @Test
    void overlapsSkipNeighboursAndAllowedPairs() {
        List<ShapeCheck.Box> boxes = List.of(new ShapeCheck.Box(0, 0, 0, 1, 1, 1), new ShapeCheck.Box(1, 0, 0, 2, 1, 1),
                new ShapeCheck.Box(0.5, 0, 0.5, 1.5, 1, 1.5));
        assertEquals(2, ShapeCheck.overlaps(boxes, b -> b, (a, b) -> false).size());
        assertEquals(1, ShapeCheck.overlaps(boxes, b -> b, (a, b) -> a == boxes.get(0)).size());
        assertTrue(new ShapeCheck.Box(-0.5, 0, 0, 1, 1, 1).outsideFlat(new ShapeCheck.Box(0, 0, 0, 10, 10, 10)));
    }
}
