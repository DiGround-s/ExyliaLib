package net.exylia.lib.ui.internal;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Chest backgrounds are the vanilla window's size and leave the player's slots in wells. */
class ChestSkinsTest {

    @Test
    void everyRowCountIsTheVanillaWindowSize() {
        for (int rows = 1; rows <= 6; rows++) {
            BufferedImage image = ChestSkins.background(rows, 0x8a51c4, 0xa89ab5);
            assertEquals(176, image.getWidth());
            assertEquals(114 + rows * 18, image.getHeight());
        }
        assertEquals(222, ChestSkins.tall(6));
    }

    @Test
    void theTopSitsAtTheWindowsTop() {
        // The title line's top is 7 - ascent below the title's y: 6 + 7 - 13 = 0.
        assertEquals(0, ChestSkins.TITLE_Y + 7 - ChestSkins.ASCENT);
    }

    @Test
    void playerSlotsAreWellsAndTheMenuAreaIsPlain() {
        BufferedImage image = ChestSkins.background(3, 0x8a51c4, 0xa89ab5);
        int well = image.getRGB(8 + 8, 3 * 18 + 31 + 8);
        int menu = image.getRGB(8 + 8, 18 + 8);
        assertTrue((well >>> 24) == 0xff && (menu >>> 24) == 0xff);
        assertTrue(well != menu, "a well is darker than the panel it sits in");
    }
}
