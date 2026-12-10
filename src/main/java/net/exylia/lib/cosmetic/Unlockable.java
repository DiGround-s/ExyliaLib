package net.exylia.lib.cosmetic;

import org.jetbrains.annotations.NotNull;

/**
 * One thing a player can unlock, as its plugin lists it in {@link Unlockables}.
 *
 * @param kind the kind's id ({@code killeffect})
 * @param id   the thing's id within its kind ({@code lightning})
 * @param name its display name, MiniMessage and palette tokens allowed
 * @param icon a material name for menus that draw it as an item ({@code BLAZE_POWDER})
 * @since 1.738.0
 */
public record Unlockable(@NotNull String kind, @NotNull String id, @NotNull String name, @NotNull String icon) {

    /** The reference that names it: {@code <kind>:<id>}. */
    public @NotNull String reference() {
        return kind + ":" + id;
    }
}
