package net.exylia.lib.kits;

import net.exylia.lib.util.Effects;
import net.exylia.lib.util.editor.Loadout;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * A kit: what it hands over and who may claim it how often.
 *
 * <p>Immutable; every {@code with...} answers a new kit.
 *
 * @param id          the kit's id, which also keys its cooldown and every
 *                    player's layout of it
 * @param name        what players read, in Exylia text notation
 * @param items       armour, offhand, storage and hotbar in {@link Loadout} order;
 *                    {@code null} entries are empty positions
 * @param effects     potion effects applied on claim
 * @param icon        what a menu draws it as; {@code null} draws a chest
 * @param permission  needed to claim it; blank for everyone
 * @param cooldown    between two claims; zero for none
 * @param oneTime     whether a player claims it once and never again
 * @param equipArmor  whether armour goes on the body (when that slot is free)
 *                    rather than into the inventory
 * @since 1.768.0
 */
public record Kit(@NotNull String id,
                  @NotNull String name,
                  @NotNull List<ItemStack> items,
                  @NotNull List<Effects.ParsedEffect> effects,
                  @Nullable ItemStack icon,
                  @NotNull String permission,
                  @NotNull Duration cooldown,
                  boolean oneTime,
                  boolean equipArmor) {

    public Kit {
        Objects.requireNonNull(id, "id");
        name = name == null ? id : name;
        items = Collections.unmodifiableList(Loadout.trim(items == null ? List.of() : new ArrayList<>(items)));
        effects = effects == null ? List.of() : List.copyOf(effects);
        permission = permission == null ? "" : permission.trim();
        cooldown = cooldown == null || cooldown.isNegative() ? Duration.ZERO : cooldown;
    }

    /**
     * A kit holding these items, named after its id, for everyone, with no
     * cooldown, no effects and its armour worn.
     *
     * @param id    the id
     * @param items the items, in {@link Loadout} order
     * @return the kit
     */
    public static @NotNull Kit of(@NotNull String id, @NotNull List<ItemStack> items) {
        return new Kit(id, id, items, List.of(), null, "", Duration.ZERO, false, true);
    }

    public @NotNull Kit withName(@NotNull String value) {
        return new Kit(id, value, items, effects, icon, permission, cooldown, oneTime, equipArmor);
    }

    public @NotNull Kit withItems(@NotNull List<ItemStack> value) {
        return new Kit(id, name, value, effects, icon, permission, cooldown, oneTime, equipArmor);
    }

    public @NotNull Kit withEffects(@NotNull List<Effects.ParsedEffect> value) {
        return new Kit(id, name, items, value, icon, permission, cooldown, oneTime, equipArmor);
    }

    public @NotNull Kit withIcon(@Nullable ItemStack value) {
        return new Kit(id, name, items, effects, value, permission, cooldown, oneTime, equipArmor);
    }

    public @NotNull Kit withPermission(@NotNull String value) {
        return new Kit(id, name, items, effects, icon, value, cooldown, oneTime, equipArmor);
    }

    public @NotNull Kit withCooldown(@NotNull Duration value) {
        return new Kit(id, name, items, effects, icon, permission, value, oneTime, equipArmor);
    }

    public @NotNull Kit withOneTime(boolean value) {
        return new Kit(id, name, items, effects, icon, permission, cooldown, value, equipArmor);
    }

    public @NotNull Kit withEquipArmor(boolean value) {
        return new Kit(id, name, items, effects, icon, permission, cooldown, oneTime, value);
    }
}
