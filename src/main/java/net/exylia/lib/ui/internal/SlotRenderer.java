package net.exylia.lib.ui.internal;

import net.exylia.lib.item.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.Set;

/** Builds what a slot shows: {@code PluginItems#renderIcon}, or a stand-in where no server can build an item. */
@FunctionalInterface
interface SlotRenderer {

    ItemStack render(Item item, Player viewer, Map<String, String> values, Set<String> formatted, Set<String> verbatim);
}
