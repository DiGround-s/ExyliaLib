package net.exylia.lib.replay.internal;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AppearanceTest {

    /** Every pearl thrown is a new actor: its item is written out once per kind, not once per throw. */
    @Test
    void anEqualItemIsWrittenOnce() {
        AtomicInteger written = new AtomicInteger();
        String kind = "pearl-" + System.nanoTime();

        byte[] first = Appearance.itemBytes(new Item(kind, written));
        byte[] again = Appearance.itemBytes(new Item(kind, written));

        assertEquals(1, written.get());
        assertArrayEquals(first, again);
        assertArrayEquals(kind.getBytes(StandardCharsets.UTF_8), again);
    }

    @Test
    void anotherItemIsWrittenAsItself() {
        AtomicInteger written = new AtomicInteger();
        String kind = "potion-" + System.nanoTime();

        Appearance.itemBytes(new Item(kind, written));
        byte[] other = Appearance.itemBytes(new Item(kind + "-strong", written));

        assertEquals(2, written.get());
        assertArrayEquals((kind + "-strong").getBytes(StandardCharsets.UTF_8), other);
    }

    /** A dropped stack hands over the entity's own item, which changes as it merges: what is kept is a copy. */
    @Test
    void anItemChangedAfterwardsIsNotTakenForTheOneWritten() {
        AtomicInteger written = new AtomicInteger();
        String kind = "stack-" + System.nanoTime();
        Item live = new Item(kind, written);

        Appearance.itemBytes(live);
        live.name = kind + "-merged";
        byte[] merged = Appearance.itemBytes(live);

        assertEquals(2, written.get());
        assertArrayEquals((kind + "-merged").getBytes(StandardCharsets.UTF_8), merged);
    }

    /** An item that exists without a server, written out as its name. */
    private static final class Item extends ItemStack {
        String name;
        private final AtomicInteger written;

        Item(String name, AtomicInteger written) {
            super();
            this.name = name;
            this.written = written;
        }

        @Override
        public byte @NotNull [] serializeAsBytes() {
            written.incrementAndGet();
            return name.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public @NotNull ItemStack clone() {
            return new Item(name, written);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Item item && item.name.equals(name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name);
        }
    }
}
