package net.exylia.lib.schematic;

import org.bukkit.Material;
import org.bukkit.block.structure.Mirror;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * How a schematic is turned, flipped and recoloured as it is pasted.
 *
 * <p>Built for maps assembled from parts: one team island pasted once per team,
 * each copy turned to face the centre, every part repainted in the match's
 * theme. Immutable; every method returns a new value.
 *
 * <pre>{@code
 * PasteOptions east = PasteOptions.none()
 *         .rotate(1)                                         // a quarter turn clockwise, seen from above
 *         .remap(Map.of(Material.STONE_BRICKS, Material.SANDSTONE,
 *                       Material.STONE_BRICK_STAIRS, Material.SANDSTONE_STAIRS));
 * schematics.paste("island_a", slotCentre, east);
 *
 * // Where the part's bed (its own coordinates, relative to its origin) lands:
 * int[] bed = east.block(3, 1, -6);
 * Location bedAt = slotCentre.clone().add(bed[0], bed[1], bed[2]);
 * float facing = east.yaw(spawnYaw);
 * }</pre>
 *
 * <h2>Geometry</h2>
 * The schematic turns about the centre of its origin block, the block that
 * lands on the paste location (WorldEdit's convention, and vanilla structure
 * blocks'). The mirror is applied first, then the rotation, as vanilla does. A
 * part that should turn about its own middle is saved with its origin there.
 *
 * <p>Block states follow: stairs, doors, beds, signs, rails and every other
 * block with a direction are turned and flipped by the server's own rules
 * ({@code BlockData#mirror}, {@code BlockData#rotate}). A material swap keeps
 * every property the two blocks share (stairs keep facing, half and shape).
 *
 * <h2>What a transformed paste leaves out</h2>
 * Loose entities: a turned paste never copies them. Block entities (chests,
 * signs, banners) move with their block and keep their contents.
 *
 * @since 1.745.0
 */
public final class PasteOptions {

    private static final PasteOptions NONE = new PasteOptions(0, Mirror.NONE, Map.of());

    private final int quarterTurns;
    private final Mirror mirror;
    private final Map<Material, Material> remap;

    private PasteOptions(int quarterTurns, Mirror mirror, Map<Material, Material> remap) {
        this.quarterTurns = quarterTurns;
        this.mirror = mirror;
        this.remap = remap;
    }

    /** A paste exactly as saved: no turn, no flip, no swap. */
    public static @NotNull PasteOptions none() {
        return NONE;
    }

    /**
     * The same options, turned a number of quarter turns clockwise seen from
     * above (north becomes east). Negative values turn the other way; any
     * value is taken modulo four.
     *
     * @param quarterTurnsClockwise the total turn, replacing any set before
     * @return the new options
     */
    public @NotNull PasteOptions rotate(int quarterTurnsClockwise) {
        return new PasteOptions(Math.floorMod(quarterTurnsClockwise, 4), mirror, remap);
    }

    /**
     * The same options, flipped before turning. {@link Mirror#LEFT_RIGHT}
     * swaps north and south, {@link Mirror#FRONT_BACK} east and west, as in
     * vanilla structure blocks.
     *
     * @param mirror the flip, replacing any set before
     * @return the new options
     */
    public @NotNull PasteOptions mirror(@NotNull Mirror mirror) {
        return new PasteOptions(quarterTurns, Objects.requireNonNull(mirror, "mirror"), remap);
    }

    /**
     * The same options, with materials swapped as the blocks are placed.
     * Every state of a key is placed as its value, shared properties kept.
     *
     * @param swaps what becomes what, replacing any set before
     * @return the new options
     */
    public @NotNull PasteOptions remap(@NotNull Map<Material, Material> swaps) {
        Map<Material, Material> copy = new EnumMap<>(Material.class);
        copy.putAll(Objects.requireNonNull(swaps, "swaps"));
        copy.entrySet().removeIf(entry -> entry.getKey() == entry.getValue());
        // EnumMap keeps the declaration order, so the same swaps always print and hash alike.
        return new PasteOptions(quarterTurns, mirror, copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy));
    }

    /** Quarter turns clockwise seen from above, 0 to 3. */
    public int quarterTurns() {
        return quarterTurns;
    }

    /** The flip applied before the turn. */
    public @NotNull Mirror mirror() {
        return mirror;
    }

    /** The material swaps, empty when none. */
    public @NotNull Map<Material, Material> remap() {
        return remap;
    }

    /** Whether these options leave the schematic exactly as saved. */
    public boolean isIdentity() {
        return quarterTurns == 0 && mirror == Mirror.NONE && remap.isEmpty();
    }

    /**
     * Where a block of the schematic lands, relative to the paste location.
     *
     * @param x the block's position relative to the schematic's origin
     * @param y the block's position relative to the schematic's origin
     * @param z the block's position relative to the schematic's origin
     * @return {@code {x, y, z}} relative to the paste location
     */
    public int @NotNull [] block(int x, int y, int z) {
        if (mirror == Mirror.LEFT_RIGHT) {
            z = -z;
        } else if (mirror == Mirror.FRONT_BACK) {
            x = -x;
        }
        return switch (quarterTurns) {
            case 1 -> new int[]{-z, y, x};
            case 2 -> new int[]{-x, y, -z};
            case 3 -> new int[]{z, y, -x};
            default -> new int[]{x, y, z};
        };
    }

    /**
     * Where a point of the schematic lands, relative to the paste location: a
     * spawn, an NPC, a hologram. A block's centre ({@code x + 0.5}) lands on
     * the centre of the block {@link #block} returns.
     *
     * @param x the point relative to the schematic's origin
     * @param y the point relative to the schematic's origin
     * @param z the point relative to the schematic's origin
     * @return {@code {x, y, z}} relative to the paste location
     */
    public double @NotNull [] point(double x, double y, double z) {
        if (mirror == Mirror.LEFT_RIGHT) {
            z = 1.0 - z;
        } else if (mirror == Mirror.FRONT_BACK) {
            x = 1.0 - x;
        }
        return switch (quarterTurns) {
            case 1 -> new double[]{1.0 - z, y, x};
            case 2 -> new double[]{1.0 - x, y, 1.0 - z};
            case 3 -> new double[]{z, y, 1.0 - x};
            default -> new double[]{x, y, z};
        };
    }

    /**
     * The facing a yaw takes after the flip and the turn, in (-180, 180].
     *
     * @param yaw a yaw in the schematic, Minecraft's convention (0 faces south)
     * @return the yaw once pasted
     */
    public float yaw(float yaw) {
        float result = yaw;
        if (mirror == Mirror.LEFT_RIGHT) {
            result = 180f - result;
        } else if (mirror == Mirror.FRONT_BACK) {
            result = -result;
        }
        result += 90f * quarterTurns;
        result %= 360f;
        if (result <= -180f) {
            result += 360f;
        } else if (result > 180f) {
            result -= 360f;
        }
        return result;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PasteOptions that && quarterTurns == that.quarterTurns
                && mirror == that.mirror && remap.equals(that.remap);
    }

    @Override
    public int hashCode() {
        return Objects.hash(quarterTurns, mirror, remap);
    }

    @Override
    public String toString() {
        return "PasteOptions{turns=" + quarterTurns + ", mirror=" + mirror + ", remap=" + remap + '}';
    }
}
