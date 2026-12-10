package net.exylia.lib.kits.internal;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class KitLayoutTest {

    /** helmet at 0, a sword at hotbar 0 (32), food at storage 0 (5). */
    private static List<String> kit() {
        List<String> items = new ArrayList<>(Arrays.asList(new String[33]));
        items.set(0, "helmet");
        items.set(5, "food");
        items.set(32, "sword");
        return items;
    }

    private static List<Integer> sources(int size, int... pairs) {
        List<Integer> sources = new ArrayList<>(Arrays.asList(new Integer[size]));
        for (int i = 0; i < pairs.length; i += 2) sources.set(pairs[i], pairs[i + 1]);
        return sources;
    }

    @Test
    void aSwapIsKeptAndArrangesTheKit() {
        // sword to hotbar 1 (33), food to hotbar 0 (32)
        KitLayout layout = KitLayout.capture(sources(34, 0, 0, 32, 5, 33, 32), KitLayout.occupied(kit()));
        assertNotNull(layout);
        List<String> arranged = layout.arrange(kit());
        assertEquals("helmet", arranged.get(0));
        assertEquals("food", arranged.get(32));
        assertEquals("sword", arranged.get(33));
        assertNull(arranged.get(5));
        assertEquals(34, arranged.size());
    }

    @Test
    void aMissingOrDoubledStackIsRefused() {
        Set<Integer> occupied = KitLayout.occupied(kit());
        assertNull(KitLayout.capture(sources(33, 0, 0, 32, 32), occupied), "food missing");
        assertNull(KitLayout.capture(sources(34, 0, 0, 5, 5, 32, 32, 33, 32), occupied), "sword twice");
        assertNull(KitLayout.capture(sources(34, 0, 0, 5, 5, 32, 32, 33, 7), occupied), "not the kit's");
    }

    @Test
    void armourSlotsHoldOnlyTheirOwnPiece() {
        Set<Integer> occupied = KitLayout.occupied(kit());
        assertNull(KitLayout.capture(sources(33, 1, 32, 0, 0, 5, 5), occupied), "a sword as a chestplate");
        assertNotNull(KitLayout.capture(sources(33, 6, 0, 5, 5, 32, 32), occupied), "the helmet carried");
    }

    @Test
    void aStaleLayoutLeavesTheKitInItsOwnOrder() {
        KitLayout layout = KitLayout.capture(sources(34, 0, 0, 32, 5, 33, 32), KitLayout.occupied(kit()));
        assertNotNull(layout);
        List<String> grown = kit();
        grown.set(6, "arrows");
        assertEquals(grown, layout.arrange(grown));
    }

    @Test
    void theStoredFormReadsBack() {
        KitLayout layout = KitLayout.capture(sources(34, 0, 0, 32, 5, 33, 32), KitLayout.occupied(kit()));
        assertNotNull(layout);
        String text = layout.encode();
        assertEquals(34, text.split(",").length, "the empty tail is dropped");
        KitLayout read = KitLayout.decode(text);
        assertNotNull(read);
        assertEquals(layout.arrange(kit()), read.arrange(kit()));
        assertNull(KitLayout.decode("0,x"));
        assertNull(KitLayout.decode(""));
    }
}
