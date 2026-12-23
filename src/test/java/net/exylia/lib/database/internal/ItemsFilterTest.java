package net.exylia.lib.database.internal;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Inventory columns read the shapes items are written in, and nothing else. */
class ItemsFilterTest {

    private static Object roundTrip(Object value) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            in.setObjectInputFilter(Codecs.ITEMS_FILTER);
            return in.readObject();
        }
    }

    @Test
    void itemShapedDataStillReads() throws Exception {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("display-name", "{\"text\":\"Sword\"}");
        meta.put("enchants", Map.of("SHARPNESS", 5));
        meta.put("lore", new ArrayList<>(List.of("a", "b")));
        meta.put("custom", new byte[]{1, 2, 3});
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("v", 3953);
        item.put("type", "DIAMOND_SWORD");
        item.put("amount", 1);
        item.put("price", BigDecimal.TEN);
        item.put("meta", meta);
        item.put("guava", com.google.common.collect.ImmutableMap.of("k", List.of(1.5, true)));

        @SuppressWarnings("unchecked")
        Map<String, Object> back = (Map<String, Object>) roundTrip(item);
        assertEquals("DIAMOND_SWORD", back.get("type"));
        assertEquals(item.get("guava"), back.get("guava"));
    }

    @Test
    void anythingElseIsRefused() {
        assertThrows(InvalidClassException.class,
                () -> roundTrip(new java.net.URL("http://example.invalid/")));
        assertThrows(InvalidClassException.class,
                () -> roundTrip(new java.util.concurrent.atomic.AtomicLong(1)));
    }

    /** A failed write must fail: answering null blanked the items the row already held. */
    @Test
    void itemsThatCannotBeWrittenFailTheWrite() {
        assertThrows(IllegalStateException.class, () -> Codecs.builtIn(org.bukkit.inventory.ItemStack[].class)
                .encode(new org.bukkit.inventory.ItemStack[]{new Broken()}));
    }

    private static final class Broken extends org.bukkit.inventory.ItemStack {
        Broken() {
            super();
        }

        @Override
        public Map<String, Object> serialize() {
            throw new IllegalStateException("broken item");
        }
    }
}
