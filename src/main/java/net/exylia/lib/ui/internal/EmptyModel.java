package net.exylia.lib.ui.internal;

import net.exylia.lib.platform.RequiresServer;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** A copy of an item drawn with the pack's empty model: reached only while the pack is on (1.21.4+ servers). */
@RequiresServer("1.21.4")
final class EmptyModel {

    static final NamespacedKey KEY = new NamespacedKey("exylia", "empty");

    private EmptyModel() {
    }

    static ItemStack of(ItemStack item) {
        ItemStack copy = item.clone();
        ItemMeta meta = copy.getItemMeta();
        if (meta == null) return item;
        meta.setItemModel(KEY);
        copy.setItemMeta(meta);
        return copy;
    }
}
