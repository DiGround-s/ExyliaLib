package net.exylia.lib.block.fill;

import org.jetbrains.annotations.NotNull;

/**
 * A box of block positions, corners included, and the numbering a {@link java.util.BitSet} of
 * positions inside it uses: x fastest, then z, then y.
 *
 * @since 1.748.0
 */
public record FillBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public FillBox {
        if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("max corner below min corner");
        if ((long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1) > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("box too large");
        }
    }

    /** A box from any two corners. */
    public static @NotNull FillBox of(int x1, int y1, int z1, int x2, int y2, int z2) {
        return new FillBox(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    public int sizeX() {
        return maxX - minX + 1;
    }

    public int sizeY() {
        return maxY - minY + 1;
    }

    public int sizeZ() {
        return maxZ - minZ + 1;
    }

    public int volume() {
        return sizeX() * sizeY() * sizeZ();
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    /** The position's number in this box, or -1 outside it. */
    public int index(int x, int y, int z) {
        if (!contains(x, y, z)) return -1;
        return ((y - minY) * sizeZ() + (z - minZ)) * sizeX() + (x - minX);
    }

    public int x(int index) {
        return minX + index % sizeX();
    }

    public int z(int index) {
        return minZ + (index / sizeX()) % sizeZ();
    }

    public int y(int index) {
        return minY + index / (sizeX() * sizeZ());
    }
}
