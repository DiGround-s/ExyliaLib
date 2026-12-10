package net.exylia.lib.block.fill;

import net.exylia.lib.schematic.BlockSource;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompositionTest {

    private static BlockData block(String name) {
        return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), new Class<?>[]{BlockData.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "toString", "getAsString" -> name;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    @Test
    void sharesFollowWeights() {
        BlockData stone = block("stone");
        BlockData coal = block("coal");
        Composition composition = Composition.builder().add(stone, 70).add(coal, 30).add(block("none"), 0).build();
        Map<BlockData, Double> shares = composition.shares();
        assertEquals(2, shares.size());
        assertEquals(0.7, shares.get(stone), 1e-9);

        BlockSource source = composition.roll(42);
        Map<BlockData, Integer> counts = new HashMap<>();
        for (int x = 0; x < 100; x++) for (int z = 0; z < 100; z++) counts.merge(source.at(x, 10, z), 1, Integer::sum);
        assertEquals(0.7, counts.get(stone) / 10000.0, 0.02);
        // Same seed and position, same block, from any thread.
        assertSame(source.at(5, 6, 7), composition.roll(42).at(5, 6, 7));
    }

    @Test
    void boxNumbersRoundTrip() {
        FillBox box = FillBox.of(10, 60, -5, -3, 40, 7);
        assertEquals(14 * 21 * 13, box.volume());
        for (int i = 0; i < box.volume(); i += 97) {
            assertEquals(i, box.index(box.x(i), box.y(i), box.z(i)));
        }
        assertEquals(-1, box.index(11, 50, 0));
        assertTrue(Composition.unit(1, 2, 3, 4) < 1.0);
    }
}
