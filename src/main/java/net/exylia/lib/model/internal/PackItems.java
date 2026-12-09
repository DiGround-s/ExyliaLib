package net.exylia.lib.model.internal;

import net.exylia.lib.platform.RequiresServer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** The item a resource-pack piece is drawn as: reached only after {@code Features.itemModel()} said yes. */
@RequiresServer("1.21.4")
final class PackItems {

    private PackItems() {
    }

    static ItemStack of(String itemModel) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        meta.setItemModel(NamespacedKey.fromString(itemModel));
        item.setItemMeta(meta);
        return item;
    }
}
