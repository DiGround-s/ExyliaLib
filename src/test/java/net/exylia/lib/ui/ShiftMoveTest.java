package net.exylia.lib.ui;

import net.exylia.lib.FakeServer;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** A shift-click from below lands in input slots only, never on a button. */
class ShiftMoveTest {

    @BeforeEach
    void setUp() {
        FakeServer.install();
    }

    /** A stack with nothing behind it: {@code new ItemStack(...)} needs a real server. */
    private static final class Stack extends ItemStack {
        private final Material type;
        private int amount;

        Stack(Material type, int amount) {
            this.type = type;
            this.amount = amount;
        }

        @Override public Material getType() { return type; }
        @Override public int getAmount() { return amount; }
        @Override public void setAmount(int amount) { this.amount = amount; }
        @Override public int getMaxStackSize() { return 64; }
        @Override public boolean isEmpty() { return amount <= 0; }
        @Override public boolean isSimilar(ItemStack other) { return other != null && other.getType() == type; }
        @Override public ItemStack clone() { return new Stack(type, amount); }
    }

    private static Inventory window(ItemStack[] contents) {
        return (Inventory) Proxy.newProxyInstance(Inventory.class.getClassLoader(),
                new Class<?>[] {Inventory.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getItem" -> contents[(int) args[0]];
                    case "setItem" -> {
                        contents[(int) args[0]] = (ItemStack) args[1];
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    @DisplayName("a matching button is never topped up and an empty button slot is never filled")
    void onlyInputSlots() {
        ItemStack[] contents = new ItemStack[27];
        Stack button = new Stack(Material.DIAMOND, 1);
        contents[4] = button;
        contents[13] = new Stack(Material.DIAMOND, 60);

        ItemStack left = ClickPolicy.moveIntoInputs(window(contents), new Stack(Material.DIAMOND, 10), Set.of(13, 15));

        assertNull(left);
        assertSame(button, contents[4]);
        assertEquals(1, button.getAmount());
        assertEquals(64, contents[13].getAmount());
        assertEquals(6, contents[15].getAmount());
        assertNull(contents[0]);
    }

    @Test
    @DisplayName("what does not fit stays with the player")
    void leftoverStays() {
        ItemStack[] contents = new ItemStack[27];
        contents[13] = new Stack(Material.STONE, 64);

        ItemStack left = ClickPolicy.moveIntoInputs(window(contents), new Stack(Material.DIRT, 5), Set.of(13));

        assertEquals(5, left.getAmount());
    }
}
