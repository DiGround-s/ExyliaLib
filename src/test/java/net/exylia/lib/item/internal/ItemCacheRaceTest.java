package net.exylia.lib.item.internal;

import net.exylia.lib.item.Item;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ItemCacheRaceTest {

    private static final class Stack extends ItemStack {
        @Override
        public ItemStack clone() {
            return this;
        }
    }

    @Test
    @DisplayName("an item finished after everything was forgotten is not remembered")
    void lateItem() {
        Item pane = Item.of("GRAY_STAINED_GLASS_PANE").name("late").build();
        var before = ItemCache.current();
        ItemCache.invalidateAll();
        ItemCache.put(before, pane, new Stack());
        assertNull(ItemCache.get(ItemCache.current(), pane));

        ItemCache.put(ItemCache.current(), pane, new Stack());
        assertNotNull(ItemCache.get(ItemCache.current(), pane));
    }
}
