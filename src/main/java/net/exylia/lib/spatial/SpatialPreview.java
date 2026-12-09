package net.exylia.lib.spatial;

import net.exylia.lib.util.sequence.Sequence;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What stands in the middle of a spatial menu, on its pedestal, slowly turning: the player wearing
 * what they are choosing, an item, an effect playing for real on a mannequin, a projectile flying
 * with its trail, a mob (since 1.677.0), or nothing. Returned by
 * the menu's {@code preview}, read again on every redraw: an equal preview is left as it is, an NPC
 * whose equipment alone changed is re-dressed rather than redrawn.
 *
 * @since 1.406.0
 */
public sealed interface SpatialPreview {

    /** Nothing in the middle. */
    static @NotNull SpatialPreview none() {
        return None.NONE;
    }

    /** A body in {@code skin}'s skin, wearing what they wear now. */
    static @NotNull SpatialPreview npc(@NotNull Player skin) {
        return new Npc(skin, null);
    }

    /**
     * A body in {@code skin}'s skin, wearing {@code equipment} (slots left out are empty), so a trim or
     * a skin is tried on before it is applied.
     */
    static @NotNull SpatialPreview npc(@NotNull Player skin, @NotNull Map<EquipmentSlot, ItemStack> equipment) {
        return new Npc(skin, equipment);
    }

    /**
     * A body in {@code skin}'s skin wearing what {@code equipment} answers, read again every couple of
     * ticks while the menu is open: an animated skin or trim moves on it with no redraw of the menu.
     * Only the slots whose item changed are sent again. The supplier runs on the viewer's thread, so it
     * reads memory, never a database. Two of these with the same skin are the same preview, so the menu's
     * {@code preview} may build a fresh one on every redraw.
     *
     * @since 1.428.0
     */
    static @NotNull SpatialPreview npc(@NotNull Player skin, @NotNull Supplier<Map<EquipmentSlot, ItemStack>> equipment) {
        return new LiveNpc(skin, equipment);
    }

    /** An item on the pedestal. */
    static @NotNull SpatialPreview item(@NotNull ItemStack item) {
        return new Item(item.clone());
    }

    /**
     * A mannequin in {@code skin}'s skin with {@code sequence} playing on it again and again, for the
     * viewer alone: a kill or hit effect seen for real. {@code null} skin wears the layout's
     * {@code preview.skins} (another online player, or a vanilla default skin), and the effect's ragdoll and
     * {@code [NPC] {victim}} wear the same one.
     */
    static @NotNull SpatialPreview sequence(@NotNull Sequence sequence, @Nullable Player skin) {
        return new Effect(sequence, skin, null);
    }

    /**
     * {@link #sequence(Sequence, Player)} seen from {@code facing}: {@code AUTO} (the side that shows its motion
     * best, never the victim's back), {@code FRONT}, {@code SIDE}, {@code OTHER_SIDE} or degrees turned from the
     * front; {@code null} takes the layout's {@code preview.effect-facing}. Since 1.454.0.
     */
    static @NotNull SpatialPreview sequence(@NotNull Sequence sequence, @Nullable Player skin, @Nullable String facing) {
        return new Effect(sequence, skin, facing);
    }

    /**
     * {@link #sequence(Sequence, Player, String)} played again every {@code everyMillis}, or once each play ends
     * when that is longer: a short hit effect reads as a steady stream instead of a pause between plays.
     * 0 keeps the default pace. Since 1.611.0.
     */
    static @NotNull SpatialPreview sequence(@NotNull Sequence sequence, @Nullable Player skin, @Nullable String facing,
                                            long everyMillis) {
        return new Effect(sequence, skin, facing, Math.max(0, everyMillis));
    }

    /**
     * A body performing {@code sequence} on the pedestal, for the viewer alone: an emote or a dance. No
     * mannequin stands in for it: the performing body is the preview, so there is only ever one. An
     * endless sequence keeps going; a finite one starts again once its pieces are gone. {@code null}
     * skin wears the layout's {@code preview.skins}. Plays at the layout's {@code preview.effect-scale}.
     *
     * @since 1.428.0
     */
    static @NotNull SpatialPreview performance(@NotNull Sequence sequence, @Nullable Player skin) {
        return new Performance(sequence, skin, 0);
    }

    /**
     * Two bodies performing {@code sequence} side by side, {@code gap} blocks apart (before
     * {@code preview.effect-scale}) and turned towards each other, as a duet emote plays between two
     * players: the first in {@code skin}'s skin ({@code null} for the layout's {@code preview.skins}),
     * the partner in a body {@code preview.skins} picks. Otherwise as {@link #performance}.
     *
     * @since 1.428.0
     */
    static @NotNull SpatialPreview duet(@NotNull Sequence sequence, @Nullable Player skin, double gap) {
        return new Performance(sequence, skin, Math.max(0.1, gap));
    }

    /**
     * A projectile flying across the stage in a gentle arc into a small target on the pedestal, for the
     * viewer alone, again every couple of seconds: an arrow trail or a projectile effect seen for real.
     * {@code launch} plays where it sets off, {@code trail} wherever it is every {@code trailEveryTicks}
     * ticks, {@code impact} where it lands; each may be {@code null}. Every sequence plays at the
     * layout's {@code preview.effect-scale}, and the projectile is a display, never an entity.
     *
     * @since 1.422.0
     */
    static @NotNull SpatialPreview flight(@NotNull ItemStack projectile, @Nullable Sequence launch,
                                          @Nullable Sequence trail, int trailEveryTicks,
                                          @Nullable Sequence impact) {
        return new Flight(projectile.clone(), launch, trail, Math.max(1, trailEveryTicks), impact);
    }

