package net.exylia.lib.api.enchants;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.OptionalInt;

/**
 * Where a plugin keeps the enchant levels of items it owns. See
 * {@link EnchantsService#registerLevelSource}.
 *
 * @since 3.13.0
 */
@FunctionalInterface
public interface LevelSource {

    /**
     * @param holder    who holds it
     * @param item      the equipped item, never air
     * @param enchantId the enchant's id ({@code token_finder})
     * @return the level to use instead of the item's own, or empty when this source does not own the item
     */
    @NotNull OptionalInt level(@NotNull Player holder, @NotNull ItemStack item, @NotNull String enchantId);
}
