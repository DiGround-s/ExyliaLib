package net.exylia.lib.tablist.internal;

import net.exylia.lib.text.Lines;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TabGridTest {

    @Test
    void namesSortInSlotOrderAndBeforeAnyPlayer() {
        for (int i = 1; i < TabGrid.SLOTS; i++) {
            assertTrue(TabGrid.name(i - 1).compareToIgnoreCase(TabGrid.name(i)) < 0, "slot " + i);
            assertTrue(TabGrid.order(i - 1) > TabGrid.order(i));
        }
        assertTrue(TabGrid.name(TabGrid.SLOTS - 1).compareToIgnoreCase("0") < 0, "before a name of digits");
        assertTrue(TabGrid.name(TabGrid.SLOTS - 1).length() <= 16);
    }

    @Test
    void columnsFillTopToBottomThenLeftToRight() {
        String[] cells = TabGrid.cells(List.of(List.of("a", "b"), List.of(), List.of("c", Lines.OMIT)));
        assertEquals("a", cells[0]);
        assertEquals("b", cells[1]);
        assertEquals("", cells[2]);
        assertEquals("c", cells[40]);
        assertEquals("", cells[41], "an omitted cell is blank, not shifted");
        assertEquals(TabGrid.SLOTS, cells.length);
    }

    @Test
    void onlyChangedSlotsAreResent() {
        String[] before = TabGrid.cells(List.of(List.of("a", "b")));
        assertEquals(TabGrid.SLOTS, TabGrid.changed(null, before).length, "first show sends every slot");
        String[] after = TabGrid.cells(List.of(List.of("a", "x")));
        assertArrayEquals(new int[]{1}, TabGrid.changed(before, after));
        assertEquals(0, TabGrid.changed(after, Arrays.copyOf(after, after.length)).length);
    }
}
