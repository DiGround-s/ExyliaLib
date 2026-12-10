package net.exylia.lib.map;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * One box drawn on a web map: inclusive block bounds, a label and two colours.
 *
 * @param id     stable id inside its layer; putting the same id again redraws it
 * @param world  world name
 * @param detail optional second line shown on click (plain text), or {@code null}
 * @param fill   fill colour, {@code #rrggbb}
 * @param line   outline colour, {@code #rrggbb}
 * @since 1.762.0
 */
public record MapArea(@NotNull String id, @NotNull String world,
                      int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                      @NotNull String label, @Nullable String detail,
                      @NotNull String fill, @NotNull String line) {

    /** The colour as RGB, from {@code #rrggbb}. */
    public static int rgb(@NotNull String hex) {
        return Integer.parseInt(hex.startsWith("#") ? hex.substring(1) : hex, 16) & 0xFFFFFF;
    }
}
