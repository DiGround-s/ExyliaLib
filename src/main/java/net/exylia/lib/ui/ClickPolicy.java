package net.exylia.lib.ui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.TreeSet;

/**
 * What to do with a click, decided before anything is run.
 *
 * <p>The security boundary of the menu system, kept apart from the listener so
 * it can be reasoned about and tested on its own. Every case here is a way a
 * player takes an item out of a menu that was not meant to give them one, and
 * each has been a real duplication bug in some plugin or other.
 *
 * <p>Nothing in here reads the item the client claims to have clicked. A packet
 * carries a slot number and a click type; the server already knows what it drew.
 *
 * @since 1.22.0
 */
public final class ClickPolicy {

    private ClickPolicy() {
    }

    /** What should happen to a click. */
    public enum Decision {
        /** Cancel it and run whatever the slot is bound to. */
        BUTTON,
        /** Leave it alone: the slot belongs to the player. */
        ALLOW,
        /** Cancel it and do nothing else. */
        CANCEL,
        /** Not our window. */
        IGNORE
    }

    /**
     * Decides what a click means.
     *
     * <p>Kept for callers written before double-clicks were refused; it decides
     * as though the click were an ordinary one.
     *
     * @param ours       whether the top inventory is a menu of ours
     * @param inTop      whether the click landed in the top inventory
     * @param shiftClick whether it was a shift-click
     * @param rawSlot    the slot, as the client numbered it
     * @param inputSlots the slots the menu lets the player use
     * @return what to do
     */
    public static @NotNull Decision decide(boolean ours, boolean inTop, boolean shiftClick,
                                           int rawSlot, @NotNull Set<Integer> inputSlots) {
        return decide(ours, inTop, shiftClick, false, rawSlot, inputSlots);
    }

    /**
     * Decides what a click means.
     *
     * @param ours        whether the top inventory is a menu of ours
     * @param inTop       whether the click landed in the top inventory
     * @param shiftClick  whether it was a shift-click
     * @param doubleClick whether it was a double-click
     * @param rawSlot     the slot, as the client numbered it
     * @param inputSlots  the slots the menu lets the player use
     * @return what to do
     * @since 1.84.4
     */
    public static @NotNull Decision decide(boolean ours, boolean inTop, boolean shiftClick,
                                           boolean doubleClick, int rawSlot,
                                           @NotNull Set<Integer> inputSlots) {
        if (!ours) {
            return Decision.IGNORE;
        }
        // A double-click is collect-to-cursor, and it sweeps every matching
        // stack in both inventories - the menu's buttons included. Holding one
        // ender eye and double-clicking it in your own inventory is enough to
        // pull a copy of every ender-eye button out of the window above. It is
        // refused wherever it lands, which is also the only click a player
        // makes without meaning to.
        if (doubleClick) {
            return Decision.CANCEL;
        }
        if (!inTop) {
            // A shift-click from below throws the item upwards, so it is a
            // click on the menu even though the clicked inventory is not. This
            // is the one every plugin forgets, and the one that duplicates
            // items into a menu that then closes.
            if (shiftClick) {
                return inputSlots.isEmpty() ? Decision.CANCEL : Decision.ALLOW;
            }
            // Their own inventory, ordinary click. Not our business.
            return Decision.ALLOW;
        }
        if (inputSlots.contains(rawSlot)) {
            return Decision.ALLOW;
        }
        return Decision.BUTTON;
    }

    /**
     * Moves a shift-clicked stack from below into the menu's input slots only.
     *
     * <p>{@link #decide} answers {@link Decision#ALLOW} for a shift-click from
     * below into a menu with input slots, but the server would pick the
     * destination itself: it merges into a button of the same item or lands in
     * an empty button slot, and the next redraw deletes it. Cancel the click
     * and call this instead; set the clicked slot to what it returns.
     *
     * @param top        the menu's inventory
     * @param moving     the stack the player shift-clicked
     * @param inputSlots the slots the menu lets the player use
     * @return what did not fit, or {@code null} when all of it moved
     * @since 1.785.0
     */
    public static @Nullable ItemStack moveIntoInputs(@NotNull Inventory top, @NotNull ItemStack moving,
                                                     @NotNull Set<Integer> inputSlots) {
        ItemStack left = moving.clone();
        Set<Integer> slots = new TreeSet<>(inputSlots);
        // Topping up a matching stack first, then the first empty slot, as a
        // vanilla shift-click does.
        for (int slot : slots) {
            ItemStack there = top.getItem(slot);
            if (there == null || there.isEmpty() || !there.isSimilar(left)) continue;
            int moved = Math.min(there.getMaxStackSize() - there.getAmount(), left.getAmount());
            if (moved <= 0) continue;
            there.setAmount(there.getAmount() + moved);
            top.setItem(slot, there);
            left.setAmount(left.getAmount() - moved);
            if (left.getAmount() <= 0) return null;
        }
        for (int slot : slots) {
            ItemStack there = top.getItem(slot);
            if (there != null && !there.isEmpty()) continue;
            top.setItem(slot, left);
            return null;
        }
        return left;
    }

    /**
     * Whether a drag should be refused.
     *
     * <p>A drag touches several slots at once, so it is allowed only when every
     * slot it lands on belongs to the player. Anything else would let somebody
     * paint an item across a row of buttons.
     *
     * @param topSize    how many slots the menu has
     * @param touched    the slots the drag covers
     * @param inputSlots the slots the menu lets the player use
     * @return whether to cancel it
     */
    public static boolean refuseDrag(int topSize, @NotNull Iterable<Integer> touched,
                                     @NotNull Set<Integer> inputSlots) {
        for (int slot : touched) {
            if (slot < topSize && !inputSlots.contains(slot)) {
                return true;
            }
        }
        return false;
    }
}
