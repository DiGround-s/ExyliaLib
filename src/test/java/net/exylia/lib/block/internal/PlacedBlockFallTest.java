package net.exylia.lib.block.internal;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A placed gravity block keeps its mark through the fall. */
class PlacedBlockFallTest {

    private static PersistentDataContainer container() {
        Map<NamespacedKey, Object> values = new HashMap<>();
        return (PersistentDataContainer) Proxy.newProxyInstance(PersistentDataContainer.class.getClassLoader(),
                new Class<?>[]{PersistentDataContainer.class}, (p, m, a) -> switch (m.getName()) {
                    case "get" -> values.get(a[0]);
                    case "set" -> values.put((NamespacedKey) a[0], a[2]);
                    case "remove" -> values.remove(a[0]);
                    case "has" -> values.containsKey(a[0]);
                    default -> null;
                });
    }

    private static Block block(PersistentDataContainer chunkData, int y, Material[] type) {
        Chunk chunk = (Chunk) Proxy.newProxyInstance(Chunk.class.getClassLoader(), new Class<?>[]{Chunk.class},
                (p, m, a) -> m.getName().equals("getPersistentDataContainer") ? chunkData : null);
        return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
                (p, m, a) -> switch (m.getName()) {
                    case "getChunk" -> chunk;
                    case "getType" -> type[0];
                    case "getX", "getZ" -> 0;
                    case "getY" -> y;
                    default -> null;
                });
    }

    private static BlockData data(Material material) {
        return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), new Class<?>[]{BlockData.class},
                (p, m, a) -> m.getName().equals("getMaterial") ? material : null);
    }

    private static void setKey(NamespacedKey value) throws Exception {
        Field field = PlacedBlockTracker.class.getDeclaredField("key");
        field.setAccessible(true);
        field.set(null, value);
    }

    @AfterEach
    void reset() throws Exception {
        PlacedBlockTracker.release("fall-test");
        setKey(null);
    }

    @Test
    void placedSandLandsStillPlaced() throws Exception {
        setKey(new NamespacedKey("exylialib", "placed_blocks"));
        PlacedBlockTracker.track("fall-test", List.of(Material.SAND));
        PersistentDataContainer chunkData = container();
        Block start = block(chunkData, 70, new Material[]{Material.SAND});
        Block below = block(chunkData, 69, new Material[]{Material.AIR});
        PersistentDataContainer entityData = container();
        FallingBlock falling = (FallingBlock) Proxy.newProxyInstance(FallingBlock.class.getClassLoader(),
                new Class<?>[]{FallingBlock.class},
                (p, m, a) -> m.getName().equals("getPersistentDataContainer") ? entityData : null);

        java.lang.reflect.Method change = PlacedBlockTracker.class.getDeclaredMethod("change", Block.class, boolean.class);
        change.setAccessible(true);
        change.invoke(null, start, true);
        assertTrue(PlacedBlockTracker.placed(start));

        PlacedBlockTracker tracker = (PlacedBlockTracker) unsafeInstance();
        tracker.onEntityChange(new EntityChangeBlockEvent(falling, start, data(Material.AIR)));
        assertFalse(PlacedBlockTracker.placed(start), "the empty spot forgets it");
        tracker.onEntityChange(new EntityChangeBlockEvent(falling, below, data(Material.SAND)));
        assertTrue(PlacedBlockTracker.placed(below), "where it lands is still placed");
    }

    /** The listener without its constructor, which needs a running server. */
    private static Object unsafeInstance() throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return ((sun.misc.Unsafe) field.get(null)).allocateInstance(PlacedBlockTracker.class);
    }
}
