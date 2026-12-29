package net.exylia.lib.replay.internal;

import io.papermc.paper.datacomponent.DataComponentType;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerTest {

    private final boolean before = Sampler.componentsForTests();

    @AfterEach
    void restore() {
        Sampler.componentsForTests(before);
    }

    /**
     * A similar item never reaches the comparison without durability: that one copies both items' data, and with
     * data components it is asked of every slot of everybody once a second. Here it would also have to name a data
     * component type, which needs a server: reaching it turns the component comparison off.
     */
    @Test
    void similarItemsAreAlikeWithoutTheCopyingComparison() {
        Sampler.componentsForTests(true);
        AtomicInteger copied = new AtomicInteger();
        Item now = new Item(true, copied);
        Item recorded = new Item(true, copied);

        assertTrue(Sampler.looksAlike(now, recorded));
        assertTrue(Sampler.sameLook(now, recorded, true));
        assertEquals(0, copied.get());
        assertTrue(Sampler.componentsForTests(), "the data component comparison was reached");
    }

    @Test
    void similarItemsAreAlikeOnAServerWithoutDataComponents() {
        Sampler.componentsForTests(false);
        AtomicInteger copied = new AtomicInteger();

        assertTrue(Sampler.looksAlike(new Item(true, copied), new Item(true, copied)));
        assertEquals(0, copied.get());
    }

    /** An item that exists without a server: similar or not, and counting the comparisons that copy. */
    private static final class Item extends ItemStack {
        private final boolean similar;
        private final AtomicInteger copied;

        Item(boolean similar, AtomicInteger copied) {
            super();
            this.similar = similar;
            this.copied = copied;
        }

        @Override
        public boolean isSimilar(ItemStack other) {
            return similar;
        }

        @Override
        public boolean matchesWithoutData(@NotNull ItemStack item, @NotNull Set<DataComponentType> exclude,
                                          boolean ignoreCount) {
            copied.incrementAndGet();
            return true;
        }

        @Override
        public @NotNull org.bukkit.Material getType() {
            return org.bukkit.Material.STONE;
        }
    }
}
