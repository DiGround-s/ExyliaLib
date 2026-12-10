package net.exylia.lib.api.enchants;

import net.exylia.lib.api.ExyliaAPI;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;

/**
 * ExyliaEnchants: its catalogue, and two hooks for a plugin that owns an item's enchants itself
 * (a prison core's bound pickaxe, levelled from its own database).
 *
 * <pre>{@code
 * EnchantsService enchants = ExyliaAPI.require(EnchantsService.class);
 * // levels live in my database, not on the item
 * enchants.registerLevelSource(plugin, (holder, item, id) -> isBoundPickaxe(item)
 *         ? OptionalInt.of(levels.get(holder.getUniqueId(), id)) : OptionalInt.empty());
 * // abilities may call my effects: "- prison:currency: { currency: tokens, amount: level * 2 }"
 * enchants.registerEffect(plugin, "prison:currency", call ->
 *         tokens.give(call.holder(), call.number("amount", 0)));
 * }</pre>
 *
 * <p>Registered with Bukkit's {@link org.bukkit.plugin.ServicesManager} when ExyliaEnchants
 * enables; reach it through {@link ExyliaAPI#get(Class)}. Everything registered here by a plugin
 * is dropped when that plugin disables.
 *
 * @since 3.13.0
 */
public interface EnchantsService {

    /** Every enchant the server knows, live or not, in file order. */
    @NotNull List<EnchantInfo> enchants();

    /** One enchant by id ({@code explosive_prison}), empty when the server has none of that id. */
    @NotNull Optional<EnchantInfo> enchant(@NotNull String id);

    /**
     * Lets a plugin answer the level of an enchant on an item.
     *
     * <p>When a source answers for an item, the engine uses that level instead of the one the item
     * carries (a level of 0 or less: the enchant is off), so levels may live in the owner's
     * database and go past the 255 an item can store. The item needs to carry nothing. Sources are
     * asked in registration order; the first answer wins. Enchanting tables, anvils, books and
     * the item's own tooltip are untouched: only the ability engine reads sources.
     *
     * <p>Asked on the holder's thread for every enchant active in each equipped slot, each time
     * the equipment is read again (join, slot change, inventory close, {@link #refresh}): answer
     * from memory, never a database.
     *
     * @param owner  dropped when this plugin disables
     * @param source the levels
     */
    void registerLevelSource(@NotNull Plugin owner, @NotNull LevelSource source);

    /**
     * Implements an effect abilities can name ({@code - prison:clear: { shape: layer }}).
     *
     * <p>Use a namespaced id ({@code <namespace>:<name>}, lower case) so it can never meet a
     * built-in effect. An ability naming an id nobody registered does nothing and is logged once.
     * Replaces an earlier registration of the same id.
     *
     * @param owner  dropped when this plugin disables
     * @param id     the key abilities write under {@code effects:}
     * @param effect what it does, on the holder's thread
     */
    void registerEffect(@NotNull Plugin owner, @NotNull String id, @NotNull EnchantEffect effect);

    /**
     * Reads a player's equipment and levels again, now. Call after a level a {@link LevelSource}
     * answers changed (an upgrade bought), on the player's thread.
     */
    void refresh(@NotNull Player player);

    /** The highest level of an enchant the engine sees on the player right now, sources included; 0 for none. */
    int level(@NotNull Player player, @NotNull String id);
}
