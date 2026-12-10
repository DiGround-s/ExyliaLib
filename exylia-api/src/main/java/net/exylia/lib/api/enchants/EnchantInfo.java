package net.exylia.lib.api.enchants;

import org.jetbrains.annotations.NotNull;

/**
 * One enchant of the catalogue, enough to draw its card.
 *
 * @param id          {@code explosive_prison}; the native key is {@code exyliaenchants:<id>}
 * @param name        display name in the server's language, plain text
 * @param description one sentence in the server's language, plain text, may be empty
 * @param maxLevel    the highest level; above 255 only a {@link LevelSource} can supply it
 * @param family      the file it comes from: {@code melee}, {@code tools}, {@code prison}...
 * @param rarity      {@code common}, {@code rare}, {@code epic}, {@code legendary} or {@code curse}
 * @param icon        a material name for menus ({@code TNT})
 * @param live        whether the engine runs it on this server (enabled, allowed by the preset)
 * @since 3.13.0
 */
public record EnchantInfo(@NotNull String id, @NotNull String name, @NotNull String description, int maxLevel,
                          @NotNull String family, @NotNull String rarity, @NotNull String icon, boolean live) {
}
