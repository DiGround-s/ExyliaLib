package net.exylia.lib.model.internal;

import net.exylia.lib.ragdoll.internal.SkinCubes;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * What one cube is drawn with, decided once as the file is read.
 *
 * @param kind     how it is drawn
 * @param material the block or item; for a head, the block it is drawn as
 *                 until its texture is ready, and for ever on a server that
 *                 cannot reach Exylia Skins
 * @param head     its six faces painted as a head, or {@code null}
 * @param slot     the carrier's equipment it shows, for {@link Kind#EQUIPMENT}
 * @param hd       its faces drawn as pictures when HD faces are on (since 1.728.0), or {@code null}
 *                 when it has none: then it is drawn as {@code material}, never a head
 * @param skin     its textured faces as the file maps them, for the resource-pack mode, or {@code null} when
 *                 its look does not come from its texture
 */
@ApiStatus.Internal
public record Look(Kind kind, @Nullable Material material, SkinCubes.@Nullable Cube head,
                   @Nullable EquipmentSlot slot, @Nullable List<HdFaces.Picture> hd, @Nullable Skin skin) {

    Look(Kind kind, @Nullable Material material, SkinCubes.@Nullable Cube head, @Nullable EquipmentSlot slot) {
        this(kind, material, head, slot, null, null);
    }

    /** The same look, with HD pictures for when they are on. */
    Look withHd(@Nullable List<HdFaces.Picture> pictures) {
        return new Look(kind, material, head, slot, pictures, skin);
    }

    /** The same look, with its faces as the file maps them. */
    Look withSkin(@Nullable Skin faces) {
        return new Look(kind, material, head, slot, hd, faces);
    }

    /**
     * A cube's textured faces exactly as the project maps them, for a resource-pack model.
     *
     * @param texture per side (up, down, west, south, east, north), the index into {@link Rig#textures()}, or
     *                {@code -1} for a face with no texture
     * @param uv      per side, left, top, right and bottom in the pack's 0-16 units (reversed for a mirrored face)
     * @param turn    per side, the texture's turn on the face: 0, 90, 180 or 270
     */
    public record Skin(int[] texture, double[][] uv, int[] turn) {
    }

    /** How a cube is drawn. */
    public enum Kind {
        /** A block display of one block. */
        BLOCK,
        /**
         * The block or item a cube's name asks for, decided as it is drawn:
         * whether a material is a block is the server's registry's to say.
         */
        NAMED,
        /** A player head wearing the cube's own texture, through Exylia Skins. */
        HEAD,
        /** Whatever the carrier holds or wears in one slot. */
        EQUIPMENT,
        /** Nothing: a cube the file marks hidden, or a helper. */
        HIDDEN
    }

    static Look block(Material material) {
        return new Look(Kind.BLOCK, material, null, null);
    }

    static Look named(Material material) {
        return new Look(Kind.NAMED, material, null, null);
    }

    static Look head(SkinCubes.Cube head) {
        return new Look(Kind.HEAD, head.dominant(), head, null);
    }

    static Look equipment(EquipmentSlot slot) {
        return new Look(Kind.EQUIPMENT, null, null, slot);
    }

    static final Look HIDDEN = new Look(Kind.HIDDEN, null, null, null);
}
