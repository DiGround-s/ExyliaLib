package net.exylia.lib.pads;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** One offer per spot, only changed pads drawn again, ready flips told once, standing on a pad finds it. */
class StepPadsTest {

    private static StepPads.Offer<String> offer(String key, int x, boolean ready) {
        return new StepPads.Offer<>(key, new Location(null, x, 64, 0), 1.5, ready, ready);
    }

    @Test
    void drawsOnlyWhatChanged() {
        StepPads<String> pads = new StepPads<>();
        List<String> drawn = new ArrayList<>(), flipped = new ArrayList<>();
        StepPads.Drawer<String> drawer = o -> {
            drawn.add(o.key());
            return new StepPads.Drawn(null, null, List.of());
        };
        pads.show(List.of(offer("a", 0, false), offer("b", 5, false), offer("dup", 5, true)), drawer, o -> flipped.add(o.key()));
        assertEquals(List.of("a", "b"), drawn, "one offer per spot");
        pads.show(List.of(offer("a", 0, false), offer("b", 5, true)), drawer, o -> flipped.add(o.key()));
        assertEquals(List.of("a", "b", "b"), drawn, "only b's look changed");
        assertEquals(List.of("b"), flipped);
        pads.show(List.of(offer("b", 5, true)), drawer, o -> flipped.add(o.key()));
        assertEquals(List.of("b"), flipped, "told once");
        assertEquals(List.of("b"), pads.keys());
        assertEquals("b", pads.at(new Location(null, 6.9, 64.2, 1.2)));
        assertNull(pads.at(new Location(null, 7.1, 64.2, 0.5)));
        assertNull(pads.at(new Location(null, 5.5, 65.2, 0.5)));
    }
}