    /**
     * A mob of {@code type} standing on the pedestal facing the viewer, turning its head now and then: packets only,
     * for the viewer alone, with no AI and no sound. A type that is not a living mob (or a player) is {@link #none()}.
     * Baby and variant are the type's defaults.
     *
     * @since 1.677.0
     */
    static @NotNull SpatialPreview mob(@NotNull EntityType type) {
        return type == EntityType.PLAYER || !type.isAlive() || !type.isSpawnable() ? none() : new Mob(type);
    }

    /**
     * {@link #mob(EntityType)} by name: {@code zombie}, {@code minecraft:iron_golem} or {@code IRON_GOLEM}; an unknown
     * name is {@link #none()}.
     *
     * @since 1.677.0
     */
    static @NotNull SpatialPreview mob(@Nullable String type) {
        if (type == null || type.isBlank()) return none();
        String name = type.trim().toUpperCase(java.util.Locale.ROOT);
        if (name.startsWith("MINECRAFT:")) name = name.substring("MINECRAFT:".length());
        try {
            return mob(EntityType.valueOf(name));
        } catch (IllegalArgumentException unknown) {
            return none();
        }
    }

    /**
     * A Blockbench model of {@code owner}'s on the pedestal facing the viewer, for the viewer alone, playing
     * {@code idle} in a loop and glancing about now and then: a body with no entity (see
     * {@code Models.of(owner).spawn}), sized to stand about as tall as a body there (since 1.726.0; a small pet
     * no longer shows tiny) and held on the stage's floor. A missing model, or a server that cannot draw models, shows nothing, as
     * {@link #none()}.
     *
     * @since 1.728.0
     */
    static @NotNull SpatialPreview model(@NotNull Plugin owner, @NotNull String model) {
        return model(owner, model, null, 1);
    }

    /**
     * {@link #model(Plugin, String)} playing {@code animation} in a loop ({@code null} for {@code idle}), at
     * {@code scale} times that fitted size and the layout's {@code preview.scale}.
     *
     * @since 1.728.0
     */
    static @NotNull SpatialPreview model(@NotNull Plugin owner, @NotNull String model, @Nullable String animation,
                                         double scale) {
        return model(owner, model, animation, scale, null);
    }

    /**
     * {@link #model(Plugin, String, String, double)} with {@code head} worn on the model's {@code @helmet} cube,
     * as {@code ModelInstance#equip(EquipmentSlot, ItemStack)} does on a live model ({@code null}: none).
     *
     * @since 1.728.1
     */
    static @NotNull SpatialPreview model(@NotNull Plugin owner, @NotNull String model, @Nullable String animation,
                                         double scale, @Nullable ItemStack head) {
        if (model.isBlank()) return none();
        String clip = animation == null || animation.isBlank() ? "idle" : animation.trim();
        return new ModelShown(owner, model.trim(), clip, Double.isFinite(scale) && scale > 0 ? scale : 1, head);
    }

    /** No preview. */
    enum None implements SpatialPreview { NONE }

    /** @param equipment {@code null} for what the player wears */
    record Npc(@NotNull Player skin, @Nullable Map<EquipmentSlot, ItemStack> equipment) implements SpatialPreview {
        public Npc {
            if (equipment != null) {
                Map<EquipmentSlot, ItemStack> copy = new EnumMap<>(EquipmentSlot.class);
                equipment.forEach((slot, item) -> {
                    if (item != null) copy.put(slot, item.clone());
                });
                equipment = Map.copyOf(copy);
            }
        }
    }

    record Item(@NotNull ItemStack item) implements SpatialPreview {
    }

    /** @since 1.428.0; equal by skin alone, whatever the supplier */
    record LiveNpc(@NotNull Player skin, @NotNull Supplier<Map<EquipmentSlot, ItemStack>> equipment)
            implements SpatialPreview {

        @Override
        public boolean equals(Object other) {
            return other instanceof LiveNpc that && skin.equals(that.skin);
        }

        @Override
        public int hashCode() {
            return skin.hashCode();
        }
    }

    /** @param gap {@code 0} for one body, else how far apart a duet's two stand; @since 1.428.0 */
    record Performance(@NotNull Sequence sequence, @Nullable Player skin, double gap) implements SpatialPreview {

        public boolean isDuet() {
            return gap > 0;
        }
    }

    /** @since 1.422.0 */
    record Flight(@NotNull ItemStack projectile, @Nullable Sequence launch, @Nullable Sequence trail,
                  int trailEveryTicks, @Nullable Sequence impact) implements SpatialPreview {
    }

    /** @since 1.677.0 */
    record Mob(@NotNull EntityType type) implements SpatialPreview {
    }

    /** @since 1.728.0; equal by plugin, model, animation and scale, so an unchanged one is never restaged */
    record ModelShown(@NotNull Plugin owner, @NotNull String model, @NotNull String animation, double scale,
                      @Nullable ItemStack head) implements SpatialPreview {
        /** The shape this record had before 1.728.1: no hat. */
        public ModelShown(@NotNull Plugin owner, @NotNull String model, @NotNull String animation, double scale) {
            this(owner, model, animation, scale, null);
        }
    }

    /** {@code everyMillis}: how often it plays again, never cutting a play short; 0 for the default pace. */
    record Effect(@NotNull Sequence sequence, @Nullable Player skin, @Nullable String facing, long everyMillis)
            implements SpatialPreview {
        /** An effect seen as the layout says: the shape this record had before 1.454.0. */
        public Effect(@NotNull Sequence sequence, @Nullable Player skin) {
            this(sequence, skin, null, 0);
        }

        /** The shape this record had before 1.611.0: the default pace. */
        public Effect(@NotNull Sequence sequence, @Nullable Player skin, @Nullable String facing) {
            this(sequence, skin, facing, 0);
        }
    }
}
