package net.exylia.lib.api.mines;

/**
 * A box of block positions, corners included.
 *
 * @since 3.12.0
 */
public record MineBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public MineBox {
        if (maxX < minX || maxY < minY || maxZ < minZ) throw new IllegalArgumentException("max corner below min corner");
    }

    public long volume() {
        return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }
}
