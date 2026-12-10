package net.exylia.lib.schematic;

import org.bukkit.Material;
import org.bukkit.block.structure.Mirror;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasteOptionsTest {

    private static final Mirror[] MIRRORS = {Mirror.NONE, Mirror.LEFT_RIGHT, Mirror.FRONT_BACK};

    @Test
    @DisplayName("a quarter turn clockwise sends north to east, like vanilla")
    void clockwise() {
        PasteOptions turn = PasteOptions.none().rotate(1);
        assertArrayEquals(new int[]{1, 0, 0}, turn.block(0, 0, -1));
        assertArrayEquals(new int[]{0, 0, 1}, turn.block(1, 0, 0));
        assertArrayEquals(new int[]{-5, 2, 3}, turn.block(3, 2, 5));
        assertEquals(1, PasteOptions.none().rotate(-3).quarterTurns());
    }

    @Test
    @DisplayName("a block's centre lands on the centre of the block it maps to")
    void pointsFollowBlocks() {
        for (Mirror mirror : MIRRORS) {
            for (int turns = 0; turns < 4; turns++) {
                PasteOptions options = PasteOptions.none().mirror(mirror).rotate(turns);
                for (int x = -4; x <= 4; x++) {
                    for (int z = -4; z <= 4; z++) {
                        int[] block = options.block(x, 7, z);
                        double[] point = options.point(x + 0.5, 7.25, z + 0.5);
                        assertEquals(block[0] + 0.5, point[0], 1e-9, options + " x " + x + "," + z);
                        assertEquals(7.25, point[1], 1e-9);
                        assertEquals(block[2] + 0.5, point[2], 1e-9, options + " z " + x + "," + z);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a yaw turns with the blocks it faces")
    void yawFollowsBlocks() {
        for (Mirror mirror : MIRRORS) {
            for (int turns = 0; turns < 4; turns++) {
                PasteOptions options = PasteOptions.none().mirror(mirror).rotate(turns);
                for (float yaw : new float[]{0f, 90f, 180f, -90f, 45f, -135f}) {
                    // The block a yaw looks at from the origin, turned, and the turned yaw's own block.
                    int dx = (int) Math.round(-Math.sin(Math.toRadians(yaw)) * 10);
                    int dz = (int) Math.round(Math.cos(Math.toRadians(yaw)) * 10);
                    int[] moved = options.block(dx, 0, dz);
                    float turned = options.yaw(yaw);
                    assertEquals(moved[0], (int) Math.round(-Math.sin(Math.toRadians(turned)) * 10),
                            options + " yaw " + yaw);
                    assertEquals(moved[2], (int) Math.round(Math.cos(Math.toRadians(turned)) * 10),
                            options + " yaw " + yaw);
                    assertTrue(turned > -180f && turned <= 180f);
                }
            }
        }
    }

    @Test
    @DisplayName("four quarter turns come back home")
    void fullCircle() {
        PasteOptions turn = PasteOptions.none().rotate(1);
        int[] p = {3, 1, -2};
        for (int i = 0; i < 4; i++) {
            p = turn.block(p[0], p[1], p[2]);
        }
        assertArrayEquals(new int[]{3, 1, -2}, p);
    }

    @Test
    @DisplayName("identity only when nothing turns, flips or swaps; self swaps are dropped")
    void identity() {
        assertTrue(PasteOptions.none().isIdentity());
        assertTrue(PasteOptions.none().rotate(4).remap(Map.of(Material.STONE, Material.STONE)).isIdentity());
        assertFalse(PasteOptions.none().mirror(Mirror.FRONT_BACK).isIdentity());
        assertFalse(PasteOptions.none().remap(Map.of(Material.STONE, Material.SANDSTONE)).isIdentity());
        assertEquals(PasteOptions.none().rotate(1), PasteOptions.none().rotate(5));
    }
}
