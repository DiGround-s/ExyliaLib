package net.exylia.lib.api.enchants;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * One proc of an {@link EnchantEffect}.
 *
 * <p>{@code params} holds what the ability wrote on the effect's line, evaluated for this proc:
 * a number or a formula of {@code level} ({@code amount: 5 + level * 2}) arrives as a
 * {@link Double}, anything else as its text ({@code shape: layer}). A line with a single value
 * ({@code - prison:reward: key}) arrives under {@code value}.
 *
 * @param holder  who holds the enchant
 * @param enchant the enchant's id
 * @param level   its level, as the engine sees it (a {@link LevelSource}'s answer included)
 * @param block   the block the trigger is about (the broken one), or {@code null}
 * @param item    the item the enchant is on, or {@code null} when it comes from no item
 * @param params  the evaluated parameters
 * @since 3.13.0
 */
public record EffectCall(@NotNull Player holder, @NotNull String enchant, int level, @Nullable Block block,
                         @Nullable ItemStack item, @NotNull Map<String, Object> params) {

    /** A parameter as text, or the fallback when absent. */
    public @NotNull String string(@NotNull String key, @NotNull String fallback) {
        Object value = params.get(key);
        return value == null ? fallback : value instanceof Double number && number == Math.rint(number)
                ? Long.toString(number.longValue()) : value.toString();
    }

    /** A parameter as a number, or the fallback when absent or not a number. */
    public double number(@NotNull String key, double fallback) {
        return params.get(key) instanceof Double number ? number : fallback;
    }
}
