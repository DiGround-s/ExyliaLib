package net.exylia.lib.kits.internal;

import net.exylia.lib.util.editor.Loadout;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Puts a kit into an inventory, or works out whether it would go.
 *
 * <p>Lifted from ExyliaSurvivalCore's kit service. One routine for both, so
 * what the check promises is what the claim does: with {@code apply} false
 * nothing is touched, the placement runs against copies and a scratch
 * inventory.
 *
 * <p>Each stack goes where the loadout says first (a helmet on the head, the
 * fourth hotbar item in the fourth hotbar slot), and only when that place is
 * taken does it fall back to anywhere it fits, stacking with what is there.
 * Call it on the player's thread.
 */
@ApiStatus.Internal
public final class KitDelivery {

    private KitDelivery() {
    }

    /**
     * @param inventory  whose inventory
     * @param loadout    what to hand over, in {@link Loadout} order
     * @param equipArmor whether armour is worn when its slot is free, rather
     *                   than carried
     * @param apply      whether to actually give it
     * @return what there was no room for, in the order it was meant to arrive
     */
    public static @NotNull List<ItemStack> deliver(@NotNull PlayerInventory inventory,
                                                   @NotNull List<ItemStack> loadout,
                                                   boolean equipArmor, boolean apply) {
        // 36 slots: the hotbar is 0-8 and the rest is the three rows above it.
        ItemStack[] storage = inventory.getStorageContents();
        ItemStack[] armor = inventory.getArmorContents();
        ItemStack offhand = inventory.getItemInOffHand();
        List<ItemStack> spare = new ArrayList<>();

        for (int index = 0; index < loadout.size() && index < Loadout.SIZE; index++) {
            ItemStack item = Loadout.at(loadout, index);
            Loadout.Part part = Loadout.partOf(index);
            if (item == null || part == null) continue;
            ItemStack copy = item.clone();
            switch (part) {
                // getArmorContents is boots first and helmet last.
                case HELMET, CHESTPLATE, LEGGINGS, BOOTS -> {
                    int slot = 3 - part.ordinal();
                    if (equipArmor && isEmpty(armor[slot])) armor[slot] = copy;
                    else spare.add(copy);
                }
                case OFFHAND -> {
                    if (isEmpty(offhand)) offhand = copy;
                    else spare.add(copy);
                }
                case STORAGE -> place(storage, 9 + Loadout.offsetIn(index), copy, spare);
                case HOTBAR -> place(storage, Loadout.offsetIn(index), copy, spare);
            }
        }

        // Merging partial stacks is Bukkit's own arithmetic, so the rest goes
        // through a scratch inventory rather than a hand-written copy of it.
        Inventory scratch = Bukkit.createInventory(null, storage.length);
        scratch.setContents(storage);
        List<ItemStack> overflow = new ArrayList<>(scratch.addItem(spare.toArray(new ItemStack[0])).values());

        if (apply) {
            inventory.setStorageContents(scratch.getContents());
            inventory.setArmorContents(armor);
            inventory.setItemInOffHand(offhand);
        }
        return overflow;
    }

    private static void place(ItemStack[] storage, int slot, ItemStack item, List<ItemStack> spare) {
        if (slot < 0 || slot >= storage.length || !isEmpty(storage[slot])) {
            spare.add(item);
            return;
        }
        storage[slot] = item;
    }

    private static boolean isEmpty(@Nullable ItemStack item) {
        return item == null || item.getType().isAir();
    }
}
